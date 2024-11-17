package com.openreconcile.ingest.plugin;

import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.FileTypePlugin;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseException;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import com.openreconcile.plugin.api.Direction;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wraps a plugin so that one misbehaving plugin cannot break an import or block other plugins.
 *
 * <ul>
 *   <li>The thread context class loader is the plugin's own loader during {@code supports} and
 *       {@code parse}, and is restored afterwards.
 *   <li>{@code supports} runs on a small daemon pool with a time limit. A throw (including
 *       StackOverflowError) or a timeout counts as "no".
 *   <li>Anything thrown from {@code parse} becomes a ParseException that names the plugin. Only
 *       OutOfMemoryError and InternalError pass through.
 *   <li>The returned records are checked, and a result with more than {@link #MAX_RECORDS} records is refused.
 * </ul>
 *
 * <p>This does not sandbox the plugin. It only contains ordinary failures.
 */
final class GuardedPlugin implements FileTypePlugin {
    private static final Logger log = LoggerFactory.getLogger(GuardedPlugin.class);

    /** Largest number of records (payments, invoices and customers together) one file may produce. */
    static final int MAX_RECORDS = 200_000;

    private static final ExecutorService SUPPORTS_POOL = new ThreadPoolExecutor(0, 8, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), r -> {
                Thread t = new Thread(r, "plugin-supports");
                t.setDaemon(true);
                return t;
            });

    private final FileTypePlugin delegate;
    private final String id;
    private final String name;
    private final String version;
    private final List<String> fileTypes;
    private final PluginLoader.LoadedJar jar;
    private final LongSupplier supportsTimeoutMillis;
    private volatile boolean supportsTimedOut;

    /** @param jar the jar the plugin came from, or null for a built-in plugin */
    GuardedPlugin(FileTypePlugin delegate, String id, String name, String version, List<String> fileTypes,
                  PluginLoader.LoadedJar jar, LongSupplier supportsTimeoutMillis) {
        this.delegate = delegate;
        this.id = id;
        this.name = name;
        this.version = version;
        this.fileTypes = fileTypes;
        this.jar = jar;
        this.supportsTimeoutMillis = supportsTimeoutMillis;
    }

    static boolean isFatal(Throwable t) {
        return t instanceof OutOfMemoryError || t instanceof InternalError;
    }

    @Override public String id() { return id; }
    @Override public String name() { return name; }
    @Override public String version() { return version; }
    @Override public List<String> fileTypes() { return fileTypes; }

    @Override
    public boolean supports(FileSample sample) {
        if (supportsTimedOut) return false;
        Future<Boolean> f;
        try {
            f = SUPPORTS_POOL.submit(() -> callSupports(sample));
        } catch (RejectedExecutionException e) {
            log.warn("Plugin {} was not asked about a file because too many plugin checks are stuck", id);
            return false;
        }
        try {
            return f.get(supportsTimeoutMillis.getAsLong(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            supportsTimedOut = true;
            log.warn("Plugin {} did not answer supports() in time and is skipped until the next reload", id);
            return false;
        } catch (InterruptedException e) {
            f.cancel(true);
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (isFatal(cause)) throw (Error) cause;
            log.warn("Plugin {} threw in supports() and is skipped for this file: {}", id, cause.toString());
            return false;
        }
    }

    private boolean callSupports(FileSample sample) {
        if (jar != null && !jar.acquire()) return false;
        Thread t = Thread.currentThread();
        ClassLoader previous = t.getContextClassLoader();
        try {
            if (jar != null) t.setContextClassLoader(jar.classLoader());
            return delegate.supports(sample);
        } finally {
            t.setContextClassLoader(previous);
            if (jar != null) jar.release();
        }
    }

    @Override
    public ParseResult parse(InputStream in, ParseContext ctx) throws ParseException {
        if (jar != null && !jar.acquire()) {
            throw new ParseException("Plugin '" + id + "' was unloaded, run the import again");
        }
        Thread t = Thread.currentThread();
        ClassLoader previous = t.getContextClassLoader();
        ParseResult result;
        try {
            if (jar != null) t.setContextClassLoader(jar.classLoader());
            result = delegate.parse(in, ctx);
        } catch (ParseException e) {
            throw e;
        } catch (Throwable th) {
            if (isFatal(th)) throw (Error) th;
            throw new ParseException("Plugin '" + id + "' failed: " + th, 0, th);
        } finally {
            t.setContextClassLoader(previous);
            if (jar != null) jar.release();
        }
        return validate(result);
    }

    private ParseResult validate(ParseResult r) throws ParseException {
        if (r == null) throw new ParseException("Plugin '" + id + "' returned no result");
        long total = (long) r.payments().size() + r.invoices().size() + r.customers().size();
        if (total > MAX_RECORDS) {
            throw new ParseException("Plugin '" + id + "' returned too many records (" + total
                    + "), the limit is " + MAX_RECORDS);
        }
        List<PaymentRecord> payments = r.payments();
        for (int i = 0; i < payments.size(); i++) {
            PaymentRecord p = payments.get(i);
            String problem = null;
            if (p.amount() == null) problem = "amount is missing";
            else if (p.currency() == null || p.currency().isBlank()) problem = "currency is missing";
            else if (p.date() == null) problem = "date is missing";
            else if (p.direction() != Direction.UNKNOWN && p.amount().signum() < 0) {
                problem = "amount is negative but the direction is " + p.direction();
            }
            if (problem != null) {
                throw new ParseException("Plugin '" + id + "' returned an invalid payment record at index " + i
                        + ": " + problem);
            }
        }
        return r;
    }
}

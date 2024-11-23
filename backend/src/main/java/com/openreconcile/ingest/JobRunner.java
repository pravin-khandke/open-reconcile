package com.openreconcile.ingest;

import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Runs imports one at a time on a single background thread. The queue holds up to 1000 waiting jobs.
 * The database is the source of truth: after a restart {@link #recover()} fails the import that was
 * running and queues the ones that were waiting.
 */
@Component
public class JobRunner {
    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);
    static final int QUEUE_CAPACITY = 1000;

    public static class QueueFullException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public QueueFullException() {
            super("the import queue is full, try again later");
        }
    }

    private final java.util.function.LongFunction<ImportFile> processor;
    private final ImportFileRepository files;
    private final ThreadPoolExecutor executor;
    private final ConcurrentHashMap<Long, CompletableFuture<ImportFile>> pending = new ConcurrentHashMap<>();

    @Autowired
    public JobRunner(ImportProcessor processor, ImportFileRepository files) {
        this(processor::process, files, QUEUE_CAPACITY);
    }

    JobRunner(java.util.function.LongFunction<ImportFile> processor, ImportFileRepository files, int capacity) {
        this.processor = processor;
        this.files = files;
        this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(capacity),
                r -> {
                    Thread t = new Thread(r, "import-job");
                    t.setDaemon(true);
                    return t;
                });
    }

    /** Queues the import and returns a handle that completes with the finished row. */
    public CompletableFuture<ImportFile> enqueue(long importFileId) {
        CompletableFuture<ImportFile> future = new CompletableFuture<>();
        CompletableFuture<ImportFile> existing = pending.putIfAbsent(importFileId, future);
        if (existing != null) return existing;
        try {
            executor.execute(() -> {
                try {
                    future.complete(processor.apply(importFileId));
                } catch (Throwable t) {
                    log.error("Import job {} crashed", importFileId, t);
                    future.completeExceptionally(t);
                } finally {
                    pending.remove(importFileId);
                }
            });
        } catch (RejectedExecutionException e) {
            pending.remove(importFileId);
            throw new QueueFullException();
        }
        return future;
    }

    @EventListener(ApplicationReadyEvent.class)
    void onStartup() {
        recover();
    }

    /** RUNNING rows left by a stopped process become FAILED. QUEUED rows are queued again. */
    public void recover() {
        for (ImportFile f : files.findByStatusOrderByIdAsc(ImportFile.RUNNING)) {
            if (pending.containsKey(f.getId())) continue;
            f.setStatus(ImportFile.FAILED);
            f.setMessage("interrupted by restart");
            f.setFinishedAt(Instant.now());
            files.save(f);
            log.warn("Import {} was running when the application stopped, marked FAILED", f.getId());
        }
        for (ImportFile f : files.findByStatusOrderByIdAsc(ImportFile.QUEUED)) {
            try {
                enqueue(f.getId());
            } catch (QueueFullException e) {
                log.warn("Queue full during recovery, import {} stays QUEUED until the next restart", f.getId());
                break;
            }
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}

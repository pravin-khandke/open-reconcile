package com.openreconcile.matching;

import com.openreconcile.ingest.ImportCompleted;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.LinkedBlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Starts a matching run for an import once it has finished. The import pipeline publishes
 * {@link ImportCompleted} after its transaction committed, so the payments are visible. The run happens on its
 * own daemon thread, one at a time, never on the import thread and never inside the import transaction. If the
 * run is refused because another one is going, the payments are picked up by the next scheduled run.
 */
@Component
public class ImportMatchingTrigger {
    private static final Logger log = LoggerFactory.getLogger(ImportMatchingTrigger.class);

    private final MatchRunner runner;
    private final ExecutorService executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(1000), r -> {
                Thread t = new Thread(r, "matching-job");
                t.setDaemon(true);
                return t;
            });

    public ImportMatchingTrigger(MatchRunner runner) {
        this.runner = runner;
    }

    @EventListener
    public void onImportCompleted(ImportCompleted event) {
        try {
            executor.execute(() -> {
                try {
                    MatchRunSummary s = runner.runForImport(event.importFileId());
                    if (s.refused()) log.info("matching for import {} left to the next scheduled run", event.importFileId());
                } catch (RuntimeException e) {
                    log.error("matching run for import {} failed: {}", event.importFileId(), e.toString());
                }
            });
        } catch (RejectedExecutionException e) {
            log.warn("matching queue full, import {} is left to the next scheduled run", event.importFileId());
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}

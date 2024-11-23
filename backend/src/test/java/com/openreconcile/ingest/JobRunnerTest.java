package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.openreconcile.domain.ImportFile;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class JobRunnerTest {
    @Test
    void jobs_run_one_at_a_time_and_a_full_queue_is_refused() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        JobRunner runner = new JobRunner(id -> {
            started.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new ImportFile("a", "b", "c", "DONE");
        }, null, 1);
        try {
            var first = runner.enqueue(1);
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            var second = runner.enqueue(2);   // waits in the queue
            assertThatThrownBy(() -> runner.enqueue(3)).isInstanceOf(JobRunner.QueueFullException.class);
            assertThat(runner.enqueue(2)).isSameAs(second);   // same id is not queued twice
            release.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            runner.shutdown();
        }
    }
}

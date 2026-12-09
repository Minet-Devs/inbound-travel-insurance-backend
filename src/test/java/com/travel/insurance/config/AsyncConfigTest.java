package com.travel.insurance.config;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class AsyncConfigTest {

    private final AsyncConfig config = new AsyncConfig();

    @Test
    void activationEmailExecutorNeverRunsTasksOnTheCaller() {
        ThreadPoolTaskExecutor executor = (ThreadPoolTaskExecutor) config.activationEmailExecutor();
        executor.setQueueCapacity(1);
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.initialize();
        try {
            CountDownLatch release = new CountDownLatch(1);
            AtomicInteger ranOnCaller = new AtomicInteger();
            Thread caller = Thread.currentThread();
            Runnable blocking = () -> {
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            };
            Runnable probe = () -> {
                if (Thread.currentThread() == caller) {
                    ranOnCaller.incrementAndGet();
                }
            };

            executor.execute(blocking); // occupies the only thread
            executor.execute(blocking); // fills the queue
            executor.execute(probe);    // rejected: must be dropped, not run here, and must not throw
            executor.execute(probe);

            assertThat(ranOnCaller).hasValue(0);
            release.countDown();
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void activationEmailExecutorUsesItsOwnNamedThreads() {
        Executor executor = config.activationEmailExecutor();

        assertThat(executor).isInstanceOf(ThreadPoolTaskExecutor.class);
        assertThat(((ThreadPoolTaskExecutor) executor).getThreadNamePrefix()).isEqualTo("activation-email-");
    }

    @Test
    void notificationExecutorStillRunsOnCallerWhenFullSoOtpsAreNeverDropped() {
        ThreadPoolTaskExecutor executor = (ThreadPoolTaskExecutor) config.notificationExecutor();
        executor.setQueueCapacity(1);
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.initialize();
        try {
            CountDownLatch release = new CountDownLatch(1);
            AtomicInteger ranOnCaller = new AtomicInteger();
            Thread caller = Thread.currentThread();
            Runnable blocking = () -> {
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            };

            executor.execute(blocking);
            executor.execute(blocking);
            executor.execute(() -> {
                if (Thread.currentThread() == caller) {
                    ranOnCaller.incrementAndGet();
                }
            });

            assertThat(ranOnCaller).hasValue(1);
            release.countDown();
        } finally {
            executor.shutdown();
        }
    }
}

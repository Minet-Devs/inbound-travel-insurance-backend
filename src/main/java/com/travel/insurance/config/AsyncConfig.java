package com.travel.insurance.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Runs post-commit email notifications off the request thread. A plain
 * {@code AFTER_COMMIT} listener executes before the request's JDBC connection is
 * released, so a slow SMTP server would otherwise pin a Hikari connection per request.
 */
@Slf4j
@Configuration
@EnableAsync
public class AsyncConfig {

    public static final String NOTIFICATION_EXECUTOR = "notificationExecutor";
    public static final String BULK_UPLOAD_EXECUTOR = "bulkUploadExecutor";
    public static final String ACTIVATION_EMAIL_EXECUTOR = "activationEmailExecutor";

    /**
     * Bulk visitor uploads: one at a time (they share the policy-token and certificate-serial counters and
     * the DB pool), with a few waiting. A full queue throws TaskRejectedException, which the submit call
     * turns into a 409 rather than running 50k rows on the request thread.
     */
    @Bean(BULK_UPLOAD_EXECUTOR)
    public Executor bulkUploadExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("visitor-bulk-");
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(5);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        return executor;
    }

    /**
     * Activation emails (PDF rendering plus a serialized SMTP exchange, seconds each). Kept apart from
     * {@link #NOTIFICATION_EXECUTOR} and never {@code CallerRunsPolicy}: with that policy a full queue made the
     * HTTP thread render and send the email itself while still holding its Hikari connection (an AFTER_COMMIT
     * callback runs before the connection is released), which exhausted the pool. A rejected email is dropped
     * with a warning instead; the visitor keeps {@code activationEmailSentAt = null} and
     * {@code ActivationEmailResendJob} delivers it later.
     */
    @Bean(ACTIVATION_EMAIL_EXECUTOR)
    public Executor activationEmailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("activation-email-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(500);
        executor.setRejectedExecutionHandler(AsyncConfig::dropActivationEmail);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }

    static void dropActivationEmail(Runnable task, ThreadPoolExecutor executor) {
        log.warn("Activation email queue full ({} queued); dropping, ActivationEmailResendJob will retry it",
                executor.getQueue().size());
    }

    @Bean(NOTIFICATION_EXECUTOR)
    public Executor notificationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("notification-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(500);
        // Queue full: run on the caller rather than silently dropping an OTP or activation email.
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }
}

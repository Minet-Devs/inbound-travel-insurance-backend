package com.travel.insurance.visitorbulk;

import com.travel.insurance.config.AsyncConfig;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.dto.VisitorRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Deliberately not transactional: every row goes through {@link VisitorService#create}, which runs in its
 * own transaction, so one bad row never rolls back the valid ones and each created visitor publishes the
 * same {@code VisitorCreatedEvent} (benefits, policy token, Minet sync, notifications) as a single create.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VisitorBulkJobRunner {

    static final int PROGRESS_INTERVAL = 100;

    private final VisitorService visitorService;
    private final VisitorBulkJobRepository jobRepository;
    private final VisitorBulkJobErrorRepository errorRepository;
    private final Validator validator;

    @Async(AsyncConfig.BULK_UPLOAD_EXECUTOR)
    public void run(UUID jobId, List<VisitorRequest> rows, Authentication authentication) {
        // The submitting user's identity is not propagated to the executor thread; restore it so the
        // created visitors carry the same audit user as a single create.
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            process(jobId, rows);
        } catch (RuntimeException ex) {
            log.error("Bulk visitor job {} crashed", jobId, ex);
            jobRepository.findById(jobId).ifPresent(job -> {
                job.setStatus(BulkJobStatus.FAILED);
                job.setFailureReason(truncate("Job aborted: " + ex.getMessage()));
                job.setFinishedAt(Instant.now());
                jobRepository.save(job);
            });
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    void process(UUID jobId, List<VisitorRequest> rows) {
        VisitorBulkJob job = jobRepository.findById(jobId).orElseThrow();
        job.setStatus(BulkJobStatus.RUNNING);
        job.setStartedAt(Instant.now());
        jobRepository.save(job);

        int created = 0;
        int failed = 0;
        List<VisitorBulkJobError> pendingErrors = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            VisitorRequest row = rows.get(i);
            String problem = createRow(row);
            if (problem == null) {
                created++;
            } else {
                failed++;
                pendingErrors.add(error(jobId, i + 1, row, problem));
            }
            int processed = i + 1;
            if (processed % PROGRESS_INTERVAL == 0 || processed == rows.size()) {
                errorRepository.saveAll(pendingErrors);
                pendingErrors = new ArrayList<>();
                jobRepository.updateProgress(jobId, processed, created, failed, Instant.now());
            }
        }

        job = jobRepository.findById(jobId).orElseThrow();
        job.setStatus(BulkJobStatus.COMPLETED);
        job.setFinishedAt(Instant.now());
        jobRepository.save(job);
        log.info("Bulk visitor job {} finished: {} created, {} failed", jobId, created, failed);
    }

    /** @return {@code null} on success, otherwise the reason the row was rejected. */
    private String createRow(VisitorRequest row) {
        if (row == null) {
            return "Row is empty";
        }
        List<String> violations = validator.validate(row).stream()
                .map((ConstraintViolation<VisitorRequest> v) -> v.getPropertyPath() + ": " + v.getMessage())
                .sorted()
                .toList();
        if (!violations.isEmpty()) {
            return truncate("Validation failed: " + String.join("; ", violations));
        }
        try {
            visitorService.create(row);
            return null;
        } catch (RuntimeException ex) {
            return truncate(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
        }
    }

    private static VisitorBulkJobError error(UUID jobId, int rowNumber, VisitorRequest row, String message) {
        VisitorBulkJobError error = new VisitorBulkJobError();
        error.setJobId(jobId);
        error.setRowNumber(rowNumber);
        error.setPassportNumber(row == null ? null : row.passportNumber());
        error.setMessage(message);
        return error;
    }

    private static String truncate(String message) {
        return message.length() <= 1000 ? message : message.substring(0, 997) + "...";
    }

    /**
     * Row payloads are held in memory only, so a job that was queued or running when the process stopped
     * can never finish; mark it FAILED so clients stop polling it. Visitors already created stay created
     * and the upload can be resubmitted (existing passports are reported as duplicates).
     */
    @EventListener(ApplicationReadyEvent.class)
    void failInterruptedJobs() {
        int n = jobRepository.failAllInStatus(EnumSet.of(BulkJobStatus.QUEUED, BulkJobStatus.RUNNING),
                BulkJobStatus.FAILED, "Interrupted by an application restart; resubmit the file", Instant.now());
        if (n > 0) {
            log.warn("Marked {} interrupted bulk visitor job(s) as FAILED", n);
        }
    }
}

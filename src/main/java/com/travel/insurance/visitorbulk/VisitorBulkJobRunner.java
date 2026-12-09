package com.travel.insurance.visitorbulk;

import com.travel.insurance.config.AsyncConfig;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.minet.MinetVisitorSyncService;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitorbenefit.VisitorBenefitService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

import java.sql.SQLTransientException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Deliberately not transactional: every row goes through {@link VisitorService#createForBulk}, which runs in
 * its own transaction, so one bad row never rolls back the valid ones. The per-visitor side effects of a
 * single create (benefit provisioning, policy-token consumption, Minet sync, activation email) are skipped
 * for bulk rows and done in batches instead: benefits and tokens after every {@link #PROGRESS_INTERVAL}
 * rows, Minet once the job is marked COMPLETED. The insurer quota is therefore enforced per row against a
 * token that is at most one chunk stale, so a nearly exhausted insurer can overshoot by up to
 * {@code PROGRESS_INTERVAL - 1} visitors (the token is clamped at zero).
 * <p>
 * Progress counters and row errors are flushed every {@link #PROGRESS_FLUSH_ROWS} rows or
 * {@link #PROGRESS_FLUSH_MILLIS} ms, whichever comes first, so a slow or starved job is never silent. If
 * {@link #MAX_CONSECUTIVE_INFRA_FAILURES} rows in a row fail because the database is unreachable (for example
 * the connection pool is exhausted), the job aborts as FAILED instead of burning a connection timeout per
 * remaining row; rows already created are finished (benefits, tokens, Minet) first.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VisitorBulkJobRunner {

    static final int PROGRESS_INTERVAL = 100;
    static final int PROGRESS_FLUSH_ROWS = 10;
    static final long PROGRESS_FLUSH_MILLIS = 2000;
    static final int MAX_CONSECUTIVE_INFRA_FAILURES = 5;

    private final VisitorService visitorService;
    private final VisitorBenefitService visitorBenefitService;
    private final InsurerService insurerService;
    private final MinetVisitorSyncService minetVisitorSyncService;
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
        int consecutiveInfraFailures = 0;
        boolean aborted = false;
        boolean deferredFailed = false;
        long lastFlushNanos = System.nanoTime();
        List<VisitorBulkJobError> pendingErrors = new ArrayList<>();
        List<VisitorResponse> chunkCreated = new ArrayList<>();
        List<UUID> allCreatedIds = new ArrayList<>();
        int processed = 0;
        for (int i = 0; i < rows.size(); i++) {
            VisitorRequest row = rows.get(i);
            RuntimeException[] thrown = new RuntimeException[1];
            String problem = createRow(row, chunkCreated, thrown);
            if (problem == null) {
                created++;
                consecutiveInfraFailures = 0;
            } else {
                failed++;
                pendingErrors.add(error(jobId, i + 1, row, problem));
                consecutiveInfraFailures = isInfrastructureFailure(thrown[0]) ? consecutiveInfraFailures + 1 : 0;
            }
            processed = i + 1;
            aborted = consecutiveInfraFailures >= MAX_CONSECUTIVE_INFRA_FAILURES;
            boolean chunkBoundary = processed % PROGRESS_INTERVAL == 0 || processed == rows.size() || aborted;
            boolean flush = chunkBoundary || processed % PROGRESS_FLUSH_ROWS == 0
                    || (System.nanoTime() - lastFlushNanos) / 1_000_000 >= PROGRESS_FLUSH_MILLIS;
            if (flush) {
                errorRepository.saveAll(pendingErrors);
                pendingErrors = new ArrayList<>();
                if (chunkBoundary) {
                    deferredFailed |= !completeChunk(chunkCreated);
                    chunkCreated.forEach(v -> allCreatedIds.add(v.id()));
                    chunkCreated = new ArrayList<>();
                }
                jobRepository.updateProgress(jobId, processed, created, failed, Instant.now());
                lastFlushNanos = System.nanoTime();
            }
            if (aborted) {
                break;
            }
        }

        job = jobRepository.findById(jobId).orElseThrow();
        job.setFinishedAt(Instant.now());
        if (aborted) {
            job.setStatus(BulkJobStatus.FAILED);
            job.setFailureReason("Aborted after " + MAX_CONSECUTIVE_INFRA_FAILURES + " consecutive database "
                    + "connection failures at row " + processed + " of " + rows.size() + "; the remaining "
                    + (rows.size() - processed) + " rows were not attempted. Rows already created stay created; "
                    + "resubmit the file once the database is healthy");
        } else {
            job.setStatus(BulkJobStatus.COMPLETED);
            if (deferredFailed) {
                job.setFailureReason("Visitors were created, but provisioning benefits or consuming policy tokens "
                        + "failed for some rows; see the application log");
            }
        }
        jobRepository.save(job);
        syncToMinet(allCreatedIds);
        log.info("Bulk visitor job {} {}: {} created, {} failed", jobId, aborted ? "aborted" : "finished", created,
                failed);
    }

    /**
     * Performs the work the per-visitor listeners skipped for this chunk's created visitors: every catalog
     * benefit, and one token decrement per insurer. A failure is logged and does not stop the job.
     *
     * @return {@code false} if any step failed
     */
    private boolean completeChunk(List<VisitorResponse> created) {
        if (created.isEmpty()) {
            return true;
        }
        boolean ok = true;
        try {
            visitorBenefitService.provisionCatalogBenefits(created.stream().map(VisitorResponse::id).toList());
        } catch (RuntimeException ex) {
            ok = false;
            log.error("Bulk visitor chunk: provisioning benefits for {} visitors failed", created.size(), ex);
        }
        Map<UUID, Integer> perInsurer = new HashMap<>();
        created.forEach(v -> perInsurer.merge(v.insurerId(), 1, Integer::sum));
        for (Map.Entry<UUID, Integer> entry : perInsurer.entrySet()) {
            try {
                insurerService.consumePolicyTokens(entry.getKey(), entry.getValue());
            } catch (RuntimeException ex) {
                ok = false;
                log.error("Bulk visitor chunk: consuming {} policy token(s) for insurer {} failed",
                        entry.getValue(), entry.getKey(), ex);
            }
        }
        return ok;
    }

    /** Sends the created visitors to Minet in slices (one access token per slice); never fails the job. */
    private void syncToMinet(List<UUID> visitorIds) {
        for (int from = 0; from < visitorIds.size(); from += PROGRESS_INTERVAL) {
            List<UUID> slice = visitorIds.subList(from, Math.min(from + PROGRESS_INTERVAL, visitorIds.size()));
            try {
                minetVisitorSyncService.syncVisitors(slice);
            } catch (RuntimeException ex) {
                log.error("Bulk visitor Minet sync of {} visitors failed", slice.size(), ex);
            }
        }
    }

    /**
     * @param created receives the response of the visitor when the row is created
     * @param thrown  receives the exception when creating the visitor throws
     * @return {@code null} on success, otherwise the reason the row was rejected.
     */
    private String createRow(VisitorRequest row, List<VisitorResponse> created, RuntimeException[] thrown) {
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
            created.add(visitorService.createForBulk(row));
            return null;
        } catch (RuntimeException ex) {
            thrown[0] = ex;
            return truncate(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
        }
    }

    /** True when the database could not be reached (pool exhausted, connection lost), as opposed to a bad row. */
    static boolean isInfrastructureFailure(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof SQLTransientException
                    || t instanceof CannotCreateTransactionException
                    || t instanceof DataAccessResourceFailureException
                    || t instanceof org.hibernate.exception.JDBCConnectionException) {
                return true;
            }
        }
        return false;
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

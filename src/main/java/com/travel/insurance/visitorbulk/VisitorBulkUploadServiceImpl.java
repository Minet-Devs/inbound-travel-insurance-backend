package com.travel.insurance.visitorbulk;

import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.common.util.SecurityUtils;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitorbulk.dto.BulkJobErrorResponse;
import com.travel.insurance.visitorbulk.dto.BulkJobResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Not {@code @Transactional}: the job row must be committed before the background thread reads it. */
@Service
@RequiredArgsConstructor
public class VisitorBulkUploadServiceImpl implements VisitorBulkUploadService {

    private final VisitorBulkJobRepository jobRepository;
    private final VisitorBulkJobErrorRepository errorRepository;
    private final VisitorBulkJobRunner runner;

    @Value("${app.visitor-bulk.max-rows:100000}")
    private int maxRows;

    @Override
    public BulkJobResponse submit(List<VisitorRequest> rows) {
        if (rows == null || rows.isEmpty()) {
            throw new IllegalArgumentException("At least one visitor is required");
        }
        if (rows.size() > maxRows) {
            throw new IllegalArgumentException(
                    "A bulk upload may contain at most %d visitors (received %d)".formatted(maxRows, rows.size()));
        }
        VisitorBulkJob job = new VisitorBulkJob();
        job.setStatus(BulkJobStatus.QUEUED);
        job.setTotalRows(rows.size());
        job = jobRepository.save(job);

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        try {
            runner.run(job.getId(), rows, authentication);
        } catch (TaskRejectedException ex) {
            job.setStatus(BulkJobStatus.FAILED);
            job.setFailureReason("Bulk upload queue is full; try again later");
            job.setFinishedAt(Instant.now());
            jobRepository.save(job);
            throw new IllegalStateException("Another bulk upload is in progress; try again later");
        }
        return toResponse(job);
    }

    @Override
    public BulkJobResponse getJob(UUID jobId) {
        return toResponse(requireAccessible(jobId));
    }

    @Override
    public Page<BulkJobResponse> listJobs(BulkJobStatus status, Pageable pageable) {
        Page<VisitorBulkJob> jobs;
        if (SecurityUtils.hasRole("ADMIN")) {
            jobs = status == null ? jobRepository.findAll(pageable) : jobRepository.findByStatus(status, pageable);
        } else {
            UUID userId = SecurityUtils.currentUserId().orElse(null);
            if (userId == null) {
                return Page.empty(pageable);
            }
            jobs = status == null
                    ? jobRepository.findByCreatedBy(userId, pageable)
                    : jobRepository.findByStatusAndCreatedBy(status, userId, pageable);
        }
        return jobs.map(this::toResponse);
    }

    @Override
    public Page<BulkJobErrorResponse> getJobErrors(UUID jobId, Pageable pageable) {
        requireAccessible(jobId);
        return errorRepository.findByJobIdOrderByRowNumber(jobId, pageable)
                .map(e -> new BulkJobErrorResponse(e.getRowNumber(), e.getPassportNumber(), e.getMessage()));
    }

    /** A job is visible to whoever submitted it, and to ADMIN; anyone else gets a 404. */
    private VisitorBulkJob requireAccessible(UUID jobId) {
        VisitorBulkJob job = jobRepository.findById(jobId)
                .orElseThrow(() -> new ResourceNotFoundException("Bulk upload job not found: " + jobId));
        boolean owner = SecurityUtils.currentUserId().map(id -> id.equals(job.getCreatedBy())).orElse(false);
        if (!owner && !SecurityUtils.hasRole("ADMIN")) {
            throw new ResourceNotFoundException("Bulk upload job not found: " + jobId);
        }
        return job;
    }

    private BulkJobResponse toResponse(VisitorBulkJob job) {
        return new BulkJobResponse(job.getId(), job.getStatus(), job.getTotalRows(), job.getProcessedRows(),
                job.getCreatedRows(), job.getFailedRows(), job.getCreatedDate(), job.getStartedAt(),
                job.getFinishedAt(), job.getFailureReason());
    }
}

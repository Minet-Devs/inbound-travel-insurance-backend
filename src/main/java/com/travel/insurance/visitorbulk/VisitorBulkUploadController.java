package com.travel.insurance.visitorbulk;

import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitorbulk.dto.BulkJobErrorResponse;
import com.travel.insurance.visitorbulk.dto.BulkJobResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/visitors/bulk")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN', 'CONTACT_CENTER')")
public class VisitorBulkUploadController {

    private final VisitorBulkUploadService bulkUploadService;

    /** Rows are validated individually in the background (not here), so one bad row never rejects the batch. */
    @PostMapping
    public ResponseEntity<BulkJobResponse> submit(@RequestBody List<VisitorRequest> rows) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(bulkUploadService.submit(rows));
    }

    /** Newest first by default; {@code status} is optional. ADMIN sees all jobs, others only their own. */
    @GetMapping("/jobs")
    public ResponseEntity<Page<BulkJobResponse>> listJobs(
            @RequestParam(required = false) BulkJobStatus status,
            @PageableDefault(size = 20, sort = "createdDate", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(bulkUploadService.listJobs(status, pageable));
    }

    @GetMapping("/jobs/{jobId}")
    public ResponseEntity<BulkJobResponse> getJob(@PathVariable UUID jobId) {
        return ResponseEntity.ok(bulkUploadService.getJob(jobId));
    }

    @GetMapping("/jobs/{jobId}/errors")
    public ResponseEntity<Page<BulkJobErrorResponse>> getJobErrors(
            @PathVariable UUID jobId, @PageableDefault(size = 100) Pageable pageable) {
        return ResponseEntity.ok(bulkUploadService.getJobErrors(jobId, pageable));
    }
}

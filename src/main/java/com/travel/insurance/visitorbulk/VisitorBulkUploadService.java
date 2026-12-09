package com.travel.insurance.visitorbulk;

import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitorbulk.dto.BulkJobErrorResponse;
import com.travel.insurance.visitorbulk.dto.BulkJobResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

public interface VisitorBulkUploadService {

    /** Records a job and queues it for background processing; returns immediately. */
    BulkJobResponse submit(List<VisitorRequest> rows);

    BulkJobResponse getJob(UUID jobId);

    Page<BulkJobErrorResponse> getJobErrors(UUID jobId, Pageable pageable);
}

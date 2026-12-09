package com.travel.insurance.visitorbulk;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

public interface VisitorBulkJobRepository extends JpaRepository<VisitorBulkJob, UUID> {

    Page<VisitorBulkJob> findByStatus(BulkJobStatus status, Pageable pageable);

    Page<VisitorBulkJob> findByStatusAndCreatedBy(BulkJobStatus status, UUID createdBy, Pageable pageable);

    Page<VisitorBulkJob> findByCreatedBy(UUID createdBy, Pageable pageable);

    @Transactional
    @Modifying
    @Query("update VisitorBulkJob j set j.processedRows = :processed, j.createdRows = :created, "
            + "j.failedRows = :failed, j.updatedDate = :now where j.id = :id")
    int updateProgress(@Param("id") UUID id, @Param("processed") int processed,
                       @Param("created") int created, @Param("failed") int failed,
                       @Param("now") Instant now);

    @Transactional
    @Modifying
    @Query("update VisitorBulkJob j set j.status = :to, j.failureReason = :reason, j.finishedAt = :now, "
            + "j.updatedDate = :now where j.status in :from")
    int failAllInStatus(@Param("from") Collection<BulkJobStatus> from, @Param("to") BulkJobStatus to,
                        @Param("reason") String reason, @Param("now") Instant now);
}

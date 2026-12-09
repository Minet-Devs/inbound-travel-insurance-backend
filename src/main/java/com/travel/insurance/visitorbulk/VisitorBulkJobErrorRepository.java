package com.travel.insurance.visitorbulk;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface VisitorBulkJobErrorRepository extends JpaRepository<VisitorBulkJobError, UUID> {

    Page<VisitorBulkJobError> findByJobIdOrderByRowNumber(UUID jobId, Pageable pageable);
}

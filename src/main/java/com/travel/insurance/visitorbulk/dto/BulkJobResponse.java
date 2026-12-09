package com.travel.insurance.visitorbulk.dto;

import com.travel.insurance.visitorbulk.BulkJobStatus;

import java.time.Instant;
import java.util.UUID;

public record BulkJobResponse(
        UUID id,
        BulkJobStatus status,
        int totalRows,
        int processedRows,
        int createdRows,
        int failedRows,
        Instant createdDate,
        Instant startedAt,
        Instant finishedAt,
        String failureReason
) {
}

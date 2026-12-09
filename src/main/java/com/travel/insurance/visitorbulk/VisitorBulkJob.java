package com.travel.insurance.visitorbulk;

import com.travel.insurance.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "visitor_bulk_jobs")
@Getter
@Setter
@NoArgsConstructor
public class VisitorBulkJob extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BulkJobStatus status;

    @Column(nullable = false)
    private int totalRows;

    @Column(nullable = false)
    private int processedRows;

    @Column(nullable = false)
    private int createdRows;

    @Column(nullable = false)
    private int failedRows;

    private Instant startedAt;

    private Instant finishedAt;

    @Column(length = 1000)
    private String failureReason;
}

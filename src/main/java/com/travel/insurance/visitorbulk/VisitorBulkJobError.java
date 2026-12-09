package com.travel.insurance.visitorbulk;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.util.UUID;

/** One failed input row of a bulk job. Not a BaseEntity: it is write-once and dies with its job. */
@Entity
@Table(name = "visitor_bulk_job_errors")
@Getter
@Setter
@NoArgsConstructor
public class VisitorBulkJobError {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(nullable = false)
    private UUID jobId;

    /** 1-based position of the row in the submitted array. */
    @Column(name = "row_number", nullable = false)
    private int rowNumber;

    private String passportNumber;

    @Column(nullable = false, length = 1000)
    private String message;
}

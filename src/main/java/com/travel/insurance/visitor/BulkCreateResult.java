package com.travel.insurance.visitor;

import com.travel.insurance.visitor.dto.VisitorResponse;

/** Outcome of one row of {@link VisitorService#createBatchForBulk}: exactly one of the two is non-null. */
public record BulkCreateResult(VisitorResponse visitor, RuntimeException error) {

    public static BulkCreateResult created(VisitorResponse visitor) {
        return new BulkCreateResult(visitor, null);
    }

    public static BulkCreateResult failed(RuntimeException error) {
        return new BulkCreateResult(null, error);
    }
}

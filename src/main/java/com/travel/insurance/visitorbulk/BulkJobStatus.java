package com.travel.insurance.visitorbulk;

public enum BulkJobStatus {
    QUEUED,
    RUNNING,
    /** Every row was attempted; individual rows may still have failed (see failedRows). */
    COMPLETED,
    /** The job itself could not run to the end (rejected, crashed or interrupted by a restart). */
    FAILED
}

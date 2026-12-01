package com.travel.insurance.preauthorization;

public enum PreauthorizationStatus {
    PENDING,
    APPROVED,
    PARTIALLY_APPROVED,
    /** Decided, but more services are needed: the provider may submit an enhancement round (back to PENDING). */
    INCOMPLETE,
    REJECTED,
    EXPIRED;

    /**
     * APPROVED and PARTIALLY_APPROVED (approved for less than requested) may be converted into a claim;
     * INCOMPLETE may not until its enhancement round is approved.
     */
    public boolean isConvertibleToClaim() {
        return this == APPROVED || this == PARTIALLY_APPROVED;
    }
}

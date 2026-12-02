package com.travel.insurance.preauthorization;

import com.travel.insurance.common.domain.VisitType;

/**
 * Pre-authorization lifecycle.
 *
 * <p>Outpatient (and untyped) requests: PENDING → APPROVED / PARTIALLY_APPROVED / INCOMPLETE / REJECTED;
 * INCOMPLETE → (enhancement) → PENDING. APPROVED and PARTIALLY_APPROVED convert to a claim.
 *
 * <p>Inpatient requests: an APPROVED or PARTIALLY_APPROVED decision means the patient is admitted. While
 * admitted the provider may add services (enhancement → PENDING) and documents, and finally request
 * discharge (→ DISCHARGE_REQUESTED). The approver approves the discharge (→ DISCHARGE_APPROVED, the only
 * inpatient status that converts to a claim) or sends it back (→ PARTIALLY_APPROVED).
 */
public enum PreauthorizationStatus {
    PENDING,
    APPROVED,
    PARTIALLY_APPROVED,
    /** Decided, but more services are needed: the provider may submit an enhancement round (back to PENDING). */
    INCOMPLETE,
    REJECTED,
    EXPIRED,
    /** Inpatient: the provider asked to discharge the patient; awaiting the approver's review. */
    DISCHARGE_REQUESTED,
    /** Inpatient: discharge approved — the stay is closed and may be converted into a claim. */
    DISCHARGE_APPROVED;

    /**
     * Outpatient: APPROVED and PARTIALLY_APPROVED (approved for less than requested) may be converted into a
     * claim. Inpatient: only once the discharge is approved.
     */
    public boolean isConvertibleToClaim(VisitType visitType) {
        if (visitType == VisitType.INPATIENT) {
            return this == DISCHARGE_APPROVED;
        }
        return this == APPROVED || this == PARTIALLY_APPROVED;
    }

    /** Inpatient and approved (in full or in part): the patient is admitted and the stay is still open. */
    public boolean isAdmitted(VisitType visitType) {
        return visitType == VisitType.INPATIENT && (this == APPROVED || this == PARTIALLY_APPROVED);
    }

    /** Statuses in which the approver has a round to decide. */
    public boolean isAwaitingDecision() {
        return this == PENDING || this == DISCHARGE_REQUESTED;
    }

    /** INCOMPLETE requests, and admitted inpatients, may have more services added. */
    public boolean acceptsEnhancement(VisitType visitType) {
        return this == INCOMPLETE || isAdmitted(visitType);
    }

    /**
     * Supporting documents may be added or removed while the request awaits a decision (PENDING, DISCHARGE_REQUESTED),
     * has been sent back for more information (INCOMPLETE), or is an admitted inpatient stay.
     */
    public boolean acceptsDocuments(VisitType visitType) {
        return isAwaitingDecision() || this == INCOMPLETE || isAdmitted(visitType);
    }
}

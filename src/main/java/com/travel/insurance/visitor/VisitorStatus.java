package com.travel.insurance.visitor;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum VisitorStatus {
    PENDING,
    ACTIVE,
    DEACTIVATED,
    SUSPENDED,
    /** Benefit-only: set by the expiry job once a VisitorBenefit passes its expiryDate; terminal. */
    EXPIRED;

    // Lifecycle: PENDING -> ACTIVE, ACTIVE <-> SUSPENDED, and DEACTIVATED is terminal.
    // EXPIRED is applied to benefits only, never as a manual visitor transition.
    private static final Map<VisitorStatus, Set<VisitorStatus>> ALLOWED_TRANSITIONS = Map.of(
            PENDING, EnumSet.of(ACTIVE),
            ACTIVE, EnumSet.of(SUSPENDED, DEACTIVATED),
            SUSPENDED, EnumSet.of(ACTIVE, DEACTIVATED),
            DEACTIVATED, EnumSet.noneOf(VisitorStatus.class),
            EXPIRED, EnumSet.noneOf(VisitorStatus.class));

    public boolean canTransitionTo(VisitorStatus target) {
        return ALLOWED_TRANSITIONS.get(this).contains(target);
    }
}

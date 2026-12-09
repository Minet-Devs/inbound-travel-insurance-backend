package com.travel.insurance.visitor;

import java.util.UUID;

/**
 * Published when a single visitor is created. Not published for rows created by the bulk upload job, which
 * deliberately triggers none of the per-visitor side effects (benefits, Minet sync, activation email); the
 * job consumes insurer policy tokens itself in batches.
 */
public record VisitorCreatedEvent(UUID visitorId, UUID policyId) {
}

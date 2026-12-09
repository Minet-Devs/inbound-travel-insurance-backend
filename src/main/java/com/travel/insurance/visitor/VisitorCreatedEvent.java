package com.travel.insurance.visitor;

import java.util.UUID;

/**
 * Published when a visitor is created. {@code bulk} marks rows created by the bulk upload job: the
 * benefit provisioning, policy-token consumption, Minet sync and activation-email listeners skip those,
 * because the job performs the same work in batches once a chunk of rows has been created.
 */
public record VisitorCreatedEvent(UUID visitorId, UUID policyId, boolean bulk) {

    public VisitorCreatedEvent(UUID visitorId, UUID policyId) {
        this(visitorId, policyId, false);
    }
}

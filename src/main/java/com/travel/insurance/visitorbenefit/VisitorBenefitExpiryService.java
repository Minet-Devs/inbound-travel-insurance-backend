package com.travel.insurance.visitorbenefit;

import java.util.UUID;

/**
 * Guards claim and pre-authorization requests against benefits that have expired. Kept apart from
 * {@link VisitorBenefitService} (which depends on ClaimService) to avoid a circular dependency.
 */
public interface VisitorBenefitExpiryService {

    /**
     * Throws {@code IllegalStateException} (409) when the visitor's benefit is {@code CANCELLED}, is
     * {@code EXPIRED}, or its {@code expiryDate} has been reached. Does nothing when the visitor holds no such benefit.
     */
    void assertNotExpired(UUID visitorId, UUID benefitId);
}

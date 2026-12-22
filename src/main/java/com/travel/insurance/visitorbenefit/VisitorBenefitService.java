package com.travel.insurance.visitorbenefit;

import com.travel.insurance.visitorbenefit.dto.VisitorBenefitRequest;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface VisitorBenefitService {

    VisitorBenefitResponse create(VisitorBenefitRequest request);

    /**
     * Gives each (newly created) visitor every benefit in the global catalog at the catalog limit and the
     * visitor's status, loading the catalog once and inserting in one batch, then publishes a
     * {@code VisitorBenefitAssignedEvent} per visitor so held-back activation emails go out. Batched
     * equivalent of {@code VisitorCreatedListener}; it does not check for existing assignments.
     */
    void provisionCatalogBenefits(Collection<UUID> visitorIds);

    /**
     * Assigns every global catalog benefit the visitor with this passport number does not already hold
     * (at the catalog limit and the visitor's status) and returns all of the visitor's benefits. Publishes a
     * {@code VisitorBenefitAssignedEvent} only when at least one benefit was created. Idempotent; throws
     * {@code ResourceNotFoundException} when no visitor has the passport number.
     */
    List<VisitorBenefitResponse> provisionMissingCatalogBenefitsByPassportNumber(String passportNumber);

    /** Same as {@link #provisionMissingCatalogBenefitsByPassportNumber}, for the visitor with this id. */
    List<VisitorBenefitResponse> provisionMissingCatalogBenefits(UUID visitorId);

    /**
     * Sets every benefit of the visitor with this passport number to {@code CANCELLED} (terminal) and
     * returns all of the visitor's benefits. Benefits already EXPIRED, DEACTIVATED or CANCELLED are left
     * alone. Throws {@code ResourceNotFoundException} when no visitor has the passport number, and
     * {@code IllegalStateException} (409) when none of the benefits can be cancelled.
     */
    List<VisitorBenefitResponse> cancelByPassportNumber(String passportNumber);

    VisitorBenefitResponse getById(UUID id);

    Page<VisitorBenefitResponse> list(UUID visitorId, Pageable pageable);

    List<VisitorBenefitResponse> listAllByVisitor(UUID visitorId);

    VisitorBenefitResponse update(UUID id, VisitorBenefitRequest request);

    void delete(UUID id);

    VisitorBenefit getEntityById(UUID id);

    /**
     * Marks every benefit whose {@code expiryDate} is on or before {@code today} as {@code EXPIRED}
     * (benefits already EXPIRED or DEACTIVATED are left alone). Returns how many were changed.
     */
    int expireDueBenefits(LocalDate today);
}

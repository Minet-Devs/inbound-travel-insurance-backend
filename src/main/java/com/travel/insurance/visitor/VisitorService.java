package com.travel.insurance.visitor;

import com.travel.insurance.visitor.dto.AgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.InsurerAgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.InsurerVisitorCount;
import com.travel.insurance.visitor.dto.PublicPurchaseDetails;
import com.travel.insurance.visitor.dto.VisitorEntryExitUpdate;
import com.travel.insurance.visitor.dto.VisitorIdentity;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitor.dto.VisitorStatusUpdate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface VisitorService {

    VisitorResponse create(VisitorRequest request);

    /**
     * Creates a {@code PENDING} visitor for the public purchase flow: same validation, quota check and
     * events as {@link #create}, but no certificate until the visitor is activated after payment.
     */
    VisitorResponse createPendingForPublicPurchase(VisitorRequest request, PublicPurchaseDetails details);

    /**
     * Same as {@link #create} but publishes a {@code VisitorCreatedEvent} flagged {@code bulk}, so the
     * per-visitor side effects (benefits, policy token, Minet sync, activation email) are skipped and
     * left to the bulk job to perform in batches.
     */
    VisitorResponse createForBulk(VisitorRequest request);

    /** Records where the public-purchase uploads (face photo, passport bio page) were stored. */
    void attachPublicPurchaseFiles(UUID id, String facePhotoUrl, String passportBioPageUrl);

    /** Stamps the provider payment reference and the premium actually paid. */
    void recordPayment(UUID id, String paymentReference, BigDecimal premiumAmountPaid);

    VisitorResponse getById(UUID id);

    List<VisitorResponse> listByPolicyId(UUID policyId);

    VisitorResponse getByPassportNumber(String passportNumber);

    /** Looks a visitor up by certificate serial number; {@code ResourceNotFoundException} when unknown. */
    VisitorResponse getByCertificateSerialNumber(String certificateSerialNumber);

    /**
     * Up to {@code limit} visitors not yet sent to Minet, oldest first, flagging each one
     * {@code sent_to_minet = true} in the same transaction so the next call returns the next batch.
     */
    List<VisitorResponse> takeNotSentToMinet(int limit);

    /** Exact passport match via the blind index; empty when no visitor has it. */
    Optional<UUID> findIdByPassportNumber(String passportNumber);

    Page<VisitorResponse> list(UUID insurerId, Pageable pageable);

    List<VisitorResponse> listForExport(UUID insurerId, VisitorStatus status,
                                        LocalDate dateFrom, LocalDate dateTo);

    /** Total visitors (any status) per insurer; every insurer is listed, including those with zero. */
    List<InsurerVisitorCount> countByInsurer();

    /**
     * Total visitors (any status) per age group, by age today: "0-2" (0 to under 3),
     * "3-17" (3 to under 18), "18+" and "Unknown" (age not populated). All four groups are
     * always returned, in that order, so they sum to the total visitor count.
     */
    List<AgeGroupVisitorCount> countByAgeGroup();

    /**
     * Age-group breakdown (same "0-2", "3-17", "18+", "Unknown" buckets, always all four) per insurer, any
     * visitor status. Every insurer is listed, including those with zero visitors.
     */
    List<InsurerAgeGroupVisitorCount> countByInsurerAndAgeGroup();

    /** Name and passport number by visitor id for the given ids; unknown ids are absent from the map. */
    Map<UUID, VisitorIdentity> identitiesByIds(Collection<UUID> visitorIds);

    VisitorResponse update(UUID id, VisitorRequest request);

    void delete(UUID id);

    Visitor getEntityById(UUID id);

    void markActivationEmailSent(UUID id);

    /** Flags the visitor as synced to Minet ({@code sent_to_minet = true}). */
    void markSentToMinet(UUID id);

    /**
     * IDs of ACTIVE visitors created in {@code (createdAfter, createdBefore)} whose activation
     * email has not been sent yet, newest first, at most {@code limit}.
     */
    List<UUID> findIdsAwaitingActivationEmail(Instant createdAfter, Instant createdBefore, int limit);

    Visitor getEntityByPassportNumber(String passportNumber);

    Optional<Visitor> findByEmail(String email);

    VisitorResponse updateVisitorStatus(UUID id, VisitorStatusUpdate visitorStatusUpdate);

    VisitorResponse updateVisitorStatusByPassportNumber(String passportNumber,
                                                        VisitorStatusUpdate visitorStatusUpdate);

    VisitorResponse updateEntryExitByPassportNumber(String passportNumber,
                                                     VisitorEntryExitUpdate entryExitUpdate);
}

package com.travel.insurance.visitor;

import com.travel.insurance.visitor.dto.AgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.InsurerAgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.CountryVisitorCount;
import com.travel.insurance.visitor.dto.InsurerVisitorCount;
import com.travel.insurance.visitor.dto.FetchedByInsurerUpdateResponse;
import com.travel.insurance.visitor.dto.InsurerVisitorResponse;
import com.travel.insurance.visitor.dto.InsurerVisitorTrendBucket;
import com.travel.insurance.visitor.dto.TrendPeriod;
import com.travel.insurance.visitor.dto.VisitorEntryExitUpdate;
import com.travel.insurance.visitor.dto.VisitorIdentity;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitor.dto.VisitorStatusUpdate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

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
     * Same as {@link #create} but publishes a {@code VisitorCreatedEvent} flagged {@code bulk}, so the
     * per-visitor side effects (benefits, policy token, Minet sync, activation email) are skipped and
     * left to the bulk job to perform in batches.
     */
    VisitorResponse createForBulk(VisitorRequest request);

    /**
     * Creates a chunk of visitors in one transaction with JDBC-batched inserts: each distinct policy and
     * insurer is read once, duplicate passports are found with one query, and certificate serials come from
     * one sequence round trip. A row that fails validation (policy, cover period, nationality, quota,
     * duplicate passport) is reported in its slot of the result and does not affect the others. If the
     * database rejects the batch itself the whole transaction rolls back and the exception propagates, so the
     * caller can retry the rows one by one with {@link #createForBulk}. Events are flagged {@code bulk}.
     *
     * @return one result per input row, in order
     */
    List<BulkCreateResult> createBatchForBulk(List<VisitorRequest> requests);

    /** The visitors with these ids, in no particular order; unknown ids are simply absent. */
    List<Visitor> getEntitiesByIds(java.util.Collection<UUID> ids);

    /** Marks all of these visitors sent to Minet with one statement (REQUIRES_NEW, like {@link #markSentToMinet}). */
    void markAllSentToMinet(java.util.Collection<UUID> ids);

    VisitorResponse getById(UUID id);

    /** ISO 3166-1 alpha-3 codes of nationalities exempt from the inbound policy, sorted. */
    List<String> getExemptNationalities();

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

    Page<InsurerVisitorResponse> listByInsurer(UUID insurerId, Pageable pageable);

    FetchedByInsurerUpdateResponse updateFetchedByInsurerByPassportNumbers(
            List<String> passportNumbers, boolean fetchedByInsurer);

    List<VisitorResponse> listForExport(UUID insurerId, VisitorStatus status,
                                        LocalDate dateFrom, LocalDate dateTo);

    /**
     * Total visitors (any status) per insurer; every insurer is listed, including those with zero.
     * With a {@code month} (1-12) only visitors registered in that month are counted, in
     * {@code year} (defaults to the current year); a {@code year} without a {@code month} is rejected.
     */
    List<InsurerVisitorCount> countByInsurer(Integer month, Integer year);

    /** Visitors per insurer created from {@code from} to {@code to} inclusive (UTC days). */
    List<InsurerVisitorCount> countByInsurerBetween(LocalDate from, LocalDate to);

    /**
     * Visitors registered per insurer in each bucket of the trailing window (12 weeks, 12 months or 5 years,
     * oldest first, current bucket last). Every insurer appears in every bucket, zero-filled; when
     * {@code insurerId} is given only that insurer is returned.
     */
    List<InsurerVisitorTrendBucket> trendByInsurer(TrendPeriod period, UUID insurerId);

    /**
     * Total visitors (any status) per nationality (ISO alpha-3, upper-cased), ordered by country code.
     * With a {@code country} only that nationality is returned (case-insensitive; a zero row when it has
     * no visitors). {@code month}/{@code year} restrict to visitors registered in that month, as in
     * {@link #countByInsurer}.
     */
    List<CountryVisitorCount> countByCountry(String country, Integer month, Integer year);

    /**
     * Total visitors (any status) per age group, by age today: "0-2" (0 to under 3),
     * "3-17" (3 to under 18), "18+" and "Unknown" (age not populated). All four groups are
     * always returned, in that order, so they sum to the total visitor count.
     */
    List<AgeGroupVisitorCount> countByAgeGroup();

    /**
     * Age-group breakdown (same "0-2", "3-17", "18+", "Unknown" buckets, always all four) per insurer, any
     * visitor status. Every insurer is listed, including those with zero visitors. Restricted to visitors
     * registered (createdDate, UTC) in {@code month}/{@code year} (year defaults to the current one) or
     * in the inclusive {@code from}..{@code to} range; with neither it covers all visitors. A range wins
     * over a month; same validation as {@link #countByInsurer} / {@link #countByInsurerBetween}.
     */
    List<InsurerAgeGroupVisitorCount> countByInsurerAndAgeGroup(
            Integer month, Integer year, LocalDate from, LocalDate to);

    /** Nationality (as stored) by visitor id for the given ids; unknown ids are absent from the map. */
    Map<UUID, String> nationalitiesByIds(Collection<UUID> visitorIds);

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

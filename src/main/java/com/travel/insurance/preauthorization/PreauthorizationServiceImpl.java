package com.travel.insurance.preauthorization;

import com.travel.insurance.common.util.MinetRecordGuard;
import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.actor.ActorContext;
import com.travel.insurance.benefit.Benefit;
import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.common.exception.ExchangeRateUnavailableException;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.common.messaging.EventPublisher;
import com.travel.insurance.common.service.CurrencyConversionService;
import com.travel.insurance.common.util.AuthenticatedUser;
import com.travel.insurance.common.util.SecurityUtils;
import com.travel.insurance.config.RabbitConfig;
import com.travel.insurance.icd11.Icd11Code;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.medicalservice.MedicalServiceService;
import com.travel.insurance.minet.MinetPreauthOutbox;
import com.travel.insurance.policy.Policy;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.policy.PolicyStatus;
import com.travel.insurance.insurer.dto.InsurerResponse;
import com.travel.insurance.preauthorization.dto.CountryPreauthorizationTotal;
import com.travel.insurance.preauthorization.dto.InsurerPreauthorizationDistribution;
import com.travel.insurance.preauthorization.dto.OfflineApproval;
import com.travel.insurance.preauthorization.dto.PreauthorizationDashboardSummary;
import com.travel.insurance.preauthorization.dto.ServiceProviderPreauthorizationDistribution;
import com.travel.insurance.icd11.dto.Icd11CodeResponse;
import com.travel.insurance.preauthorization.dto.PreauthorizationDecisionRequest;
import com.travel.insurance.common.domain.MinetImportResult;
import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.domain.VisitType;
import com.travel.insurance.preauthorization.dto.PreauthorizationDischargeRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationEnhancementRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationEnhancementResponse;
import com.travel.insurance.preauthorization.dto.PreauthorizationItemDecisionRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationItemRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationListSummary;
import com.travel.insurance.preauthorization.dto.PreauthorizationRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationSearchCriteria;
import com.travel.insurance.preauthorization.dto.PreauthorizationUpdateRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationResponse;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitorbenefit.VisitorBenefitExpiryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class PreauthorizationServiceImpl implements PreauthorizationService {

    private static final Set<PreauthorizationStatus> DECISION_STATUSES = EnumSet.of(
            PreauthorizationStatus.APPROVED,
            PreauthorizationStatus.PARTIALLY_APPROVED,
            PreauthorizationStatus.INCOMPLETE,
            PreauthorizationStatus.REJECTED);
    /** A discharge request is approved, or sent back to the admitted (partially approved) stay. */
    private static final Set<PreauthorizationStatus> DISCHARGE_DECISION_STATUSES = EnumSet.of(
            PreauthorizationStatus.DISCHARGE_APPROVED,
            PreauthorizationStatus.PARTIALLY_APPROVED);
    private static final int MAX_EXPORT_ROWS = 10_000;

    private static final Set<PreauthorizationStatus> GRANTED_STATUSES =
            EnumSet.of(PreauthorizationStatus.APPROVED, PreauthorizationStatus.PARTIALLY_APPROVED,
                    PreauthorizationStatus.DISCHARGE_APPROVED);
    private static final int DEFAULT_TOP_SERVICE_PROVIDERS = 10;
    private static final String OFFLINE_APPROVAL_REASON = "Offline approval (bulk upload)";

    private final PreauthorizationRepository preauthorizationRepository;
    private final PreauthorizationEnhancementRepository preauthorizationEnhancementRepository;
    private final PreauthorizationItemRepository preauthorizationItemRepository;
    private final PreauthorizationMapper preauthorizationMapper;
    private final PolicyService policyService;
    private final BenefitService benefitService;
    private final VisitorService visitorService;
    private final Icd11CodeService icd11CodeService;
    private final ServiceProviderService serviceProviderService;
    private final InsurerService insurerService;
    private final MedicalServiceService medicalServiceService;
    private final EventPublisher eventPublisher;
    private final CurrencyConversionService currencyConversionService;
    private final MinetPreauthOutbox minetPreauthOutbox;
    private final ActorContext actorContext;
    private final VisitorBenefitExpiryService visitorBenefitExpiryService;

    @Override
    public PreauthorizationResponse create(PreauthorizationRequest request) {
        Policy policy = validatePolicyActive(request.policyId());
        validateVisitorExists(request.visitorId());
        validateBenefitExists(request.benefitId());
        visitorBenefitExpiryService.assertNotExpired(request.visitorId(), request.benefitId());
        icd11CodeService.getEntityById(request.icd11CodeId());
        serviceProviderService.getById(request.serviceProviderId());
        if (request.medicalServiceId() != null) {
            medicalServiceService.getById(request.medicalServiceId());
        }
        Preauthorization preauthorization = preauthorizationMapper.toEntity(request);
        preauthorization.setInsurerId(policy.getInsurerId());
        preauthorization.setMinetPreauthType(actorContext.captureType());
        preauthorization.setExchangeRate(lookupKesToUsdRate());
        Preauthorization saved = preauthorizationRepository.save(preauthorization);
        PreauthorizationEnhancement enhancement = preauthorizationEnhancementRepository.save(
                preauthorizationMapper.toEnhancement(saved.getId(), request));
        saveItems(enhancement.getId(), request.preauthorizationItems());
        minetPreauthOutbox.markChanged(saved);
        return enrich(saved);
    }

    @Override
    public PreauthorizationResponse update(UUID id, PreauthorizationUpdateRequest request) {
        Preauthorization preauthorization = getEntityById(id);
        assertVisibleToCurrentUser(preauthorization);
        MinetRecordGuard.assertEditable(preauthorization.getSource(), "pre-authorization");
        Policy policy = validatePolicyActive(request.policyId());
        validateVisitorExists(request.visitorId());
        validateBenefitExists(request.benefitId());
        visitorBenefitExpiryService.assertNotExpired(request.visitorId(), request.benefitId());
        if (request.icd11CodeId() != null) {
            icd11CodeService.getEntityById(request.icd11CodeId());
        }
        serviceProviderService.getById(request.serviceProviderId());
        if (request.medicalServiceId() != null) {
            medicalServiceService.getById(request.medicalServiceId());
        }
        preauthorization.setPolicyId(request.policyId());
        preauthorization.setInsurerId(policy.getInsurerId());
        preauthorization.setVisitorId(request.visitorId());
        preauthorization.setIcd11CodeId(request.icd11CodeId());
        preauthorization.setBenefitId(request.benefitId());
        preauthorization.setServiceProviderId(request.serviceProviderId());
        preauthorization.setRequestedAmount(request.requestedAmount());
        preauthorization.setServiceDescription(request.serviceDescription());
        preauthorization.setVisitType(request.visitType());
        applyOptionalUpdates(preauthorization, request);
        Preauthorization saved = preauthorizationRepository.save(preauthorization);

        // An edit replaces the latest round's lines; earlier rounds are history and stay untouched.
        PreauthorizationEnhancement enhancement = preauthorizationEnhancementRepository
                .findFirstByPreauthorizationIdOrderByRoundNumberDesc(id)
                .orElseGet(() -> {
                    PreauthorizationEnhancement created = new PreauthorizationEnhancement();
                    created.setPreauthorizationId(id);
                    return created;
                });
        enhancement.setMedicalServiceId(request.medicalServiceId());
        enhancement.setRequestedAmount(enhancement.getRoundNumber() > 1
                ? sumItemAmounts(request.preauthorizationItems())
                : request.requestedAmount());
        PreauthorizationEnhancement savedEnhancement = preauthorizationEnhancementRepository.save(enhancement);
        preauthorizationItemRepository.deleteAll(
                preauthorizationItemRepository.findAllByEnhancementId(savedEnhancement.getId()));
        saveItems(savedEnhancement.getId(), request.preauthorizationItems());
        minetPreauthOutbox.markChanged(saved);
        return enrich(saved);
    }

    /** Optional fields of an update: omitted (null) leaves the stored value untouched. */
    private void applyOptionalUpdates(Preauthorization preauthorization, PreauthorizationUpdateRequest request) {
        if (request.approvedAmount() != null) {
            if (request.approvedAmount().compareTo(preauthorization.getRequestedAmount()) > 0) {
                throw new IllegalArgumentException("Approved amount cannot exceed requested amount");
            }
            preauthorization.setApprovedAmount(request.approvedAmount());
        }
        if (request.exchangeRate() != null) {
            preauthorization.setExchangeRate(request.exchangeRate());
        }
        if (request.approvedAmountInDollars() != null) {
            preauthorization.setApprovedAmountInDollars(request.approvedAmountInDollars());
        } else if (request.approvedAmount() != null || request.exchangeRate() != null) {
            preauthorization.setApprovedAmountInDollars(toDollars(preauthorization));
        }
        if (request.status() != null) {
            preauthorization.setStatus(request.status());
        }
        if (request.decisionReason() != null) {
            preauthorization.setDecisionReason(request.decisionReason());
        }
        if (request.decidedBy() != null) {
            preauthorization.setDecidedBy(request.decidedBy());
        }
        if (request.decidedAt() != null) {
            preauthorization.setDecidedAt(request.decidedAt());
        }
        if (request.convertedToClaim() != null) {
            preauthorization.setConvertedToClaim(request.convertedToClaim());
        }
        if (request.treatmentDate() != null) {
            preauthorization.setTreatmentDate(request.treatmentDate());
        }
        if (request.dischargeDate() != null) {
            preauthorization.setDischargeDate(request.dischargeDate());
        }
    }

    @Override
    public UUID createOfflineApproval(OfflineApproval approval) {
        Visitor visitor = visitorService.getEntityById(approval.visitorId());
        Policy policy = validatePolicyActive(visitor.getPolicyId());
        validateBenefitExists(approval.benefitId());
        serviceProviderService.getById(approval.serviceProviderId());
        if (preauthorizationRepository
                .existsByVisitorIdAndServiceProviderIdAndBenefitIdAndTreatmentDateAndRequestedAmount(
                        approval.visitorId(), approval.serviceProviderId(), approval.benefitId(),
                        approval.treatmentDate(), approval.amount())) {
            throw new IllegalStateException("A matching pre-authorization already exists");
        }
        Preauthorization preauthorization = new Preauthorization();
        preauthorization.setPolicyId(policy.getId());
        preauthorization.setInsurerId(policy.getInsurerId());
        preauthorization.setVisitorId(approval.visitorId());
        preauthorization.setBenefitId(approval.benefitId());
        preauthorization.setServiceProviderId(approval.serviceProviderId());
        preauthorization.setRequestedAmount(approval.amount());
        preauthorization.setApprovedAmount(approval.amount());
        preauthorization.setVisitType(approval.visitType());
        preauthorization.setTreatmentDate(approval.treatmentDate());
        preauthorization.setDischargeDate(approval.dischargeDate());
        preauthorization.setExchangeRate(lookupKesToUsdRate());
        preauthorization.setApprovedAmountInDollars(toDollars(preauthorization));
        preauthorization.setStatus(PreauthorizationStatus.APPROVED);
        preauthorization.setDecisionReason(OFFLINE_APPROVAL_REASON);
        Preauthorization saved = preauthorizationRepository.save(preauthorization);
        minetPreauthOutbox.markChanged(saved);
        return saved.getId();
    }

    /**
     * Creates the pre-authorization Minet made for one of its members on an INBOUND scheme, with its service
     * lines as round 1. Minet decides it: its status is mapped with {@link MinetPreauthStatus} (pending when
     * the status says nothing about the decision). A re-send of one already imported changes nothing.
     */
    @Override
    public MinetImportResult importFromMinet(MinetPreauthImport source) {
        Optional<Preauthorization> existing = preauthorizationRepository.findByMinetPreauthId(source.minetPreauthId());
        if (existing.isPresent()) {
            return new MinetImportResult(existing.get().getId(), false);
        }
        Visitor visitor = visitorService.getEntityById(source.visitorId());
        Policy policy = policyService.getEntityById(visitor.getPolicyId());
        validateBenefitExists(source.benefitId());
        serviceProviderService.getById(source.serviceProviderId());
        if (source.icd11CodeId() != null) {
            icd11CodeService.getEntityById(source.icd11CodeId());
        }

        BigDecimal requested = source.requestedAmount() != null ? source.requestedAmount() : BigDecimal.ZERO;
        Preauthorization preauthorization = new Preauthorization();
        preauthorization.setPolicyId(policy.getId());
        preauthorization.setInsurerId(policy.getInsurerId());
        preauthorization.setVisitorId(visitor.getId());
        preauthorization.setBenefitId(source.benefitId());
        preauthorization.setServiceProviderId(source.serviceProviderId());
        preauthorization.setIcd11CodeId(source.icd11CodeId());
        preauthorization.setRequestedAmount(requested);
        preauthorization.setApprovedAmount(source.approvedAmount());
        preauthorization.setVisitType(source.visitType());
        preauthorization.setTreatmentDate(source.treatmentDate() != null ? source.treatmentDate() : LocalDate.now());
        preauthorization.setDischargeDate(source.dischargeDate());
        preauthorization.setServiceDescription(source.serviceDescription());
        preauthorization.setStatus(MinetPreauthStatus.fromMinet(source.minetStatus())
                .orElse(PreauthorizationStatus.PENDING));
        if (source.minetStatus() != null && !source.minetStatus().isBlank()) {
            preauthorization.setMinetStatus(source.minetStatus().trim());
        }
        preauthorization.setStatusChangedAt(Instant.now());
        preauthorization.setSource(RecordSource.MINET);
        preauthorization.setMinetPreauthId(source.minetPreauthId());
        preauthorization.setMinetPreauthNumber(source.minetPreauthNumber());
        preauthorization.setMinetPreauthType(source.type());
        preauthorization.setExchangeRate(lookupKesToUsdRate());
        preauthorization.setApprovedAmountInDollars(toDollars(preauthorization));
        Preauthorization saved = preauthorizationRepository.save(preauthorization);

        PreauthorizationEnhancement round = new PreauthorizationEnhancement();
        round.setPreauthorizationId(saved.getId());
        round.setRequestedAmount(requested);
        round.setApprovedAmount(source.approvedAmount());
        round = preauthorizationEnhancementRepository.save(round);
        UUID roundId = round.getId();
        List<PreauthorizationItem> items = Optional.ofNullable(source.items()).orElse(List.of()).stream()
                .filter(item -> item.amount() != null && item.amount().signum() > 0)
                .map(item -> toItem(roundId, item))
                .toList();
        preauthorizationItemRepository.saveAll(items);
        return new MinetImportResult(saved.getId(), true);
    }

    private static PreauthorizationItem toItem(UUID roundId, MinetPreauthImport.Item source) {
        BigDecimal quantity = source.quantity() != null && source.quantity().signum() > 0
                ? source.quantity() : BigDecimal.ONE;
        PreauthorizationItem item = new PreauthorizationItem();
        item.setEnhancementId(roundId);
        item.setDescription(source.description() == null || source.description().isBlank()
                ? "Service" : source.description().trim());
        item.setQuantity(quantity);
        item.setUnitPrice(source.unitPrice() != null && source.unitPrice().signum() > 0
                ? source.unitPrice() : source.amount().divide(quantity, 2, RoundingMode.HALF_UP));
        item.setAmount(source.amount());
        item.setServiceDate(source.serviceDate());
        return item;
    }

    @Override
    public boolean applyMinetStatusUpdate(UUID id, String eventId, String status, BigDecimal approvedAmount,
                                          Instant changedAt, List<String> comments) {
        Preauthorization preauthorization = getEntityById(id);
        if (eventId != null && eventId.equals(preauthorization.getMinetLastEventId())) {
            log.info("Minet event {} already applied to pre-authorization {}; ignoring", eventId, id);
            return false;
        }
        if (changedAt != null && preauthorization.getStatusChangedAt() != null
                && changedAt.isBefore(preauthorization.getStatusChangedAt())) {
            log.info("Minet event {} for pre-authorization {} is older than the last update; ignoring", eventId, id);
            return false;
        }
        if (status != null && !status.isBlank()) {
            preauthorization.setMinetStatus(status.trim());
            Optional<PreauthorizationStatus> mapped = MinetPreauthStatus.fromMinet(status);
            if (mapped.isPresent()) {
                preauthorization.setStatus(mapped.get());
            } else {
                log.info("Minet status '{}' for pre-authorization {} does not change its decision", status, id);
            }
        }
        if (approvedAmount != null) {
            preauthorization.setApprovedAmount(approvedAmount);
            if (preauthorization.getExchangeRate() == null) {
                preauthorization.setExchangeRate(lookupKesToUsdRate());
            }
            preauthorization.setApprovedAmountInDollars(toDollars(preauthorization));
        }
        preauthorization.setStatusChangedAt(changedAt != null ? changedAt : Instant.now());
        if (comments != null) {
            String joined = comments.stream().filter(c -> c != null && !c.isBlank())
                    .collect(Collectors.joining("\n"));
            if (!joined.isEmpty()) {
                preauthorization.setStatusComments(joined);
            }
        }
        if (eventId != null) {
            preauthorization.setMinetLastEventId(eventId);
        }
        preauthorizationRepository.save(preauthorization);
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public PreauthorizationResponse getById(UUID id) {
        Preauthorization preauthorization = getEntityById(id);
        assertVisibleToCurrentUser(preauthorization);
        return enrich(preauthorization);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<PreauthorizationResponse> list(UUID insurerId, Pageable pageable) {
        return search(PreauthorizationSearchCriteria.byInsurer(insurerId), pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<PreauthorizationResponse> search(PreauthorizationSearchCriteria criteria, Pageable pageable) {
        DashboardScope scope = resolveDashboardScope();
        if (scope.empty()) {
            return Page.empty(pageable);
        }
        return preauthorizationRepository.findAll(buildSpecification(criteria, scope), pageable).map(this::enrich);
    }

    @Override
    @Transactional(readOnly = true)
    public PreauthorizationListSummary summary(PreauthorizationSearchCriteria criteria) {
        Map<PreauthorizationStatus, Long> counts = new EnumMap<>(PreauthorizationStatus.class);
        for (PreauthorizationStatus status : PreauthorizationStatus.values()) {
            counts.put(status, 0L);
        }
        DashboardScope scope = resolveDashboardScope();
        if (scope.empty()) {
            return new PreauthorizationListSummary(0, counts, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        Specification<Preauthorization> filtered = buildSpecification(criteria.withoutStatus(), scope);
        counts.putAll(preauthorizationRepository.countByStatus(filtered));
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        if (total == 0) {
            return new PreauthorizationListSummary(0, counts, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        return new PreauthorizationListSummary(total, counts,
                preauthorizationRepository.sum(filtered, "requestedAmount"),
                preauthorizationRepository.sum(filtered, "approvedAmount"));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PreauthorizationResponse> listForExport(PreauthorizationSearchCriteria criteria) {
        return search(criteria, PageRequest.of(0, MAX_EXPORT_ROWS, Sort.by(Sort.Direction.DESC, "createdDate")))
                .getContent();
    }

    @Override
    public PreauthorizationResponse submitEnhancement(UUID id, PreauthorizationEnhancementRequest request) {
        Preauthorization preauthorization = getEntityById(id);
        assertVisibleToCurrentUser(preauthorization);
        MinetRecordGuard.assertEditable(preauthorization.getSource(), "pre-authorization");
        if (!preauthorization.getStatus().acceptsEnhancement(preauthorization.getVisitType())) {
            throw new IllegalStateException("Only an INCOMPLETE, APPROVED or PARTIALLY_APPROVED pre-authorization "
                    + "can be enhanced; it is " + preauthorization.getStatus());
        }
        if (Boolean.TRUE.equals(preauthorization.getConvertedToClaim())) {
            throw new IllegalStateException("Pre-authorization has already been converted to a claim; "
                    + "services can no longer be added");
        }
        openRound(preauthorization, request.medicalServiceId(), request.preauthorizationItems(), false, null);
        preauthorization.setStatus(PreauthorizationStatus.PENDING);
        Preauthorization saved = preauthorizationRepository.save(preauthorization);
        minetPreauthOutbox.markChanged(saved);
        return enrich(saved);
    }

    @Override
    public PreauthorizationResponse requestDischarge(UUID id, PreauthorizationDischargeRequest request) {
        Preauthorization preauthorization = getEntityById(id);
        assertVisibleToCurrentUser(preauthorization);
        MinetRecordGuard.assertEditable(preauthorization.getSource(), "pre-authorization");
        if (preauthorization.getVisitType() != VisitType.INPATIENT) {
            throw new IllegalStateException("Only an INPATIENT pre-authorization can be discharged");
        }
        if (!preauthorization.getStatus().isAdmitted(preauthorization.getVisitType())) {
            throw new IllegalStateException("Discharge can only be requested for an approved inpatient stay; it is "
                    + preauthorization.getStatus());
        }
        if (preauthorization.getTreatmentDate() != null
                && request.dischargeDate().isBefore(preauthorization.getTreatmentDate())) {
            throw new IllegalArgumentException("Discharge date cannot be before the treatment date");
        }
        openRound(preauthorization, request.medicalServiceId(), request.preauthorizationItems(), true,
                request.note());
        preauthorization.setDischargeDate(request.dischargeDate());
        preauthorization.setStatus(PreauthorizationStatus.DISCHARGE_REQUESTED);
        Preauthorization saved = preauthorizationRepository.save(preauthorization);
        minetPreauthOutbox.markChanged(saved);
        return enrich(saved);
    }

    /**
     * Appends a new round with the given lines (none for a discharge request without final services) and adds
     * their total to the pre-auth's requested amount.
     */
    private void openRound(Preauthorization preauthorization, UUID medicalServiceId,
                           List<PreauthorizationItemRequest> items, boolean discharge, String note) {
        if (medicalServiceId != null) {
            medicalServiceService.getById(medicalServiceId);
        }
        UUID id = preauthorization.getId();
        List<PreauthorizationEnhancement> rounds =
                preauthorizationEnhancementRepository.findAllByPreauthorizationIdOrderByRoundNumberAsc(id);
        if (rounds.isEmpty()) {
            // A pre-auth raised before rounds existed: record its original request as round 1 first.
            rounds = List.of(preauthorizationEnhancementRepository.save(originalRound(preauthorization)));
        }
        BigDecimal roundRequested = sumItemAmounts(items);
        PreauthorizationEnhancement round = new PreauthorizationEnhancement();
        round.setPreauthorizationId(id);
        round.setRoundNumber(rounds.get(rounds.size() - 1).getRoundNumber() + 1);
        round.setMedicalServiceId(medicalServiceId);
        round.setRequestedAmount(roundRequested);
        round.setDischarge(discharge);
        round.setNote(note);
        PreauthorizationEnhancement savedRound = preauthorizationEnhancementRepository.save(round);
        if (items != null && !items.isEmpty()) {
            saveItems(savedRound.getId(), items);
        }
        preauthorization.setRequestedAmount(preauthorization.getRequestedAmount().add(roundRequested));
    }

    private PreauthorizationEnhancement originalRound(Preauthorization preauthorization) {
        PreauthorizationEnhancement original = new PreauthorizationEnhancement();
        original.setPreauthorizationId(preauthorization.getId());
        original.setRoundNumber(1);
        original.setRequestedAmount(preauthorization.getRequestedAmount());
        original.setApprovedAmount(preauthorization.getApprovedAmount());
        original.setDecisionReason(preauthorization.getDecisionReason());
        original.setDecidedBy(preauthorization.getDecidedBy());
        original.setDecidedAt(preauthorization.getDecidedAt() != null
                ? preauthorization.getDecidedAt() : preauthorization.getUpdatedDate());
        return original;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<PreauthorizationResponse> listByVisitor(UUID visitorId, Pageable pageable) {
        return preauthorizationRepository.findAllByVisitorId(visitorId, pageable).map(this::enrich);
    }

    @Override
    public PreauthorizationResponse decide(UUID id, PreauthorizationDecisionRequest request) {
        Preauthorization preauthorization = getEntityById(id);
        MinetRecordGuard.assertEditable(preauthorization.getSource(), "pre-authorization");
        if (!preauthorization.getStatus().isAwaitingDecision()) {
            throw new IllegalStateException("Pre-authorization has already been decided");
        }
        boolean dischargeReview = preauthorization.getStatus() == PreauthorizationStatus.DISCHARGE_REQUESTED;
        if (dischargeReview) {
            if (!DISCHARGE_DECISION_STATUSES.contains(request.status())) {
                throw new IllegalArgumentException("A discharge request can only be approved (DISCHARGE_APPROVED) "
                        + "or sent back (PARTIALLY_APPROVED)");
            }
            if (request.status() == PreauthorizationStatus.PARTIALLY_APPROVED
                    && (request.reason() == null || request.reason().isBlank())) {
                throw new IllegalArgumentException("A reason is required to send a discharge request back");
            }
        } else if (!DECISION_STATUSES.contains(request.status())) {
            throw new IllegalArgumentException("Decision status must be one of " + DECISION_STATUSES);
        }
        List<PreauthorizationEnhancement> rounds =
                preauthorizationEnhancementRepository.findAllByPreauthorizationIdOrderByRoundNumberAsc(id);
        PreauthorizationEnhancement round = rounds.isEmpty() ? null : rounds.get(rounds.size() - 1);
        BigDecimal approvedEarlier = rounds.stream()
                .filter(r -> r != round && r.getApprovedAmount() != null)
                .map(PreauthorizationEnhancement::getApprovedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<PreauthorizationItem> items = round != null
                ? preauthorizationItemRepository.findAllByEnhancementId(round.getId())
                : List.of();
        applyDecision(preauthorization, round, items, approvedEarlier, request, dischargeReview);
        Preauthorization saved = preauthorizationRepository.save(preauthorization);
        minetPreauthOutbox.markChanged(saved);
        publishDecided(saved);
        return enrich(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public PreauthorizationDashboardSummary dashboardSummary(LocalDate dateFrom, LocalDate dateTo) {
        DashboardScope scope = resolveDashboardScope();
        if (scope.empty()) {
            return new PreauthorizationDashboardSummary(0, 0, 0, 0);
        }
        Map<PreauthorizationStatus, Long> counts = new EnumMap<>(PreauthorizationStatus.class);
        for (PreauthorizationStatusCount row : preauthorizationRepository.countByStatus(
                scope.insurerId(), scope.serviceProviderId(), startOf(dateFrom), endOf(dateTo))) {
            counts.put(row.getStatus(), row.getStatusCount());
        }
        return new PreauthorizationDashboardSummary(
                counts.values().stream().mapToLong(Long::longValue).sum(),
                counts.getOrDefault(PreauthorizationStatus.APPROVED, 0L)
                        + counts.getOrDefault(PreauthorizationStatus.DISCHARGE_APPROVED, 0L),
                counts.getOrDefault(PreauthorizationStatus.REJECTED, 0L),
                counts.getOrDefault(PreauthorizationStatus.PARTIALLY_APPROVED, 0L));
    }

    @Override
    @Transactional(readOnly = true)
    public List<InsurerPreauthorizationDistribution> distributionByInsurer(LocalDate dateFrom, LocalDate dateTo) {
        DashboardScope scope = resolveDashboardScope();
        if (scope.empty()) {
            return List.of();
        }
        Map<UUID, PreauthorizationDashboardTotal> totals = new HashMap<>();
        for (PreauthorizationDashboardTotal row : preauthorizationRepository.summarizeByInsurer(
                GRANTED_STATUSES, scope.insurerId(), scope.serviceProviderId(), startOf(dateFrom), endOf(dateTo))) {
            totals.put(row.getGroupId(), row);
        }
        List<InsurerPreauthorizationDistribution> result = new ArrayList<>();
        for (InsurerResponse insurer : insurerService.listAll()) {
            if (scope.insurerId() != null && !scope.insurerId().equals(insurer.id())) {
                continue;
            }
            PreauthorizationDashboardTotal total = totals.get(insurer.id());
            result.add(new InsurerPreauthorizationDistribution(insurer.id(), insurer.name(),
                    total != null ? total.getPreauthorizationCount() : 0,
                    total != null ? total.getApprovedAmount() : BigDecimal.ZERO));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ServiceProviderPreauthorizationDistribution> topServiceProviders(
            LocalDate dateFrom, LocalDate dateTo, Integer limit) {
        int top = limit != null ? limit : DEFAULT_TOP_SERVICE_PROVIDERS;
        if (top < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        DashboardScope scope = resolveDashboardScope();
        if (scope.empty()) {
            return List.of();
        }
        List<PreauthorizationDashboardTotal> totals = preauthorizationRepository.summarizeByServiceProvider(
                GRANTED_STATUSES, scope.insurerId(), scope.serviceProviderId(), startOf(dateFrom), endOf(dateTo));
        Map<UUID, String> names = serviceProviderService.namesByIds(
                totals.stream().map(PreauthorizationDashboardTotal::getGroupId).toList());
        return totals.stream()
                .sorted(Comparator.comparingLong(PreauthorizationDashboardTotal::getPreauthorizationCount).reversed()
                        .thenComparing(PreauthorizationDashboardTotal::getApprovedAmount, Comparator.reverseOrder()))
                .limit(top)
                .map(total -> new ServiceProviderPreauthorizationDistribution(total.getGroupId(),
                        names.get(total.getGroupId()), total.getPreauthorizationCount(), total.getApprovedAmount()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<CountryPreauthorizationTotal> totalsByCountry(
            PreauthorizationStatus status, LocalDate dateFrom, LocalDate dateTo) {
        DashboardScope scope = resolveDashboardScope();
        if (scope.empty()) {
            return List.of();
        }
        List<PreauthorizationVisitorTotal> totals = preauthorizationRepository.summarizeByVisitor(
                status, scope.insurerId(), scope.serviceProviderId(), startOf(dateFrom), endOf(dateTo));
        // Nationality is encrypted at rest, so visitors are rolled up to countries in memory.
        Map<UUID, String> nationalities = visitorService.nationalitiesByIds(
                totals.stream().map(PreauthorizationVisitorTotal::getVisitorId).toList());
        Map<String, CountryPreauthorizationTotal> byCountry = new TreeMap<>();
        for (PreauthorizationVisitorTotal total : totals) {
            String nationality = nationalities.get(total.getVisitorId());
            String country = nationality == null || nationality.isBlank()
                    ? "UNKNOWN" : nationality.trim().toUpperCase(Locale.ROOT);
            byCountry.merge(country,
                    new CountryPreauthorizationTotal(country, total.getPreauthorizationCount(),
                            total.getRequestedAmount(), total.getApprovedAmount()),
                    (a, b) -> new CountryPreauthorizationTotal(country,
                            a.preauthorizationCount() + b.preauthorizationCount(),
                            a.requestedAmount().add(b.requestedAmount()),
                            a.approvedAmount().add(b.approvedAmount())));
        }
        return List.copyOf(byCountry.values());
    }

    @Override
    public void delete(UUID id) {
        Preauthorization preauthorization = getEntityById(id);
        MinetRecordGuard.assertEditable(preauthorization.getSource(), "pre-authorization");
        preauthorizationRepository.delete(preauthorization);
    }

    @Override
    @Transactional(readOnly = true)
    public Preauthorization getEntityById(UUID id) {
        return preauthorizationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Preauthorization", id));
    }

    /** The rate is optional: an unavailable rate service must not block raising a pre-authorization. */
    private BigDecimal lookupKesToUsdRate() {
        try {
            return currencyConversionService.getExchangeRate("KES", "USD");
        } catch (ExchangeRateUnavailableException ex) {
            log.warn("KES->USD exchange rate unavailable; saving pre-authorization without it");
            return null;
        }
    }

    private void saveItems(UUID enhancementId, List<PreauthorizationItemRequest> itemRequests) {
        List<PreauthorizationItem> items = Optional.ofNullable(itemRequests).orElse(List.of()).stream()
                .map(itemRequest -> preauthorizationMapper.toItem(itemRequest, enhancementId))
                .toList();
        preauthorizationItemRepository.saveAll(items);
    }

    public void markPreAuthorizationConvertedToClaim(UUID id) {
        Preauthorization preauthorization = getEntityById(id);

        if (preauthorization.getStatus().isConvertibleToClaim(preauthorization.getVisitType()) &&!Boolean.TRUE.equals(preauthorization.getConvertedToClaim())) {
            preauthorization.setConvertedToClaim(true);

            preauthorizationRepository.save(preauthorization);
        }
    }

    @Override
    public void reassignServiceProvider(UUID id, UUID serviceProviderId) {
        Preauthorization preauthorization = getEntityById(id);
        MinetRecordGuard.assertEditable(preauthorization.getSource(), "pre-authorization");
        if (!java.util.Objects.equals(preauthorization.getServiceProviderId(), serviceProviderId)) {
            preauthorization.setServiceProviderId(serviceProviderId);
            minetPreauthOutbox.markChanged(preauthorizationRepository.save(preauthorization));
        }
    }

    private PreauthorizationResponse enrich(Preauthorization preauthorization) {
        policyService.getEntityById(preauthorization.getPolicyId());
        Visitor visitor = preauthorization.getVisitorId() != null
                ? visitorService.getEntityById(preauthorization.getVisitorId())
                : null;
        Icd11Code icd11Code = preauthorization.getIcd11CodeId() != null
                ? icd11CodeService.getEntityById(preauthorization.getIcd11CodeId())
                : null;
        Benefit benefit = benefitService.getEntityById(preauthorization.getBenefitId());
        var serviceProvider = serviceProviderService.getById(preauthorization.getServiceProviderId());

        List<PreauthorizationEnhancement> rounds = preauthorizationEnhancementRepository
                .findAllByPreauthorizationIdOrderByRoundNumberAsc(preauthorization.getId());
        Map<UUID, List<PreauthorizationItem>> itemsByRound = rounds.isEmpty()
                ? Map.of()
                : preauthorizationItemRepository.findAllByEnhancementIdIn(
                                rounds.stream().map(PreauthorizationEnhancement::getId).toList())
                        .stream()
                        .collect(Collectors.groupingBy(PreauthorizationItem::getEnhancementId));
        Map<UUID, String> medicalServiceNames = new HashMap<>();
        List<PreauthorizationEnhancementResponse> roundResponses = rounds.stream()
                .map(round -> preauthorizationMapper.toEnhancementResponse(round,
                        medicalServiceName(round.getMedicalServiceId(), medicalServiceNames),
                        itemsByRound.getOrDefault(round.getId(), List.of())))
                .toList();
        UUID medicalServiceId = rounds.isEmpty() ? null : rounds.get(0).getMedicalServiceId();

        return preauthorizationMapper.toResponse(
                preauthorization, visitor, icd11Code, benefit, serviceProvider,
                medicalServiceId, medicalServiceName(medicalServiceId, medicalServiceNames), roundResponses);
    }

    private String medicalServiceName(UUID medicalServiceId, Map<UUID, String> cache) {
        if (medicalServiceId == null) {
            return null;
        }
        return cache.computeIfAbsent(medicalServiceId, msId -> medicalServiceService.getById(msId).name());
    }

    /**
     * Decides the pending round. With service lines, each line gets its own decision and the round's
     * approved amount is the sum of the approved lines; without lines, the round is approved as a whole.
     * The pre-auth's approved amount accumulates over rounds; a REJECTED decision zeroes it. Declining every
     * line of a pre-auth that has nothing approved from earlier rounds rejects it outright.
     *
     * <p>Discharge review: approving decides the discharge round's final lines like any round (declining all of
     * them does not reject the stay); sending it back declines those lines and clears the requested
     * discharge date, leaving the earlier approvals in place.
     */
    private void applyDecision(Preauthorization preauthorization, PreauthorizationEnhancement round,
                               List<PreauthorizationItem> items, BigDecimal approvedEarlier,
                               PreauthorizationDecisionRequest request, boolean dischargeReview) {
        PreauthorizationStatus status = request.status();
        BigDecimal roundRequested = round != null ? round.getRequestedAmount() : preauthorization.getRequestedAmount();
        BigDecimal roundApproved;
        boolean sentBack = dischargeReview && status == PreauthorizationStatus.PARTIALLY_APPROVED;
        if (status == PreauthorizationStatus.REJECTED || sentBack) {
            items.forEach(item -> decline(item, null));
            roundApproved = BigDecimal.ZERO;
            if (sentBack) {
                preauthorization.setDischargeDate(null);
            }
        } else if (!items.isEmpty()) {
            roundApproved = applyItemDecisions(items, request.items());
            if (!dischargeReview && roundApproved.signum() == 0 && approvedEarlier.signum() == 0) {
                status = PreauthorizationStatus.REJECTED;
            }
        } else {
            roundApproved = request.approvedAmount() != null ? request.approvedAmount() : roundRequested;
            if (roundApproved.compareTo(roundRequested) > 0) {
                throw new IllegalArgumentException("Approved amount cannot exceed requested amount");
            }
        }
        if (!items.isEmpty()) {
            preauthorizationItemRepository.saveAll(items);
        }

        Instant now = Instant.now();
        UUID decidedBy = SecurityUtils.currentUser().map(AuthenticatedUser::userId).orElse(null);
        preauthorization.setStatus(status);
        preauthorization.setDecisionReason(request.reason());
        preauthorization.setApprovedAmount(status == PreauthorizationStatus.REJECTED
                ? BigDecimal.ZERO
                : approvedEarlier.add(roundApproved));
        preauthorization.setApprovedAmountInDollars(toDollars(preauthorization));
        preauthorization.setDecidedAt(now);
        preauthorization.setDecidedBy(decidedBy);
        if (round != null) {
            round.setApprovedAmount(roundApproved);
            round.setDecisionReason(request.reason());
            round.setDecidedAt(now);
            round.setDecidedBy(decidedBy);
            preauthorizationEnhancementRepository.save(round);
        }
    }

    /** Applies one decision per line; every line of the round must be decided exactly once. Returns the sum. */
    private BigDecimal applyItemDecisions(List<PreauthorizationItem> items,
                                          List<PreauthorizationItemDecisionRequest> decisions) {
        if (decisions == null || decisions.isEmpty()) {
            throw new IllegalArgumentException("Every service line must be decided");
        }
        Map<UUID, PreauthorizationItemDecisionRequest> byItem = new HashMap<>();
        for (PreauthorizationItemDecisionRequest decision : decisions) {
            if (byItem.put(decision.itemId(), decision) != null) {
                throw new IllegalArgumentException("Service line decided more than once: " + decision.itemId());
            }
        }
        Set<UUID> itemIds = new HashSet<>();
        items.forEach(item -> itemIds.add(item.getId()));
        if (!itemIds.equals(byItem.keySet())) {
            throw new IllegalArgumentException("Decisions must cover exactly the service lines of the pending round");
        }
        BigDecimal total = BigDecimal.ZERO;
        for (PreauthorizationItem item : items) {
            PreauthorizationItemDecisionRequest decision = byItem.get(item.getId());
            if (decision.decision() == PreauthorizationItemDecision.DECLINED) {
                decline(item, decision.comment());
                continue;
            }
            BigDecimal approved = decision.approvedAmount() != null ? decision.approvedAmount() : item.getAmount();
            if (approved.compareTo(item.getAmount()) > 0) {
                throw new IllegalArgumentException(
                        "Approved amount cannot exceed the line amount: " + item.getDescription());
            }
            item.setDecision(PreauthorizationItemDecision.APPROVED);
            item.setApprovedAmount(approved);
            item.setDecisionComment(decision.comment());
            total = total.add(approved);
        }
        return total;
    }

    private static void decline(PreauthorizationItem item, String comment) {
        item.setDecision(PreauthorizationItemDecision.DECLINED);
        item.setApprovedAmount(BigDecimal.ZERO);
        item.setDecisionComment(comment);
    }

    private static BigDecimal sumItemAmounts(List<PreauthorizationItemRequest> items) {
        return Optional.ofNullable(items).orElse(List.of()).stream()
                .map(PreauthorizationItemRequest::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** approvedAmount * exchangeRate, or null when either is missing. */
    private BigDecimal toDollars(Preauthorization preauthorization) {
        if (preauthorization.getApprovedAmount() == null || preauthorization.getExchangeRate() == null) {
            return null;
        }
        return preauthorization.getApprovedAmount()
                .multiply(preauthorization.getExchangeRate())
                .setScale(2, RoundingMode.HALF_UP);
    }

    private Policy validatePolicyActive(UUID policyId) {
        Policy policy = policyService.getEntityById(policyId);
        if (policy.getStatus() != PolicyStatus.ACTIVE) {
            throw new IllegalStateException("Policy is not active: " + policyId);
        }
        return policy;
    }

    private void validateBenefitExists(UUID benefitId) {
        benefitService.getEntityById(benefitId);
    }

    /** Insurer and provider users are pinned to their own entity; an unresolvable entity means no data. */
    private DashboardScope resolveDashboardScope() {
        AuthenticatedUser user = SecurityUtils.currentUser().orElse(null);
        if (user != null && "PROVIDER_USER".equals(user.role())) {
            return serviceProviderService.findIdByOrganizationId(user.organizationId())
                    .map(id -> new DashboardScope(null, id, false))
                    .orElse(DashboardScope.NONE);
        }
        if (user != null && "INSURER_USER".equals(user.role())) {
            return insurerService.findIdByOrganizationId(user.organizationId())
                    .map(id -> new DashboardScope(id, null, false))
                    .orElse(DashboardScope.NONE);
        }
        return DashboardScope.ALL;
    }

    private static Instant startOf(LocalDate date) {
        return date != null ? date.atStartOfDay().toInstant(ZoneOffset.UTC) : null;
    }

    private static Instant endOf(LocalDate date) {
        return date != null ? date.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC) : null;
    }

    private record DashboardScope(UUID insurerId, UUID serviceProviderId, boolean empty) {
        static final DashboardScope ALL = new DashboardScope(null, null, false);
        static final DashboardScope NONE = new DashboardScope(null, null, true);
    }

    private void validateVisitorExists(UUID visitorId) {
        visitorService.getEntityById(visitorId);
    }

    /**
     * The caller's filters on top of their scope. Insurer users only ever see their own insurer's pre-auths,
     * whatever insurer filter they pass; provider users only their own service provider's.
     */
    private Specification<Preauthorization> buildSpecification(PreauthorizationSearchCriteria criteria,
                                                               DashboardScope scope) {
        List<Specification<Preauthorization>> specs = new ArrayList<>();
        if (scope.insurerId() != null) {
            specs.add(PreauthorizationSpecifications.attributeEquals("insurerId", scope.insurerId()));
        } else {
            Set<UUID> insurerIds = new HashSet<>();
            if (criteria.insurerId() != null) {
                insurerIds.add(criteria.insurerId());
            }
            if (criteria.insurerIds() != null) {
                insurerIds.addAll(criteria.insurerIds());
            }
            if (!insurerIds.isEmpty()) {
                specs.add(PreauthorizationSpecifications.attributeIn("insurerId", insurerIds));
            }
        }
        if (scope.serviceProviderId() != null) {
            specs.add(PreauthorizationSpecifications.attributeEquals("serviceProviderId", scope.serviceProviderId()));
        }
        if (criteria.serviceProviderIds() != null && !criteria.serviceProviderIds().isEmpty()) {
            specs.add(PreauthorizationSpecifications.attributeIn("serviceProviderId", criteria.serviceProviderIds()));
        }
        if (criteria.passportNumber() != null && !criteria.passportNumber().isBlank()) {
            specs.add(visitorService.findIdByPassportNumber(criteria.passportNumber().trim())
                    .map(visitorId -> PreauthorizationSpecifications.attributeEquals("visitorId", visitorId))
                    .orElseGet(PreauthorizationSpecifications::matchNothing));
        }
        if (criteria.submissionChannel() != null) {
            specs.add(criteria.submissionChannel().on("minetPreauthType"));
        }
        if (criteria.source() != null) {
            specs.add(PreauthorizationSpecifications.attributeEquals("source", criteria.source()));
        }
        if (criteria.status() != null) {
            specs.add(PreauthorizationSpecifications.attributeEquals("status", criteria.status()));
        }
        if (criteria.dateFrom() != null || criteria.dateTo() != null) {
            specs.add(PreauthorizationSpecifications.createdBetween(
                    startOf(criteria.dateFrom()), endOf(criteria.dateTo())));
        }
        if (criteria.hasSearch()) {
            specs.add(searchSpecification(criteria.q().trim()));
        }
        return Specification.allOf(specs);
    }

    /** Resolves free text into ids through the owning features' services; see {@link PreauthorizationSearchCriteria}. */
    private Specification<Preauthorization> searchSpecification(String q) {
        List<UUID> ids = new ArrayList<>();
        try {
            ids.add(UUID.fromString(q));
        } catch (IllegalArgumentException notAnId) {
            // not an id; fall through to the other searches
        }
        List<UUID> visitorIds = visitorService.findIdByPassportNumber(q).map(List::of).orElse(List.of());
        List<UUID> diagnosisIds = icd11CodeService.search(q, PageRequest.of(0, 200)).getContent().stream()
                .map(Icd11CodeResponse::id)
                .toList();
        return PreauthorizationSpecifications.search(ids, visitorIds, diagnosisIds);
    }

    /**
     * Org-scoped users may only read their own organization's pre-auths: an insurer user those raised
     * against their insurer, a provider user those raised by their service provider.
     */
    private void assertVisibleToCurrentUser(Preauthorization preauthorization) {
        AuthenticatedUser user = SecurityUtils.currentUser().orElse(null);
        if (user == null) {
            return;
        }
        if ("INSURER_USER".equals(user.role())) {
            UUID insurerId = insurerService.findIdByOrganizationId(user.organizationId()).orElse(null);
            if (insurerId == null || !insurerId.equals(preauthorization.getInsurerId())) {
                throw new AccessDeniedException("Pre-authorization belongs to another insurer");
            }
        } else if ("PROVIDER_USER".equals(user.role())) {
            UUID serviceProviderId = serviceProviderService.findIdByOrganizationId(user.organizationId())
                    .orElse(null);
            if (serviceProviderId == null || !serviceProviderId.equals(preauthorization.getServiceProviderId())) {
                throw new AccessDeniedException("Pre-authorization belongs to another service provider");
            }
        }
    }

    private void publishDecided(Preauthorization preauthorization) {
        eventPublisher.publish(RabbitConfig.PREAUTHORIZATION_DECIDED_KEY, Map.of(
                "preauthorizationId", preauthorization.getId().toString(),
                "policyId", preauthorization.getPolicyId().toString(),
                "status", preauthorization.getStatus().name()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean exists(UUID id) {
        return id != null && preauthorizationRepository.existsById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isFromMinet(UUID id) {
        return id != null && preauthorizationRepository.findById(id)
                .map(preauthorization -> preauthorization.getSource() == RecordSource.MINET)
                .orElse(false);
    }
}

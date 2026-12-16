package com.travel.insurance.visitor;

import com.travel.insurance.common.crypto.BlindIndexService;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.insurer.Insurer;
import com.travel.insurance.insurer.InsurerRepository;
import com.travel.insurance.policy.Policy;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.visitor.dto.AgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.InsurerAgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.InsurerVisitorCount;
import com.travel.insurance.visitor.dto.PublicPurchaseDetails;
import com.travel.insurance.visitor.dto.VisitorEntryExitUpdate;
import com.travel.insurance.visitor.dto.VisitorIdentity;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitor.dto.VisitorStatusUpdate;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class VisitorServiceImpl implements VisitorService {

    private static final int MIN_COVER_DAYS = 1;
    private static final int MAX_COVER_DAYS = 365;

    private final VisitorRepository visitorRepository;
    private final VisitorMapper visitorMapper;
    private final PolicyService policyService;
    private final InsurerRepository insurerRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final BlindIndexService blindIndexService;
    private final CertificateSerialNumberGenerator certificateSerialNumberGenerator;

    @Override
    public VisitorResponse create(VisitorRequest request) {
        return createVisitor(request, VisitorStatus.ACTIVE, VisitorSource.ADMIN, null, false);
    }

    @Override
    public VisitorResponse createForBulk(VisitorRequest request) {
        return createVisitor(request, VisitorStatus.ACTIVE, VisitorSource.ADMIN, null, true);
    }

    @Override
    public VisitorResponse createPendingForPublicPurchase(VisitorRequest request, PublicPurchaseDetails details) {
        return createVisitor(request, VisitorStatus.PENDING, VisitorSource.PUBLIC_PURCHASE, details, false);
    }

    @Override
    public void attachPublicPurchaseFiles(UUID id, String facePhotoUrl, String passportBioPageUrl) {
        Visitor visitor = getEntityById(id);
        visitor.setFacePhotoUrl(facePhotoUrl);
        visitor.setPassportBioPageUrl(passportBioPageUrl);
        visitorRepository.save(visitor);
    }

    @Override
    public void recordPayment(UUID id, String paymentReference, BigDecimal premiumAmountPaid) {
        Visitor visitor = getEntityById(id);
        visitor.setPaymentReference(paymentReference);
        visitor.setPremiumAmountPaid(premiumAmountPaid);
        visitorRepository.save(visitor);
    }

    private VisitorResponse createVisitor(VisitorRequest request, VisitorStatus status, VisitorSource source,
                                          PublicPurchaseDetails details, boolean bulk) {
        Policy policy = policyService.getEntityById(request.policyId());
        validateCoverPeriod(request);
        Insurer insurer = requireInsurerWithQuota(policy);
        String passportNumberHash = blindIndexService.hmac(request.passportNumber());
        if (visitorRepository.existsByPassportNumberHash(passportNumberHash)) {
            throw new IllegalStateException(
                    "Visitor already exists with passport number: " + request.passportNumber());
        }
        Visitor visitor = visitorMapper.toEntity(request);
        visitor.setInsurerId(policy.getInsurerId());
        visitor.setPassportNumberHash(passportNumberHash);
        visitor.setEmailHash(blindIndexService.hmac(request.email()));
        visitor.setVisitorStatus(status);
        visitor.setSource(source);
        if (details != null) {
            visitor.setPassportExpiryDate(details.passportExpiryDate());
            visitor.setPassportVerified(details.passportVerified());
            visitor.setPassportMrz(details.passportMrz());
            visitor.setLocale(details.locale());
            visitor.setTravellerCategory(details.travellerCategory());
        }
        if (status == VisitorStatus.ACTIVE) {
            visitor.setCertificateSerialNumber(certificateSerialNumberGenerator.next(insurer.getName()));
        }
        visitor = visitorRepository.save(visitor);
        eventPublisher.publishEvent(new VisitorCreatedEvent(visitor.getId(), visitor.getPolicyId(), bulk));
        return visitorMapper.toResponse(visitor);
    }

    @Override
    @Transactional(readOnly = true)
    public VisitorResponse getById(UUID id) {
        return visitorMapper.toResponse(getEntityById(id));
    }

    @Override
    @Transactional(readOnly = true)
    public List<VisitorResponse> listByPolicyId(UUID policyId) {
        return visitorRepository.findAllByPolicyId(policyId).stream()
                .map(visitorMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findIdByPassportNumber(String passportNumber) {
        if (passportNumber == null || passportNumber.isBlank()) {
            return Optional.empty();
        }
        return visitorRepository.findByPassportNumberHash(blindIndexService.hmac(passportNumber.trim()))
                .map(Visitor::getId);
    }

    @Override
    @Transactional
    public List<VisitorResponse> takeNotSentToMinet(int limit) {
        List<Visitor> visitors = visitorRepository.findBySentToMinetFalseOrderByCreatedDateAsc(PageRequest.of(0, limit));
        visitors.forEach(visitor -> visitor.setSentToMinet(true));
        return visitors.stream().map(visitorMapper::toResponse).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public VisitorResponse getByCertificateSerialNumber(String certificateSerialNumber) {
        String certificate = certificateSerialNumber == null ? "" : certificateSerialNumber.trim();
        return visitorRepository.findByCertificateSerialNumber(certificate)
                .map(visitorMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Visitor not found for certificate: " + certificate));
    }

    @Override
    @Transactional(readOnly = true)
    public VisitorResponse getByPassportNumber(String passportNumber) {
        return visitorRepository.findByPassportNumberHash(blindIndexService.hmac(passportNumber))
                .map(visitorMapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Visitor not found: " + passportNumber));
    }

    @Override
    @Transactional(readOnly = true)
    public List<InsurerVisitorCount> countByInsurer() {
        Map<UUID, Long> totals = new HashMap<>();
        visitorRepository.countVisitorsGroupedByInsurer()
                .forEach(row -> totals.put(row.getInsurerId(), row.getTotal()));
        return insurerRepository.findAll().stream()
                .map(insurer -> new InsurerVisitorCount(
                        insurer.getId(), insurer.getName(), totals.getOrDefault(insurer.getId(), 0L)))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, VisitorIdentity> identitiesByIds(Collection<UUID> visitorIds) {
        if (visitorIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, VisitorIdentity> identities = new HashMap<>();
        for (Visitor visitor : visitorRepository.findAllById(visitorIds)) {
            identities.put(visitor.getId(),
                    new VisitorIdentity(visitor.getFullName(), visitor.getPassportNumber()));
        }
        return identities;
    }

    @Override
    @Transactional(readOnly = true)
    public List<AgeGroupVisitorCount> countByAgeGroup() {
        long[] counts = new long[4];
        visitorRepository.countVisitorsGroupedByAge()
                .forEach(row -> counts[ageBucket(row.getAge())] += row.getTotal());
        return toAgeGroups(counts);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InsurerAgeGroupVisitorCount> countByInsurerAndAgeGroup() {
        Map<UUID, long[]> buckets = new HashMap<>();
        visitorRepository.countVisitorsGroupedByInsurerAndAge()
                .forEach(row -> buckets.computeIfAbsent(row.getInsurerId(), id -> new long[4])
                        [ageBucket(row.getAge())] += row.getTotal());
        return insurerRepository.findAll().stream()
                .map(insurer -> {
                    long[] counts = buckets.getOrDefault(insurer.getId(), new long[4]);
                    return new InsurerAgeGroupVisitorCount(
                            insurer.getId(), insurer.getName(),
                            toAgeGroups(counts),
                            counts[0] + counts[1] + counts[2] + counts[3]);
                })
                .toList();
    }

    /** Bucket index: 0 = "0-2", 1 = "3-17", 2 = "18+", 3 = "Unknown" (age not yet populated). */
    private static int ageBucket(Integer age) {
        return age == null ? 3 : age < 3 ? 0 : age < 18 ? 1 : 2;
    }

    private static List<AgeGroupVisitorCount> toAgeGroups(long[] counts) {
        return List.of(
                new AgeGroupVisitorCount("0-2", counts[0]),
                new AgeGroupVisitorCount("3-17", counts[1]),
                new AgeGroupVisitorCount("18+", counts[2]),
                new AgeGroupVisitorCount("Unknown", counts[3]));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<VisitorResponse> list(UUID insurerId, Pageable pageable) {
        Page<Visitor> visitors = insurerId == null
                ? visitorRepository.findAll(pageable)
                : visitorRepository.findByInsurerId(insurerId, pageable);
        return visitors.map(visitorMapper::toResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public List<VisitorResponse> listForExport(UUID insurerId, VisitorStatus status,
                                               LocalDate dateFrom, LocalDate dateTo) {
        Specification<Visitor> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (insurerId != null) {
                predicates.add(cb.equal(root.get("insurerId"), insurerId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("visitorStatus"), status));
            }
            if (dateFrom != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("dateIn"), dateFrom));
            }
            if (dateTo != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("dateIn"), dateTo));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        return visitorRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "dateIn")).stream()
                .map(visitorMapper::toResponse)
                .toList();
    }

    @Override
    public VisitorResponse update(UUID id, VisitorRequest request) {
        Visitor visitor = getEntityById(id);
        Policy policy = policyService.getEntityById(request.policyId());
        validateCoverPeriod(request);
        String passportNumberHash = blindIndexService.hmac(request.passportNumber());
        if (visitorRepository.existsByPassportNumberHashAndIdNot(passportNumberHash, id)) {
            throw new IllegalStateException(
                    "Visitor already exists with passport number: " + request.passportNumber());
        }
        visitorMapper.updateEntity(visitor, request);
        visitor.setInsurerId(policy.getInsurerId());
        visitor.setPassportNumberHash(passportNumberHash);
        visitor.setEmailHash(blindIndexService.hmac(request.email()));
        return visitorMapper.toResponse(visitor);
    }

    @Override
    public void markActivationEmailSent(UUID id) {
        Visitor visitor = getEntityById(id);
        visitor.setActivationEmailSentAt(Instant.now());
        visitorRepository.save(visitor);
    }

    /** REQUIRES_NEW: called from AFTER_COMMIT listeners, where joining the finished transaction would lose the write. */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markSentToMinet(UUID id) {
        Visitor visitor = getEntityById(id);
        visitor.setSentToMinet(true);
        visitorRepository.save(visitor);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findIdsAwaitingActivationEmail(Instant createdAfter, Instant createdBefore, int limit) {
        return visitorRepository
                .findByVisitorStatusAndActivationEmailSentAtIsNullAndCreatedDateBetween(
                        VisitorStatus.ACTIVE, createdAfter, createdBefore,
                        PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "createdDate")))
                .stream().map(Visitor::getId).toList();
    }

    @Override
    public void delete(UUID id) {
        Visitor visitor = getEntityById(id);
        visitorRepository.delete(visitor);
        eventPublisher.publishEvent(new VisitorDeletedEvent(visitor.getId(), visitor.getPolicyId()));
    }

    @Override
    @Transactional(readOnly = true)
    public Visitor getEntityById(UUID id) {
        return visitorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Visitor", id));
    }

    @Override
    @Transactional(readOnly = true)
    public Visitor getEntityByPassportNumber(String passportNumber) {
        return visitorRepository.findByPassportNumberHash(blindIndexService.hmac(passportNumber))
                .orElseThrow(() -> new ResourceNotFoundException("Visitor", passportNumber));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Visitor> findByEmail(String email) {
        return visitorRepository.findFirstByEmailHashOrderByCreatedDateDesc(blindIndexService.hmac(email));
    }

    @Override
    public VisitorResponse updateVisitorStatus(UUID id, VisitorStatusUpdate visitorStatusUpdate) {
        return applyStatusUpdate(getEntityById(id), visitorStatusUpdate);
    }

    @Override
    public VisitorResponse updateVisitorStatusByPassportNumber(String passportNumber,
                                                               VisitorStatusUpdate visitorStatusUpdate) {
        return applyStatusUpdate(getEntityByPassportNumber(passportNumber), visitorStatusUpdate);
    }

    @Override
    public VisitorResponse updateEntryExitByPassportNumber(String passportNumber,
                                                            VisitorEntryExitUpdate entryExitUpdate) {
        boolean hasEntry = entryExitUpdate.entryTimestamp() != null;
        boolean hasExit = entryExitUpdate.exitTimestamp() != null;
        if (hasEntry == hasExit) {
            throw new IllegalArgumentException(
                    "Exactly one of entryTimestamp or exitTimestamp must be provided");
        }
        Visitor visitor = getEntityByPassportNumber(passportNumber);
        if (hasEntry) {
            visitor.setEntryTimestamp(entryExitUpdate.entryTimestamp());
        } else {
            visitor.setExitTimestamp(entryExitUpdate.exitTimestamp());
        }
        return visitorMapper.toResponse(visitor);
    }

    private void validateCoverPeriod(VisitorRequest request) {
        if (request.dateOut().isBefore(request.dateIn())) {
            throw new IllegalArgumentException("Date out must not be before date in");
        }
        long days = ChronoUnit.DAYS.between(request.dateIn(), request.dateOut()) + 1;
        if (days < MIN_COVER_DAYS || days > MAX_COVER_DAYS) {
            throw new IllegalArgumentException(
                    "Travel period of %d day(s) is not valid (must be between %d and %d days)"
                            .formatted(days, MIN_COVER_DAYS, MAX_COVER_DAYS));
        }
    }

    /**
     * Validates that the policy's backing insurer has available policy tokens
     * and returns it, so callers don't have to re-fetch it.
     *
     * @param policy the policy to validate
     * @throws IllegalStateException if the backing insurer has no available policies
     */
    private Insurer requireInsurerWithQuota(Policy policy) {
        Insurer insurer = insurerRepository.findById(policy.getInsurerId())
                .orElseThrow(() -> new IllegalStateException(
                        "Insurer not found: " + policy.getInsurerId()));

        if (insurer.getPolicyToken() == null || insurer.getPolicyToken() <= 0) {
            throw new IllegalStateException(
                    "Insurer '" + insurer.getName() + "' has no available policies left");
        }
        return insurer;
    }

    private VisitorResponse applyStatusUpdate(Visitor visitor, VisitorStatusUpdate visitorStatusUpdate) {
        VisitorStatus current = visitor.getVisitorStatus();
        VisitorStatus target = visitorStatusUpdate.visitorStatus();
        if (!current.canTransitionTo(target)) {
            throw new IllegalStateException(
                    "Cannot change visitor status from " + current + " to " + target);
        }
        visitor.setVisitorStatus(target);
        if (target == VisitorStatus.ACTIVE && visitor.getCertificateSerialNumber() == null) {
            Insurer insurer = insurerRepository.findById(visitor.getInsurerId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Insurer not found: " + visitor.getInsurerId()));
            visitor.setCertificateSerialNumber(certificateSerialNumberGenerator.next(insurer.getName()));
        }
        eventPublisher.publishEvent(new VisitorStatusChangedEvent(visitor.getId(), target));
        return visitorMapper.toResponse(visitor);
    }
}

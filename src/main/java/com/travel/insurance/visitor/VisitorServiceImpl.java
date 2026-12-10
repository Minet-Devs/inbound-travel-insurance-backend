package com.travel.insurance.visitor;

import com.travel.insurance.common.crypto.BlindIndexService;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.common.util.AuthenticatedUser;
import com.travel.insurance.common.util.SecurityUtils;
import com.travel.insurance.insurer.Insurer;
import com.travel.insurance.insurer.InsurerRepository;
import com.travel.insurance.policy.Policy;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.visitor.dto.FetchedByInsurerUpdateResponse;
import com.travel.insurance.visitor.dto.InsurerVisitorResponse;
import com.travel.insurance.visitor.dto.AgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.InsurerAgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.CountryVisitorCount;
import com.travel.insurance.visitor.dto.InsurerVisitorCount;
import com.travel.insurance.visitor.dto.InsurerVisitorTrendBucket;
import com.travel.insurance.visitor.dto.TrendPeriod;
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

import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class VisitorServiceImpl implements VisitorService {

    private static final int MIN_COVER_DAYS = 1;
    private static final int MAX_COVER_DAYS = 365;

    /**
     * Kenyan and EAC partner-state nationals are exempt from the inbound policy. Nationality arrives as
     * an ISO 3166-1 alpha-3 code: KEN, UGA, TZA, RWA, BDI, SSD and COD (DR Congo; COG is the
     * Republic of the Congo and is not exempt).
     */
    private static final Set<String> EXEMPT_NATIONALITIES = Set.of(
            "KEN", "UGA", "TZA", "RWA", "BDI", "SSD", "COD");

    private final VisitorRepository visitorRepository;
    private final VisitorMapper visitorMapper;
    private final PolicyService policyService;
    private final InsurerRepository insurerRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final BlindIndexService blindIndexService;
    private final CertificateSerialNumberGenerator certificateSerialNumberGenerator;
    private final VisitorTrendProperties visitorTrendProperties;

    @Override
    public VisitorResponse create(VisitorRequest request) {
        return doCreate(request, false);
    }

    @Override
    public VisitorResponse createForBulk(VisitorRequest request) {
        return doCreate(request, true);
    }

    @Override
    public List<BulkCreateResult> createBatchForBulk(List<VisitorRequest> requests) {
        int size = requests.size();
        BulkCreateResult[] results = new BulkCreateResult[size];
        Map<UUID, Policy> policies = new HashMap<>();
        Map<UUID, Insurer> insurers = new HashMap<>();

        String[] hashes = new String[size];
        for (int i = 0; i < size; i++) {
            try {
                hashes[i] = blindIndexService.hmac(requests.get(i).passportNumber());
            } catch (RuntimeException ex) {
                results[i] = BulkCreateResult.failed(ex);
            }
        }
        Set<String> taken = new java.util.HashSet<>(visitorRepository.findExistingPassportNumberHashes(
                java.util.Arrays.stream(hashes).filter(java.util.Objects::nonNull).distinct().toList()));

        List<Visitor> toSave = new ArrayList<>();
        List<Integer> saveIndexes = new ArrayList<>();
        List<String> insurerNames = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            if (results[i] != null) {
                continue;
            }
            VisitorRequest request = requests.get(i);
            try {
                Policy policy = policies.get(request.policyId());
                if (policy == null) {
                    policy = policyService.getEntityById(request.policyId());
                    policies.put(request.policyId(), policy);
                }
                validateCoverPeriod(request);
                validateNationalityNotExempt(request);
                Insurer insurer = insurers.get(policy.getInsurerId());
                if (insurer == null) {
                    insurer = requireInsurerWithQuota(policy);
                    insurers.put(policy.getInsurerId(), insurer);
                } else if (insurer.getPolicyToken() == null || insurer.getPolicyToken() <= 0) {
                    throw new IllegalStateException(
                            "Insurer '" + insurer.getName() + "' has no available policies left");
                }
                if (!taken.add(hashes[i])) {
                    throw new IllegalStateException(
                            "Visitor already exists with passport number: " + request.passportNumber());
                }
                Visitor visitor = visitorMapper.toEntity(request);
                visitor.setInsurerId(policy.getInsurerId());
                visitor.setPassportNumberHash(hashes[i]);
                visitor.setEmailHash(blindIndexService.hmac(request.email()));
                visitor.setActivationEmailSentAt(Instant.now()); // bulk rows never get an activation email
                toSave.add(visitor);
                saveIndexes.add(i);
                insurerNames.add(visitor.getVisitorStatus() == VisitorStatus.ACTIVE ? insurer.getName() : null);
            } catch (RuntimeException ex) {
                results[i] = BulkCreateResult.failed(ex);
            }
        }

        List<String> serialOwners = insurerNames.stream().filter(java.util.Objects::nonNull).toList();
        Iterator<String> serials = certificateSerialNumberGenerator.nextBatch(serialOwners).iterator();
        for (int k = 0; k < toSave.size(); k++) {
            if (insurerNames.get(k) != null) {
                toSave.get(k).setCertificateSerialNumber(serials.next());
            }
        }
        List<Visitor> saved = visitorRepository.saveAll(toSave);
        visitorRepository.flush();
        for (int k = 0; k < saved.size(); k++) {
            Visitor visitor = saved.get(k);
            results[saveIndexes.get(k)] = BulkCreateResult.created(visitorMapper.toResponse(visitor));
        }
        return java.util.Arrays.asList(results);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Visitor> getEntitiesByIds(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : visitorRepository.findAllById(ids);
    }

    /** REQUIRES_NEW for the same reason as {@link #markSentToMinet}. */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markAllSentToMinet(Collection<UUID> ids) {
        if (!ids.isEmpty()) {
            visitorRepository.markSentToMinet(ids);
        }
    }

    private VisitorResponse doCreate(VisitorRequest request, boolean bulk) {
        Policy policy = policyService.getEntityById(request.policyId());
        validateCoverPeriod(request);
        validateNationalityNotExempt(request);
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
        if (bulk) {
            // Bulk rows never get an activation email: stamping this suppresses the benefit-assigned
            // listener and the resend job, both of which only act on visitors with a null timestamp.
            visitor.setActivationEmailSentAt(Instant.now());
        }
        if (visitor.getVisitorStatus() == VisitorStatus.ACTIVE) {
            visitor.setCertificateSerialNumber(certificateSerialNumberGenerator.next(insurer.getName()));
        }
        visitor = visitorRepository.save(visitor);
        if (!bulk) {
            eventPublisher.publishEvent(new VisitorCreatedEvent(visitor.getId(), visitor.getPolicyId()));
        }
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
    public List<InsurerVisitorCount> countByInsurer(Integer month, Integer year) {
        if (month == null && year != null) {
            throw new IllegalArgumentException("year requires month");
        }
        List<VisitorRepository.InsurerVisitorTotal> rows;
        if (month == null) {
            rows = visitorRepository.countVisitorsGroupedByInsurer();
        } else {
            if (month < 1 || month > 12) {
                throw new IllegalArgumentException("month must be between 1 and 12");
            }
            YearMonth target = YearMonth.of(year != null ? year : Year.now(ZoneOffset.UTC).getValue(), month);
            rows = visitorRepository.countVisitorsGroupedByInsurerCreatedBetween(
                    target.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                    target.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        }
        return toInsurerCounts(rows);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InsurerVisitorCount> countByInsurerBetween(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new IllegalArgumentException("from and to are both required");
        }
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("to must not be before from");
        }
        return toInsurerCounts(visitorRepository.countVisitorsGroupedByInsurerCreatedBetween(
                from.atStartOfDay().toInstant(ZoneOffset.UTC),
                to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<InsurerVisitorTrendBucket> trendByInsurer(TrendPeriod period, UUID insurerId) {
        TrendPeriod effective = period == null ? TrendPeriod.MONTHLY : period;
        UUID scopedInsurerId = insurerId;
        AuthenticatedUser user = SecurityUtils.currentUser().orElse(null);
        if (user != null && "INSURER_USER".equals(user.role())) {
            // Insurer users only ever see their own insurer's trend, whatever insurerId they pass.
            scopedInsurerId = insurerRepository.findFirstByOrganizationId(user.organizationId())
                    .map(Insurer::getId).orElse(null);
            if (scopedInsurerId == null) {
                return List.of();
            }
        }
        final UUID filterInsurerId = scopedInsurerId;
        List<Insurer> insurers = insurerRepository.findAll().stream()
                .filter(insurer -> filterInsurerId == null || insurer.getId().equals(filterInsurerId))
                .toList();
        if (filterInsurerId != null && insurers.isEmpty()) {
            throw new ResourceNotFoundException("Insurer not found: " + filterInsurerId);
        }

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        List<LocalDate> starts = clampToDataStart(trendBucketStarts(effective, today), effective);
        LocalDate windowEnd = bucketEnd(effective, starts.get(starts.size() - 1));
        Map<LocalDate, Map<UUID, Long>> counts = new HashMap<>();
        visitorRepository.findInsurerRegistrationsCreatedBetween(
                        starts.get(0).atStartOfDay().toInstant(ZoneOffset.UTC),
                        windowEnd.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                        filterInsurerId)
                .forEach(row -> counts
                        .computeIfAbsent(bucketStart(effective, row.getCreatedDate().atZone(ZoneOffset.UTC).toLocalDate()),
                                k -> new HashMap<>())
                        .merge(row.getInsurerId(), 1L, Long::sum));

        return starts.stream()
                .map(start -> {
                    Map<UUID, Long> perInsurer = counts.getOrDefault(start, Map.of());
                    return new InsurerVisitorTrendBucket(start, bucketEnd(effective, start), insurers.stream()
                            .map(insurer -> new InsurerVisitorCount(
                                    insurer.getId(), insurer.getName(), perInsurer.getOrDefault(insurer.getId(), 0L)))
                            .toList());
                })
                .toList();
    }

    /** Drops buckets that end before visitor data started streaming in; always keeps the current bucket. */
    private List<LocalDate> clampToDataStart(List<LocalDate> starts, TrendPeriod period) {
        LocalDate floor = bucketStart(period, visitorTrendProperties.getDataStartDate());
        List<LocalDate> clamped = starts.stream().filter(start -> !start.isBefore(floor)).toList();
        return clamped.isEmpty() ? List.of(starts.get(starts.size() - 1)) : clamped;
    }

    private static List<LocalDate> trendBucketStarts(TrendPeriod period, LocalDate today) {
        LocalDate current = bucketStart(period, today);
        int size = switch (period) {
            case WEEKLY, MONTHLY -> 12;
            case YEARLY -> 5;
        };
        List<LocalDate> starts = new ArrayList<>(size);
        for (int i = size - 1; i >= 0; i--) {
            starts.add(switch (period) {
                case WEEKLY -> current.minusWeeks(i);
                case MONTHLY -> current.minusMonths(i);
                case YEARLY -> current.minusYears(i);
            });
        }
        return starts;
    }

    /** First day (Monday, 1st of month or 1 January, UTC) of the bucket containing {@code date}. */
    private static LocalDate bucketStart(TrendPeriod period, LocalDate date) {
        return switch (period) {
            case WEEKLY -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTHLY -> date.withDayOfMonth(1);
            case YEARLY -> date.withDayOfYear(1);
        };
    }

    private static LocalDate bucketEnd(TrendPeriod period, LocalDate start) {
        return switch (period) {
            case WEEKLY -> start.plusDays(6);
            case MONTHLY -> start.with(TemporalAdjusters.lastDayOfMonth());
            case YEARLY -> start.with(TemporalAdjusters.lastDayOfYear());
        };
    }

    private List<InsurerVisitorCount> toInsurerCounts(List<VisitorRepository.InsurerVisitorTotal> rows) {
        Map<UUID, Long> totals = new HashMap<>();
        rows.forEach(row -> totals.put(row.getInsurerId(), row.getTotal()));
        return insurerRepository.findAll().stream()
                .map(insurer -> new InsurerVisitorCount(
                        insurer.getId(), insurer.getName(), totals.getOrDefault(insurer.getId(), 0L)))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<CountryVisitorCount> countByCountry(String country, Integer month, Integer year) {
        if (month == null && year != null) {
            throw new IllegalArgumentException("year requires month");
        }
        List<String> nationalities;
        if (month == null) {
            nationalities = visitorRepository.findAllNationalities();
        } else {
            if (month < 1 || month > 12) {
                throw new IllegalArgumentException("month must be between 1 and 12");
            }
            YearMonth target = YearMonth.of(year != null ? year : Year.now(ZoneOffset.UTC).getValue(), month);
            nationalities = visitorRepository.findNationalitiesCreatedBetween(
                    target.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                    target.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        }
        String filter = country == null || country.isBlank() ? null : country.trim().toUpperCase(Locale.ROOT);
        Map<String, Long> totals = new TreeMap<>();
        for (String nationality : nationalities) {
            String code = nationality.trim().toUpperCase(Locale.ROOT);
            if (filter == null || filter.equals(code)) {
                totals.merge(code, 1L, Long::sum);
            }
        }
        if (filter != null) {
            totals.putIfAbsent(filter, 0L);
        }
        return totals.entrySet().stream()
                .map(entry -> new CountryVisitorCount(entry.getKey(), entry.getValue()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> nationalitiesByIds(Collection<UUID> visitorIds) {
        if (visitorIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> nationalities = new HashMap<>();
        for (Visitor visitor : visitorRepository.findAllById(visitorIds)) {
            nationalities.put(visitor.getId(), visitor.getNationality());
        }
        return nationalities;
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
    public List<InsurerAgeGroupVisitorCount> countByInsurerAndAgeGroup(
            Integer month, Integer year, LocalDate from, LocalDate to) {
        List<VisitorRepository.InsurerAgeVisitorTotal> rows;
        if (from != null || to != null) {
            if (from == null || to == null) {
                throw new IllegalArgumentException("from and to are both required");
            }
            if (to.isBefore(from)) {
                throw new IllegalArgumentException("to must not be before from");
            }
            rows = visitorRepository.countVisitorsGroupedByInsurerAndAgeCreatedBetween(
                    from.atStartOfDay().toInstant(ZoneOffset.UTC),
                    to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        } else if (month != null) {
            if (month < 1 || month > 12) {
                throw new IllegalArgumentException("month must be between 1 and 12");
            }
            YearMonth target = YearMonth.of(year != null ? year : Year.now(ZoneOffset.UTC).getValue(), month);
            rows = visitorRepository.countVisitorsGroupedByInsurerAndAgeCreatedBetween(
                    target.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                    target.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        } else if (year != null) {
            throw new IllegalArgumentException("year requires month");
        } else {
            rows = visitorRepository.countVisitorsGroupedByInsurerAndAge();
        }
        Map<UUID, long[]> buckets = new HashMap<>();
        rows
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
    public Page<InsurerVisitorResponse> listByInsurer(UUID insurerId, Pageable pageable) {
        return visitorRepository.findByInsurerIdAndFetchedByInsurerFalse(insurerId, pageable)
                .map(this::toInsurerResponse);
    }

    @Override
    public FetchedByInsurerUpdateResponse updateFetchedByInsurerByPassportNumbers(
            List<String> passportNumbers, boolean fetchedByInsurer) {
        List<InsurerVisitorResponse> updated = new ArrayList<>();
        List<String> notFound = new ArrayList<>();
        for (String passportNumber : new LinkedHashSet<>(passportNumbers)) {
            Optional<Visitor> visitor =
                    visitorRepository.findByPassportNumberHash(blindIndexService.hmac(passportNumber));
            if (visitor.isPresent()) {
                visitor.get().setFetchedByInsurer(fetchedByInsurer);
                updated.add(toInsurerResponse(visitor.get()));
            } else {
                notFound.add(passportNumber);
            }
        }
        return new FetchedByInsurerUpdateResponse(updated, notFound);
    }

    private InsurerVisitorResponse toInsurerResponse(Visitor v) {
        return new InsurerVisitorResponse(
                v.getFullName(), v.getPassportNumber(), v.getDateOfBirth(), v.getGender(),
                v.getNationality(), v.getAge(), v.getDateIn(), v.getDateOut(),
                v.getCertificateSerialNumber(), v.isFetchedByInsurer());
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
        validateNationalityNotExempt(request);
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

    @Override
    public List<String> getExemptNationalities() {
        return EXEMPT_NATIONALITIES.stream().sorted().toList();
    }

    private void validateNationalityNotExempt(VisitorRequest request) {
        String normalized = request.nationality().trim().toUpperCase(Locale.ROOT);
        if (EXEMPT_NATIONALITIES.contains(normalized)) {
            throw new IllegalArgumentException(
                    "Citizens of Kenya and EAC partner states are exempt from purchasing the inbound policy");
        }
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

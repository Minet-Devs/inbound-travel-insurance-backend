package com.travel.insurance.visitorbenefit;

import com.travel.insurance.benefit.Benefit;
import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.benefit.dto.BenefitResponse;
import com.travel.insurance.claim.ClaimService;
import com.travel.insurance.claim.ClaimUtilizationTotal;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitRequest;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import com.travel.insurance.visitor.VisitorStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class VisitorBenefitServiceImpl implements VisitorBenefitService {

    /** Terminal statuses a benefit cannot be cancelled out of. */
    private static final Set<VisitorStatus> NON_CANCELLABLE_STATUSES =
            EnumSet.of(VisitorStatus.EXPIRED, VisitorStatus.DEACTIVATED, VisitorStatus.CANCELLED);

    private final VisitorBenefitRepository visitorBenefitRepository;
    private final VisitorBenefitMapper visitorBenefitMapper;
    private final VisitorService visitorService;
    private final BenefitService benefitService;
    private final ClaimService claimService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public VisitorBenefitResponse create(VisitorBenefitRequest request) {
        Visitor visitor = visitorService.getEntityById(request.visitorId());
        Benefit benefit = benefitService.getEntityById(request.benefitId());
        if (visitorBenefitRepository.existsByVisitorIdAndBenefitId(
                request.visitorId(), request.benefitId())) {
            throw new IllegalStateException(
                    "Benefit already assigned to this visitor: " + request.benefitId());
        }
        VisitorBenefit visitorBenefit = new VisitorBenefit();
        applyRequest(visitorBenefit, request, benefit, visitor);
        visitorBenefit = visitorBenefitRepository.save(visitorBenefit);
        eventPublisher.publishEvent(new VisitorBenefitAssignedEvent(visitor.getId()));
        return visitorBenefitMapper.toResponse(
                visitorBenefit, benefit.getBenefitName(), utilizedAmountFor(visitorBenefit));
    }

    @Override
    public void provisionCatalogBenefits(Collection<UUID> visitorIds) {
        if (visitorIds.isEmpty()) {
            return;
        }
        List<BenefitResponse> catalog = benefitService.listAll();
        List<VisitorBenefit> toSave = new ArrayList<>();
        Map<UUID, Visitor> visitors = visitorService.getEntitiesByIds(visitorIds).stream()
                .collect(Collectors.toMap(Visitor::getId, Function.identity()));
        for (UUID visitorId : visitorIds) {
            Visitor visitor = visitors.get(visitorId);
            if (visitor == null) {
                throw new ResourceNotFoundException("Visitor not found: " + visitorId);
            }
            for (BenefitResponse benefit : catalog) {
                VisitorBenefit visitorBenefit = new VisitorBenefit();
                visitorBenefit.setVisitorId(visitorId);
                visitorBenefit.setBenefitId(benefit.id());
                visitorBenefit.setLimitAmount(benefit.limitAmount());
                visitorBenefit.setStatus(visitor.getVisitorStatus());
                visitorBenefit.setExpiryDate(VisitorBenefit.expiryDateFor(visitor));
                toSave.add(visitorBenefit);
            }
        }
        visitorBenefitRepository.saveAll(toSave);
        visitorIds.forEach(id -> eventPublisher.publishEvent(new VisitorBenefitAssignedEvent(id)));
    }

    @Override
    public List<VisitorBenefitResponse> provisionMissingCatalogBenefitsByPassportNumber(String passportNumber) {
        return provisionMissingCatalogBenefits(visitorService.getEntityByPassportNumber(passportNumber));
    }

    @Override
    public List<VisitorBenefitResponse> provisionMissingCatalogBenefits(UUID visitorId) {
        return provisionMissingCatalogBenefits(visitorService.getEntityById(visitorId));
    }

    private List<VisitorBenefitResponse> provisionMissingCatalogBenefits(Visitor visitor) {
        UUID visitorId = visitor.getId();
        List<VisitorBenefit> existing = visitorBenefitRepository.findAllByVisitorId(visitorId);
        Set<UUID> assignedBenefitIds = existing.stream()
                .map(VisitorBenefit::getBenefitId)
                .collect(Collectors.toSet());
        List<VisitorBenefit> toSave = new ArrayList<>();
        for (BenefitResponse benefit : benefitService.listAll()) {
            if (assignedBenefitIds.contains(benefit.id())) {
                continue;
            }
            VisitorBenefit visitorBenefit = new VisitorBenefit();
            visitorBenefit.setVisitorId(visitorId);
            visitorBenefit.setBenefitId(benefit.id());
            visitorBenefit.setLimitAmount(benefit.limitAmount());
            visitorBenefit.setStatus(visitor.getVisitorStatus());
            visitorBenefit.setExpiryDate(VisitorBenefit.expiryDateFor(visitor));
            toSave.add(visitorBenefit);
        }
        List<VisitorBenefit> all = new ArrayList<>(existing);
        if (!toSave.isEmpty()) {
            all.addAll(visitorBenefitRepository.saveAll(toSave));
            eventPublisher.publishEvent(new VisitorBenefitAssignedEvent(visitorId));
        }
        return toResponses(all);
    }

    @Override
    @Transactional(readOnly = true)
    public VisitorBenefitResponse getById(UUID id) {
        return toResponses(List.of(getEntityById(id))).getFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<VisitorBenefitResponse> list(UUID visitorId, Pageable pageable) {
        Page<VisitorBenefit> page = visitorId != null
                ? visitorBenefitRepository.findAllByVisitorId(visitorId, pageable)
                : visitorBenefitRepository.findAll(pageable);
        return new PageImpl<>(toResponses(page.getContent()), pageable, page.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public List<VisitorBenefitResponse> listAllByVisitor(UUID visitorId) {
        return toResponses(visitorBenefitRepository.findAllByVisitorId(visitorId));
    }

    @Override
    public VisitorBenefitResponse update(UUID id, VisitorBenefitRequest request) {
        VisitorBenefit visitorBenefit = getEntityById(id);
        Visitor visitor = visitorService.getEntityById(request.visitorId());
        Benefit benefit = benefitService.getEntityById(request.benefitId());
        if (visitorBenefitRepository.existsByVisitorIdAndBenefitIdAndIdNot(
                request.visitorId(), request.benefitId(), id)) {
            throw new IllegalStateException(
                    "Benefit already assigned to this visitor: " + request.benefitId());
        }
        applyRequest(visitorBenefit, request, benefit, visitor);
        return visitorBenefitMapper.toResponse(visitorBenefit, benefit.getBenefitName(), utilizedAmountFor(visitorBenefit));
    }

    @Override
    public List<VisitorBenefitResponse> cancelByPassportNumber(String passportNumber) {
        Visitor visitor = visitorService.getEntityByPassportNumber(passportNumber);
        List<VisitorBenefit> all = visitorBenefitRepository.findAllByVisitorId(visitor.getId());
        List<VisitorBenefit> cancellable = all.stream()
                .filter(visitorBenefit -> !NON_CANCELLABLE_STATUSES.contains(visitorBenefit.getStatus()))
                .toList();
        if (cancellable.isEmpty()) {
            throw new IllegalStateException(
                    "No cancellable benefits for visitor with passport number: " + passportNumber);
        }
        cancellable.forEach(visitorBenefit -> visitorBenefit.setStatus(VisitorStatus.CANCELLED));
        return toResponses(all);
    }

    @Override
    public int expireDueBenefits(LocalDate today) {
        List<VisitorBenefit> due = visitorBenefitRepository.findAllByExpiryDateLessThanEqualAndStatusNotIn(
                today, EnumSet.of(VisitorStatus.EXPIRED, VisitorStatus.DEACTIVATED, VisitorStatus.CANCELLED));
        due.forEach(visitorBenefit -> visitorBenefit.setStatus(VisitorStatus.EXPIRED));
        return due.size();
    }

    @Override
    public void delete(UUID id) {
        visitorBenefitRepository.delete(getEntityById(id));
    }

    @Override
    @Transactional(readOnly = true)
    public VisitorBenefit getEntityById(UUID id) {
        return visitorBenefitRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("VisitorBenefit", id));
    }

    private List<VisitorBenefitResponse> toResponses(List<VisitorBenefit> visitorBenefits) {
        Set<UUID> benefitIds = visitorBenefits.stream()
                .map(VisitorBenefit::getBenefitId)
                .collect(Collectors.toSet());
        Map<UUID, String> namesByIds = benefitService.namesByIds(benefitIds);
        Map<VisitorBenefitKey, BigDecimal> utilizedByKey = utilizedAmountsFor(visitorBenefits);
        return visitorBenefits.stream()
                .map(visitorBenefit ->  visitorBenefitMapper.toResponse(
                        visitorBenefit,
                        namesByIds.get(visitorBenefit.getBenefitId()),
                        utilizedByKey.getOrDefault(VisitorBenefitKey.of(visitorBenefit), BigDecimal.ZERO)))
                .toList();
    }

    private BigDecimal utilizedAmountFor(VisitorBenefit visitorBenefit) {
        return utilizedAmountsFor(List.of(visitorBenefit))
                .getOrDefault(VisitorBenefitKey.of(visitorBenefit), BigDecimal.ZERO);
    }

    private Map<VisitorBenefitKey, BigDecimal> utilizedAmountsFor(List<VisitorBenefit> visitorBenefits) {
        Set<UUID> visitorIds = visitorBenefits.stream()
                .map(VisitorBenefit::getVisitorId)
                .collect(Collectors.toSet());
        Set<UUID> benefitIds = visitorBenefits.stream()
                .map(VisitorBenefit::getBenefitId)
                .collect(Collectors.toSet());
        return claimService.sumClaimedAmountsByVisitorAndBenefit(visitorIds, benefitIds).stream()
                .collect(Collectors.toMap(
                        total -> new VisitorBenefitKey(total.visitorId(), total.benefitId()),
                        ClaimUtilizationTotal::totalClaimed));
    }

    private void applyRequest(VisitorBenefit visitorBenefit, VisitorBenefitRequest request,
                              Benefit benefit, Visitor visitor) {
        visitorBenefit.setVisitorId(request.visitorId());
        visitorBenefit.setBenefitId(request.benefitId());
        visitorBenefit.setLimitAmount(
                request.limitAmount() != null ? request.limitAmount() : benefit.getLimitAmount());
        visitorBenefit.setStatus(visitor.getVisitorStatus());
        visitorBenefit.setExpiryDate(VisitorBenefit.expiryDateFor(visitor));
    }

    private record VisitorBenefitKey(UUID visitorId, UUID benefitId) {
        static VisitorBenefitKey of(VisitorBenefit visitorBenefit) {
            return new VisitorBenefitKey(visitorBenefit.getVisitorId(), visitorBenefit.getBenefitId());
        }
    }
}

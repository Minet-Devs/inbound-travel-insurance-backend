package com.travel.insurance.visitorbenefit;

import com.travel.insurance.benefit.Benefit;
import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.claim.ClaimService;
import com.travel.insurance.claim.ClaimUtilizationTotal;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitRequest;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VisitorBenefitServiceImplTest {

    @Mock
    private VisitorBenefitRepository visitorBenefitRepository;

    @Mock
    private VisitorService visitorService;

    @Mock
    private BenefitService benefitService;

    @Mock
    private ClaimService claimService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private final VisitorBenefitMapper visitorBenefitMapper = new VisitorBenefitMapper();

    private VisitorBenefitServiceImpl visitorBenefitService;

    private UUID visitorId;
    private UUID benefitId;
    private Visitor visitor;
    private Benefit benefit;

    @BeforeEach
    void setUp() {
        visitorBenefitService = new VisitorBenefitServiceImpl(
                visitorBenefitRepository, visitorBenefitMapper, visitorService, benefitService, claimService, eventPublisher);
        visitorId = UUID.randomUUID();
        benefitId = UUID.randomUUID();
        visitor = new Visitor();
        visitor.setPolicyId(UUID.randomUUID());
        visitor.setDateIn(java.time.LocalDate.of(2026, 1, 1));
        benefit = new Benefit();
        benefit.setBenefitName("Medical Expenses");
        benefit.setLimitAmount(new BigDecimal("100000.00"));
    }

    @Test
    void provisionCatalogBenefitsInsertsEveryCatalogBenefitPerVisitorInOneBatchAndPublishesEvents() {
        UUID otherVisitorId = UUID.randomUUID();
        Visitor other = new Visitor();
        other.setDateIn(java.time.LocalDate.of(2026, 2, 1));
        visitor.setVisitorStatus(com.travel.insurance.visitor.VisitorStatus.ACTIVE);
        other.setVisitorStatus(com.travel.insurance.visitor.VisitorStatus.PENDING);
        visitor.setId(visitorId);
        other.setId(otherVisitorId);
        when(visitorService.getEntitiesByIds(List.of(visitorId, otherVisitorId))).thenReturn(List.of(other, visitor));
        when(benefitService.listAll()).thenReturn(List.of(
                new com.travel.insurance.benefit.dto.BenefitResponse(benefitId, "Medical", new BigDecimal("500.00"),
                        java.time.Instant.now(), java.time.Instant.now()),
                new com.travel.insurance.benefit.dto.BenefitResponse(UUID.randomUUID(), "Repatriation",
                        new BigDecimal("100.00"), java.time.Instant.now(), java.time.Instant.now())));

        visitorBenefitService.provisionCatalogBenefits(List.of(visitorId, otherVisitorId));

        org.mockito.ArgumentCaptor<List<VisitorBenefit>> saved = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(visitorBenefitRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).hasSize(4);
        assertThat(saved.getValue()).filteredOn(vb -> vb.getVisitorId().equals(visitorId))
                .extracting(VisitorBenefit::getStatus).containsOnly(com.travel.insurance.visitor.VisitorStatus.ACTIVE);
        assertThat(saved.getValue()).filteredOn(vb -> vb.getVisitorId().equals(otherVisitorId))
                .extracting(VisitorBenefit::getStatus).containsOnly(com.travel.insurance.visitor.VisitorStatus.PENDING);
        assertThat(saved.getValue()).filteredOn(vb -> vb.getVisitorId().equals(visitorId))
                .extracting(VisitorBenefit::getExpiryDate).containsOnly(java.time.LocalDate.of(2026, 4, 1));
        assertThat(saved.getValue()).filteredOn(vb -> vb.getVisitorId().equals(otherVisitorId))
                .extracting(VisitorBenefit::getExpiryDate).containsOnly(java.time.LocalDate.of(2026, 5, 2));
        verify(benefitService, org.mockito.Mockito.times(1)).listAll();
        verify(visitorService, org.mockito.Mockito.never()).getEntityById(any());
        verify(eventPublisher).publishEvent(new VisitorBenefitAssignedEvent(visitorId));
        verify(eventPublisher).publishEvent(new VisitorBenefitAssignedEvent(otherVisitorId));
    }

    @Test
    void provisionByPassportCreatesOnlyMissingCatalogBenefitsAndPublishesEvent() {
        visitor.setId(visitorId);
        visitor.setVisitorStatus(com.travel.insurance.visitor.VisitorStatus.ACTIVE);
        UUID missingBenefitId = UUID.randomUUID();
        VisitorBenefit existing = new VisitorBenefit();
        existing.setVisitorId(visitorId);
        existing.setBenefitId(benefitId);
        existing.setLimitAmount(new BigDecimal("500.00"));
        when(visitorService.getEntityByPassportNumber("P1234567")).thenReturn(visitor);
        when(visitorBenefitRepository.findAllByVisitorId(visitorId)).thenReturn(List.of(existing));
        when(benefitService.listAll()).thenReturn(List.of(
                new com.travel.insurance.benefit.dto.BenefitResponse(benefitId, "Medical", new BigDecimal("500.00"),
                        java.time.Instant.now(), java.time.Instant.now()),
                new com.travel.insurance.benefit.dto.BenefitResponse(missingBenefitId, "Repatriation",
                        new BigDecimal("100.00"), java.time.Instant.now(), java.time.Instant.now())));
        when(visitorBenefitRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<VisitorBenefitResponse> responses =
                visitorBenefitService.provisionMissingCatalogBenefitsByPassportNumber("P1234567");

        org.mockito.ArgumentCaptor<List<VisitorBenefit>> saved = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(visitorBenefitRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).singleElement().satisfies(vb -> {
            assertThat(vb.getVisitorId()).isEqualTo(visitorId);
            assertThat(vb.getBenefitId()).isEqualTo(missingBenefitId);
            assertThat(vb.getLimitAmount()).isEqualByComparingTo("100.00");
            assertThat(vb.getStatus()).isEqualTo(com.travel.insurance.visitor.VisitorStatus.ACTIVE);
        });
        assertThat(responses).extracting(VisitorBenefitResponse::benefitId)
                .containsExactlyInAnyOrder(benefitId, missingBenefitId);
        verify(eventPublisher).publishEvent(new VisitorBenefitAssignedEvent(visitorId));
    }

    @Test
    void provisionByVisitorIdCreatesOnlyMissingCatalogBenefits() {
        visitor.setId(visitorId);
        UUID missingBenefitId = UUID.randomUUID();
        VisitorBenefit existing = new VisitorBenefit();
        existing.setVisitorId(visitorId);
        existing.setBenefitId(benefitId);
        existing.setLimitAmount(new BigDecimal("500.00"));
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor);
        when(visitorBenefitRepository.findAllByVisitorId(visitorId)).thenReturn(List.of(existing));
        when(benefitService.listAll()).thenReturn(List.of(
                new com.travel.insurance.benefit.dto.BenefitResponse(benefitId, "Medical", new BigDecimal("500.00"),
                        java.time.Instant.now(), java.time.Instant.now()),
                new com.travel.insurance.benefit.dto.BenefitResponse(missingBenefitId, "Repatriation",
                        new BigDecimal("100.00"), java.time.Instant.now(), java.time.Instant.now())));
        when(visitorBenefitRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<VisitorBenefitResponse> responses = visitorBenefitService.provisionMissingCatalogBenefits(visitorId);

        assertThat(responses).extracting(VisitorBenefitResponse::benefitId)
                .containsExactlyInAnyOrder(benefitId, missingBenefitId);
        verify(eventPublisher).publishEvent(new VisitorBenefitAssignedEvent(visitorId));
    }

    @Test
    void provisionByPassportIsNoOpWhenVisitorAlreadyHoldsEveryCatalogBenefit() {
        visitor.setId(visitorId);
        VisitorBenefit existing = new VisitorBenefit();
        existing.setVisitorId(visitorId);
        existing.setBenefitId(benefitId);
        existing.setLimitAmount(new BigDecimal("500.00"));
        when(visitorService.getEntityByPassportNumber("P1234567")).thenReturn(visitor);
        when(visitorBenefitRepository.findAllByVisitorId(visitorId)).thenReturn(List.of(existing));
        when(benefitService.listAll()).thenReturn(List.of(
                new com.travel.insurance.benefit.dto.BenefitResponse(benefitId, "Medical", new BigDecimal("500.00"),
                        java.time.Instant.now(), java.time.Instant.now())));

        List<VisitorBenefitResponse> responses =
                visitorBenefitService.provisionMissingCatalogBenefitsByPassportNumber("P1234567");

        assertThat(responses).extracting(VisitorBenefitResponse::benefitId).containsExactly(benefitId);
        verify(visitorBenefitRepository, never()).saveAll(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void provisionByPassportPropagatesNotFoundForUnknownPassport() {
        when(visitorService.getEntityByPassportNumber("UNKNOWN"))
                .thenThrow(new com.travel.insurance.common.exception.ResourceNotFoundException("Visitor", "UNKNOWN"));

        assertThatThrownBy(() -> visitorBenefitService.provisionMissingCatalogBenefitsByPassportNumber("UNKNOWN"))
                .isInstanceOf(com.travel.insurance.common.exception.ResourceNotFoundException.class);
        verify(visitorBenefitRepository, never()).saveAll(any());
    }

    private VisitorBenefit benefitWithStatus(com.travel.insurance.visitor.VisitorStatus status) {
        VisitorBenefit vb = new VisitorBenefit();
        vb.setVisitorId(visitorId);
        vb.setBenefitId(UUID.randomUUID());
        vb.setLimitAmount(new BigDecimal("100.00"));
        vb.setStatus(status);
        return vb;
    }

    @Test
    void cancelByPassportCancelsOnlyNonTerminalBenefits() {
        visitor.setId(visitorId);
        VisitorBenefit active = benefitWithStatus(com.travel.insurance.visitor.VisitorStatus.ACTIVE);
        VisitorBenefit pending = benefitWithStatus(com.travel.insurance.visitor.VisitorStatus.PENDING);
        VisitorBenefit expired = benefitWithStatus(com.travel.insurance.visitor.VisitorStatus.EXPIRED);
        VisitorBenefit deactivated = benefitWithStatus(com.travel.insurance.visitor.VisitorStatus.DEACTIVATED);
        when(visitorService.getEntityByPassportNumber("P1234567")).thenReturn(visitor);
        when(visitorBenefitRepository.findAllByVisitorId(visitorId))
                .thenReturn(List.of(active, pending, expired, deactivated));

        List<VisitorBenefitResponse> responses = visitorBenefitService.cancelByPassportNumber("P1234567");

        assertThat(active.getStatus()).isEqualTo(com.travel.insurance.visitor.VisitorStatus.CANCELLED);
        assertThat(pending.getStatus()).isEqualTo(com.travel.insurance.visitor.VisitorStatus.CANCELLED);
        assertThat(expired.getStatus()).isEqualTo(com.travel.insurance.visitor.VisitorStatus.EXPIRED);
        assertThat(deactivated.getStatus()).isEqualTo(com.travel.insurance.visitor.VisitorStatus.DEACTIVATED);
        assertThat(responses).hasSize(4);
    }

    @Test
    void cancelByPassportThrowsWhenNothingIsCancellable() {
        visitor.setId(visitorId);
        when(visitorService.getEntityByPassportNumber("P1234567")).thenReturn(visitor);
        when(visitorBenefitRepository.findAllByVisitorId(visitorId)).thenReturn(List.of(
                benefitWithStatus(com.travel.insurance.visitor.VisitorStatus.CANCELLED),
                benefitWithStatus(com.travel.insurance.visitor.VisitorStatus.EXPIRED)));

        assertThatThrownBy(() -> visitorBenefitService.cancelByPassportNumber("P1234567"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cancelByPassportPropagatesNotFoundForUnknownPassport() {
        when(visitorService.getEntityByPassportNumber("UNKNOWN"))
                .thenThrow(new com.travel.insurance.common.exception.ResourceNotFoundException("Visitor", "UNKNOWN"));

        assertThatThrownBy(() -> visitorBenefitService.cancelByPassportNumber("UNKNOWN"))
                .isInstanceOf(com.travel.insurance.common.exception.ResourceNotFoundException.class);
    }

    @Test
    void createSnapshotsLimitFromBenefitWhenNotProvided() {
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor);
        when(benefitService.getEntityById(benefitId)).thenReturn(benefit);
        when(visitorBenefitRepository.existsByVisitorIdAndBenefitId(visitorId, benefitId))
                .thenReturn(false);
        when(visitorBenefitRepository.save(any(VisitorBenefit.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        VisitorBenefitResponse response = visitorBenefitService.create(
                new VisitorBenefitRequest(visitorId, benefitId, null));

        assertThat(response.limitAmount()).isEqualByComparingTo("100000.00");
        assertThat(response.visitorId()).isEqualTo(visitorId);
        assertThat(response.benefitId()).isEqualTo(benefitId);
        assertThat(response.benefitName()).isEqualTo("Medical Expenses");
        assertThat(response.expiryDate()).isEqualTo(java.time.LocalDate.of(2026, 4, 1));
        verify(eventPublisher).publishEvent(new VisitorBenefitAssignedEvent(visitor.getId()));
    }

    @Test
    void listAllByVisitorResolvesBenefitNames() {
        VisitorBenefit visitorBenefit = new VisitorBenefit();
        visitorBenefit.setVisitorId(visitorId);
        visitorBenefit.setBenefitId(benefitId);
        visitorBenefit.setLimitAmount(new BigDecimal("100000.00"));
        when(visitorBenefitRepository.findAllByVisitorId(visitorId))
                .thenReturn(List.of(visitorBenefit));
        when(benefitService.namesByIds(Set.of(benefitId)))
                .thenReturn(Map.of(benefitId, "Medical Expenses"));
        when(claimService.sumClaimedAmountsByVisitorAndBenefit(Set.of(visitorId), Set.of(benefitId)))
                .thenReturn(List.of(new ClaimUtilizationTotal(visitorId, benefitId, new BigDecimal("30000.00"))));

        List<VisitorBenefitResponse> responses = visitorBenefitService.listAllByVisitor(visitorId);

        assertThat(responses).hasSize(1);
        assertThat(responses.getFirst().benefitName()).isEqualTo("Medical Expenses");
        assertThat(responses.getFirst().limitAmount()).isEqualByComparingTo("100000.00");
        assertThat(responses.getFirst().utilizedAmount()).isEqualByComparingTo("30000.00");
        assertThat(responses.getFirst().balance()).isEqualByComparingTo("70000.00");
    }

    @Test
    void listAllByVisitorDefaultsUtilizedAmountToZeroWhenNoClaims() {
        VisitorBenefit visitorBenefit = new VisitorBenefit();
        visitorBenefit.setVisitorId(visitorId);
        visitorBenefit.setBenefitId(benefitId);
        visitorBenefit.setLimitAmount(new BigDecimal("100000.00"));
        when(visitorBenefitRepository.findAllByVisitorId(visitorId))
                .thenReturn(List.of(visitorBenefit));
        when(benefitService.namesByIds(Set.of(benefitId)))
                .thenReturn(Map.of(benefitId, "Medical Expenses"));
        when(claimService.sumClaimedAmountsByVisitorAndBenefit(Set.of(visitorId), Set.of(benefitId)))
                .thenReturn(List.of());

        List<VisitorBenefitResponse> responses = visitorBenefitService.listAllByVisitor(visitorId);

        assertThat(responses.getFirst().utilizedAmount()).isEqualByComparingTo("0");
        assertThat(responses.getFirst().balance()).isEqualByComparingTo("100000.00");
    }

    @Test
    void createUsesExplicitLimitWhenProvided() {
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor);
        when(benefitService.getEntityById(benefitId)).thenReturn(benefit);
        when(visitorBenefitRepository.existsByVisitorIdAndBenefitId(visitorId, benefitId))
                .thenReturn(false);
        when(visitorBenefitRepository.save(any(VisitorBenefit.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        VisitorBenefitResponse response = visitorBenefitService.create(
                new VisitorBenefitRequest(visitorId, benefitId, new BigDecimal("50000.00")));

        assertThat(response.limitAmount()).isEqualByComparingTo("50000.00");
    }

    @Test
    void createRejectsDuplicateAssignment() {
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor);
        when(benefitService.getEntityById(benefitId)).thenReturn(benefit);
        when(visitorBenefitRepository.existsByVisitorIdAndBenefitId(visitorId, benefitId))
                .thenReturn(true);

        assertThatThrownBy(() -> visitorBenefitService.create(
                new VisitorBenefitRequest(visitorId, benefitId, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(benefitId.toString());
        verify(visitorBenefitRepository, never()).save(any());
    }

    @Test
    void expireDueBenefitsMarksDueBenefitsExpiredAndReturnsCount() {
        VisitorBenefit first = new VisitorBenefit();
        first.setStatus(com.travel.insurance.visitor.VisitorStatus.ACTIVE);
        VisitorBenefit second = new VisitorBenefit();
        second.setStatus(com.travel.insurance.visitor.VisitorStatus.SUSPENDED);
        java.time.LocalDate today = java.time.LocalDate.of(2027, 3, 22);
        when(visitorBenefitRepository.findAllByExpiryDateLessThanEqualAndStatusNotIn(
                today, java.util.EnumSet.of(com.travel.insurance.visitor.VisitorStatus.EXPIRED,
                        com.travel.insurance.visitor.VisitorStatus.DEACTIVATED,
                        com.travel.insurance.visitor.VisitorStatus.CANCELLED)))
                .thenReturn(List.of(first, second));

        int count = visitorBenefitService.expireDueBenefits(today);

        assertThat(count).isEqualTo(2);
        assertThat(List.of(first, second)).extracting(VisitorBenefit::getStatus)
                .containsOnly(com.travel.insurance.visitor.VisitorStatus.EXPIRED);
    }
}

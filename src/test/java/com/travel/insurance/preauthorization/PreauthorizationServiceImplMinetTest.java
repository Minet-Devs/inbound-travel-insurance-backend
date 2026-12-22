package com.travel.insurance.preauthorization;

import com.travel.insurance.common.actor.ActorContext;
import com.travel.insurance.minet.MinetPreauthOutbox;
import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.MinetImportResult;
import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.domain.VisitType;
import com.travel.insurance.common.messaging.EventPublisher;
import com.travel.insurance.common.service.CurrencyConversionService;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.medicalservice.MedicalServiceService;
import com.travel.insurance.policy.Policy;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Import of pre-authorizations created in Minet, and Minet's status changes for them. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PreauthorizationServiceImplMinetTest {

    @Mock
    private PreauthorizationRepository preauthorizationRepository;
    @Mock
    private PreauthorizationEnhancementRepository preauthorizationEnhancementRepository;
    @Mock
    private PreauthorizationItemRepository preauthorizationItemRepository;
    @Mock
    private PolicyService policyService;
    @Mock
    private BenefitService benefitService;
    @Mock
    private VisitorService visitorService;
    @Mock
    private Icd11CodeService icd11CodeService;
    @Mock
    private ServiceProviderService serviceProviderService;
    @Mock
    private InsurerService insurerService;
    @Mock
    private MedicalServiceService medicalServiceService;
    @Mock
    private EventPublisher eventPublisher;
    @Mock
    private CurrencyConversionService currencyConversionService;
    @Mock
    private MinetPreauthOutbox minetPreauthOutbox;

    private PreauthorizationServiceImpl service;

    private final UUID preauthId = UUID.randomUUID();
    private final UUID roundId = UUID.randomUUID();
    private final UUID policyId = UUID.randomUUID();
    private final UUID insurerId = UUID.randomUUID();
    private final UUID visitorId = UUID.randomUUID();
    private final UUID benefitId = UUID.randomUUID();
    private final UUID providerId = UUID.randomUUID();

    @Mock
    private com.travel.insurance.visitorbenefit.VisitorBenefitExpiryService visitorBenefitExpiryService;

    @BeforeEach
    void setUp() {
        service = new PreauthorizationServiceImpl(
                preauthorizationRepository, preauthorizationEnhancementRepository, preauthorizationItemRepository,
                new PreauthorizationMapper(), policyService, benefitService, visitorService, icd11CodeService,
                serviceProviderService, insurerService, medicalServiceService, eventPublisher,
                currencyConversionService, minetPreauthOutbox, new ActorContext(), visitorBenefitExpiryService);
        Visitor visitor = new Visitor();
        visitor.setId(visitorId);
        visitor.setPolicyId(policyId);
        Policy policy = new Policy();
        policy.setId(policyId);
        policy.setInsurerId(insurerId);
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor);
        when(policyService.getEntityById(policyId)).thenReturn(policy);
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(new BigDecimal("0.0077"));
        when(preauthorizationRepository.findByMinetPreauthId("pa-77")).thenReturn(Optional.empty());
        when(preauthorizationRepository.save(any(Preauthorization.class))).thenAnswer(invocation -> {
            Preauthorization preauthorization = invocation.getArgument(0);
            preauthorization.setId(preauthId);
            return preauthorization;
        });
        when(preauthorizationEnhancementRepository.save(any(PreauthorizationEnhancement.class))).thenAnswer(invocation -> {
            PreauthorizationEnhancement round = invocation.getArgument(0);
            round.setId(roundId);
            return round;
        });
    }

    @Test
    void importsAPendingPreauthWithItsLinesAsRoundOne() {
        MinetImportResult result = service.importFromMinet(source("Pending_Approval", null));

        assertThat(result).isEqualTo(new MinetImportResult(preauthId, true));
        ArgumentCaptor<Preauthorization> saved = ArgumentCaptor.forClass(Preauthorization.class);
        verify(preauthorizationRepository).save(saved.capture());
        Preauthorization preauthorization = saved.getValue();
        assertThat(preauthorization.getSource()).isEqualTo(RecordSource.MINET);
        assertThat(preauthorization.getMinetPreauthId()).isEqualTo("pa-77");
        assertThat(preauthorization.getMinetPreauthNumber()).isEqualTo("PA-77");
        assertThat(preauthorization.getMinetPreauthType()).isEqualTo(MinetCaptureType.PROXY);
        assertThat(preauthorization.getMinetStatus()).isEqualTo("Pending_Approval");
        assertThat(preauthorization.getStatus()).isEqualTo(PreauthorizationStatus.PENDING);
        assertThat(preauthorization.getPolicyId()).isEqualTo(policyId);
        assertThat(preauthorization.getInsurerId()).isEqualTo(insurerId);
        assertThat(preauthorization.getRequestedAmount()).isEqualByComparingTo("50000");
        assertThat(preauthorization.getVisitType()).isEqualTo(VisitType.INPATIENT);

        ArgumentCaptor<PreauthorizationEnhancement> round = ArgumentCaptor.forClass(PreauthorizationEnhancement.class);
        verify(preauthorizationEnhancementRepository).save(round.capture());
        assertThat(round.getValue().getPreauthorizationId()).isEqualTo(preauthId);
        assertThat(round.getValue().getRequestedAmount()).isEqualByComparingTo("50000");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PreauthorizationItem>> items = ArgumentCaptor.forClass(List.class);
        verify(preauthorizationItemRepository).saveAll(items.capture());
        assertThat(items.getValue()).hasSize(1);
        assertThat(items.getValue().get(0).getEnhancementId()).isEqualTo(roundId);
        assertThat(items.getValue().get(0).getQuantity()).isEqualByComparingTo("1");
        assertThat(items.getValue().get(0).getUnitPrice()).isEqualByComparingTo("50000");
    }

    @Test
    void importedApprovalCarriesTheApprovedAmountInDollars() {
        service.importFromMinet(source("Approved", new BigDecimal("40000")));

        ArgumentCaptor<Preauthorization> saved = ArgumentCaptor.forClass(Preauthorization.class);
        verify(preauthorizationRepository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(PreauthorizationStatus.APPROVED);
        assertThat(saved.getValue().getApprovedAmountInDollars()).isEqualByComparingTo("308.00");
    }

    @Test
    void reSendOfAnImportedPreauthChangesNothing() {
        Preauthorization existing = new Preauthorization();
        existing.setId(preauthId);
        when(preauthorizationRepository.findByMinetPreauthId("pa-77")).thenReturn(Optional.of(existing));

        MinetImportResult result = service.importFromMinet(source("Pending", null));

        assertThat(result).isEqualTo(new MinetImportResult(preauthId, false));
        verify(preauthorizationRepository, never()).save(any());
        verify(preauthorizationItemRepository, never()).saveAll(anyList());
    }

    @Test
    void statusUpdateMapsTheStatusAndKeepsMinetsName() {
        Preauthorization preauthorization = existing();
        Instant changedAt = Instant.parse("2026-12-08T10:00:00Z");

        boolean applied = service.applyMinetStatusUpdate(preauthId, "e-1", "Partially_Approved",
                new BigDecimal("30000"), changedAt, List.of("reduced", " "));

        assertThat(applied).isTrue();
        assertThat(preauthorization.getStatus()).isEqualTo(PreauthorizationStatus.PARTIALLY_APPROVED);
        assertThat(preauthorization.getMinetStatus()).isEqualTo("Partially_Approved");
        assertThat(preauthorization.getApprovedAmount()).isEqualByComparingTo("30000");
        assertThat(preauthorization.getApprovedAmountInDollars()).isEqualByComparingTo("231.00");
        assertThat(preauthorization.getStatusChangedAt()).isEqualTo(changedAt);
        assertThat(preauthorization.getStatusComments()).isEqualTo("reduced");
        assertThat(preauthorization.getMinetLastEventId()).isEqualTo("e-1");
        // Minet's own decision is not sent back to Minet
        org.mockito.Mockito.verifyNoInteractions(minetPreauthOutbox);
    }

    @Test
    void statusThatSaysNothingAboutTheDecisionKeepsTheStatus() {
        Preauthorization preauthorization = existing();
        preauthorization.setStatus(PreauthorizationStatus.APPROVED);

        service.applyMinetStatusUpdate(preauthId, "e-1", "LetterSent", null, null, null);

        assertThat(preauthorization.getStatus()).isEqualTo(PreauthorizationStatus.APPROVED);
        assertThat(preauthorization.getMinetStatus()).isEqualTo("LetterSent");
    }

    @Test
    void repeatedOrOlderEventsAreIgnored() {
        Preauthorization preauthorization = existing();
        preauthorization.setMinetLastEventId("e-1");
        preauthorization.setStatusChangedAt(Instant.parse("2026-12-08T10:00:00Z"));

        assertThat(service.applyMinetStatusUpdate(preauthId, "e-1", "Rejected", null, null, null)).isFalse();
        assertThat(service.applyMinetStatusUpdate(preauthId, "e-2", "Rejected", null,
                Instant.parse("2026-12-08T09:00:00Z"), null)).isFalse();
        assertThat(preauthorization.getStatus()).isEqualTo(PreauthorizationStatus.PENDING);
        verify(preauthorizationRepository, never()).save(any());
    }

    private Preauthorization existing() {
        Preauthorization preauthorization = new Preauthorization();
        preauthorization.setId(preauthId);
        when(preauthorizationRepository.findById(preauthId)).thenReturn(Optional.of(preauthorization));
        return preauthorization;
    }

    private MinetPreauthImport source(String status, BigDecimal approved) {
        return new MinetPreauthImport("pa-77", "PA-77", MinetCaptureType.PROXY, status, visitorId, benefitId,
                providerId, null, "Admission", VisitType.INPATIENT, LocalDate.of(2026, 12, 8), null,
                new BigDecimal("50000"), approved,
                List.of(new MinetPreauthImport.Item("Admission", null, null, new BigDecimal("50000"), null),
                        new MinetPreauthImport.Item("Nil", null, null, BigDecimal.ZERO, null)));
    }
}

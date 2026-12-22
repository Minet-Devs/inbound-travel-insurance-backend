package com.travel.insurance.claim;

import com.travel.insurance.common.actor.ActorContext;
import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.MinetImportResult;
import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.domain.VisitType;
import com.travel.insurance.common.messaging.EventPublisher;
import com.travel.insurance.common.service.CurrencyConversionService;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.invoice.InvoiceService;
import com.travel.insurance.invoice.dto.InvoiceRequest;
import com.travel.insurance.medicalservice.MedicalServiceService;
import com.travel.insurance.policy.Policy;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.preauthorization.PreauthorizationService;
import com.travel.insurance.preauthorization.dto.PreauthorizationResponse;
import com.travel.insurance.procedure.ProcedureService;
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
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Import of claims created in Minet (members on INBOUND schemes). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ClaimServiceImplMinetImportTest {

    @Mock
    private ClaimRepository claimRepository;
    @Mock
    private PolicyService policyService;
    @Mock
    private BenefitService benefitService;
    @Mock
    private VisitorService visitorService;
    @Mock
    private InsurerService insurerService;
    @Mock
    private ServiceProviderService serviceProviderService;
    @Mock
    private InvoiceService invoiceService;
    @Mock
    private MedicalServiceService medicalServiceService;
    @Mock
    private Icd11CodeService icd11CodeService;
    @Mock
    private ProcedureService procedureService;
    @Mock
    private CurrencyConversionService currencyConversionService;
    @Mock
    private EventPublisher eventPublisher;
    @Mock
    private ApplicationEventPublisher applicationEventPublisher;
    @Mock
    private PreauthorizationService preauthorizationService;

    private ClaimServiceImpl claimService;

    private final UUID claimId = UUID.randomUUID();
    private final UUID policyId = UUID.randomUUID();
    private final UUID insurerId = UUID.randomUUID();
    private final UUID visitorId = UUID.randomUUID();
    private final UUID benefitId = UUID.randomUUID();
    private final UUID providerId = UUID.randomUUID();
    private final UUID diagnosisId = UUID.randomUUID();

    @Mock
    private com.travel.insurance.visitorbenefit.VisitorBenefitExpiryService visitorBenefitExpiryService;

    @BeforeEach
    void setUp() {
        claimService = new ClaimServiceImpl(
                claimRepository, new ClaimMapper(), policyService, benefitService,
                visitorService, insurerService, serviceProviderService, invoiceService,
                medicalServiceService, icd11CodeService, procedureService,
                currencyConversionService, eventPublisher, preauthorizationService, applicationEventPublisher, new ActorContext(), visitorBenefitExpiryService);
        Visitor visitor = new Visitor();
        visitor.setId(visitorId);
        visitor.setPolicyId(policyId);
        Policy policy = new Policy();
        policy.setId(policyId);
        policy.setInsurerId(insurerId);
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor);
        when(policyService.getEntityById(policyId)).thenReturn(policy);
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(new BigDecimal("0.0077"));
        when(claimRepository.findByMinetClaimId("6af2ef28")).thenReturn(Optional.empty());
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> {
            Claim claim = invocation.getArgument(0);
            if (claim.getId() == null) {
                claim.setId(claimId);
            }
            return claim;
        });
    }

    @Test
    void createsTheClaimWithMinetDetailsInvoicesAndSubmittedStatus() {
        MinetImportResult result = claimService.importFromMinet(source("Pending", null, List.of(invoice(
                new BigDecimal("1500.00"),
                new MinetClaimImport.Item("Consultation", null, null, new BigDecimal("1000.00"), null),
                new MinetClaimImport.Item("Zero-rated", BigDecimal.ONE, null, BigDecimal.ZERO, null),
                new MinetClaimImport.Item("Drugs", new BigDecimal("2"), new BigDecimal("250"), new BigDecimal("500"),
                        LocalDate.of(2026, 12, 8))))));

        assertThat(result).isEqualTo(new MinetImportResult(claimId, true));
        ArgumentCaptor<Claim> saved = ArgumentCaptor.forClass(Claim.class);
        verify(claimRepository, org.mockito.Mockito.atLeastOnce()).save(saved.capture());
        Claim claim = saved.getValue();
        assertThat(claim.getSource()).isEqualTo(RecordSource.MINET);
        assertThat(claim.getMinetClaimId()).isEqualTo("6af2ef28");
        assertThat(claim.getMinetClaimNumber()).isEqualTo("CLM-1");
        assertThat(claim.getMinetClaimType()).isEqualTo(MinetCaptureType.DC);
        assertThat(claim.getMinetStatus()).isEqualTo("Pending");
        // a status we do not model: a claim checked out in Minet is submitted
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.SUBMITTED);
        assertThat(claim.getPolicyId()).isEqualTo(policyId);
        assertThat(claim.getInsurerId()).isEqualTo(insurerId);
        assertThat(claim.getVisitorId()).isEqualTo(visitorId);
        assertThat(claim.getBenefitId()).isEqualTo(benefitId);
        assertThat(claim.getServiceProviderId()).isEqualTo(providerId);
        assertThat(claim.getDiagnosisIds()).containsExactly(diagnosisId);
        assertThat(claim.getVisitType()).isEqualTo(VisitType.OUTPATIENT);
        assertThat(claim.isSentToMinet()).isTrue();
        assertThat(claim.getStatusChangedAt()).isNotNull();

        ArgumentCaptor<InvoiceRequest> invoice = ArgumentCaptor.forClass(InvoiceRequest.class);
        verify(invoiceService).create(invoice.capture());
        assertThat(invoice.getValue().claimId()).isEqualTo(claimId);
        assertThat(invoice.getValue().totalAmount()).isEqualByComparingTo("1500.00");
        assertThat(invoice.getValue().currency()).isEqualTo("KES");
        // the zero line is dropped; a missing quantity is 1 and a missing unit price is amount / quantity
        assertThat(invoice.getValue().invoiceItems()).hasSize(2);
        assertThat(invoice.getValue().invoiceItems().get(0).quantity()).isEqualByComparingTo("1");
        assertThat(invoice.getValue().invoiceItems().get(0).unitPrice()).isEqualByComparingTo("1000.00");
        assertThat(invoice.getValue().invoiceItems().get(1).unitPrice()).isEqualByComparingTo("250");
        verify(applicationEventPublisher, never()).publishEvent(any());
    }

    @Test
    void appliesAStatusMinetSendsThatWeModel() {
        claimService.importFromMinet(source("Approved", null, List.of()));

        ArgumentCaptor<Claim> saved = ArgumentCaptor.forClass(Claim.class);
        verify(claimRepository, org.mockito.Mockito.atLeastOnce()).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ClaimStatus.APPROVED);
        assertThat(saved.getValue().getClaimedAmount()).isEqualByComparingTo("1500.00");
        verify(invoiceService, never()).create(any());
    }

    @Test
    void invoiceWithoutAnyPositiveAmountIsNotCreated() {
        claimService.importFromMinet(source("Pending", null, List.of(invoice(null,
                new MinetClaimImport.Item("Waived", BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, null)))));

        verify(invoiceService, never()).create(any());
    }

    @Test
    void reSendOfAnImportedClaimChangesNothing() {
        Claim existing = new Claim();
        existing.setId(claimId);
        when(claimRepository.findByMinetClaimId("6af2ef28")).thenReturn(Optional.of(existing));

        MinetImportResult result = claimService.importFromMinet(source("Pending", null, List.of()));

        assertThat(result).isEqualTo(new MinetImportResult(claimId, false));
        verify(claimRepository, never()).save(any());
        verify(invoiceService, never()).create(any());
    }

    @Test
    void claimMadeAgainstAPreauthMarksItConverted() {
        UUID preauthId = UUID.randomUUID();

        claimService.importFromMinet(source("Pending", preauthId, List.of()));

        verify(preauthorizationService).markPreAuthorizationConvertedToClaim(preauthId);
    }

    @Test
    void preauthCreatedInMinetCannotBeConvertedHere() {
        UUID preauthId = UUID.randomUUID();
        when(preauthorizationService.getById(preauthId)).thenReturn(mock(PreauthorizationResponse.class));
        when(preauthorizationService.isFromMinet(preauthId)).thenReturn(true);

        assertThatThrownBy(() -> claimService.createFromPreauthorization(preauthId, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("created in Minet");
        verify(claimRepository, never()).save(any());
        verify(applicationEventPublisher, never()).publishEvent(any());
    }

    private MinetClaimImport source(String status, UUID preauthId, List<MinetClaimImport.Invoice> invoices) {
        return new MinetClaimImport("6af2ef28", "CLM-1", MinetCaptureType.DC, status, visitorId, benefitId,
                providerId, preauthId, Set.of(diagnosisId), "Seen at OPD", VisitType.OUTPATIENT, "kes",
                new BigDecimal("1500.00"), null, invoices);
    }

    private static MinetClaimImport.Invoice invoice(BigDecimal total, MinetClaimImport.Item... items) {
        return new MinetClaimImport.Invoice("INV-1", LocalDate.of(2026, 12, 8), total, List.of(items));
    }
}

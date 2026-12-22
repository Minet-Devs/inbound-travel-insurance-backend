package com.travel.insurance.minet;

import com.travel.insurance.claim.ClaimService;
import com.travel.insurance.claim.MinetClaimImport;
import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.MinetImportResult;
import com.travel.insurance.common.domain.VisitType;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.preauthorization.MinetPreauthImport;
import com.travel.insurance.preauthorization.PreauthorizationService;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.serviceprovider.dto.ServiceProviderResponse;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitorbenefit.VisitorBenefitService;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MinetInboundRecordServiceImplTest {

    @Mock
    private ClaimService claimService;
    @Mock
    private PreauthorizationService preauthorizationService;
    @Mock
    private VisitorService visitorService;
    @Mock
    private VisitorBenefitService visitorBenefitService;
    @Mock
    private ServiceProviderService serviceProviderService;
    @Mock
    private Icd11CodeService icd11CodeService;

    @InjectMocks
    private MinetInboundRecordServiceImpl service;

    private final UUID visitorId = UUID.randomUUID();
    private final UUID providerId = UUID.randomUUID();
    private final UUID outpatientId = UUID.randomUUID();
    private final UUID inpatientId = UUID.randomUUID();
    private final UUID diagnosisId = UUID.randomUUID();
    private final UUID claimId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(visitorService.findIdByPassportNumber("A1234567")).thenReturn(Optional.of(visitorId));
        when(serviceProviderService.findByMinetServiceProviderId("prov-9"))
                .thenReturn(List.of(provider(providerId, "Nairobi Hospital")));
        when(visitorBenefitService.listAllByVisitor(visitorId)).thenReturn(List.of(
                benefit(outpatientId, "Outpatient"), benefit(inpatientId, "Inpatient")));
        when(icd11CodeService.findIdByCode("CA40")).thenReturn(Optional.of(diagnosisId));
        when(icd11CodeService.findIdByCode("J18.9")).thenReturn(Optional.empty());
        when(claimService.importFromMinet(any())).thenReturn(new MinetImportResult(claimId, true));
        when(preauthorizationService.importFromMinet(any())).thenReturn(new MinetImportResult(claimId, true));
    }

    @Test
    void importsAClaimMatchedByPassportProviderAndBenefitName() {
        MinetInboundRecordRequests.ImportResponse response = service.importClaim(claim("DC", "outpatient ",
                new MinetInboundRecordRequests.Provider("prov-9", "Nairobi Hospital", null), null));

        assertThat(response).isEqualTo(new MinetInboundRecordRequests.ImportResponse(claimId, true));
        ArgumentCaptor<MinetClaimImport> captor = ArgumentCaptor.forClass(MinetClaimImport.class);
        verify(claimService).importFromMinet(captor.capture());
        MinetClaimImport imported = captor.getValue();
        assertThat(imported.minetClaimId()).isEqualTo("6af2ef28");
        assertThat(imported.type()).isEqualTo(MinetCaptureType.DC);
        assertThat(imported.visitorId()).isEqualTo(visitorId);
        assertThat(imported.serviceProviderId()).isEqualTo(providerId);
        assertThat(imported.benefitId()).isEqualTo(outpatientId);
        assertThat(imported.visitType()).isEqualTo(VisitType.OUTPATIENT);
        assertThat(imported.diagnosisIds()).containsExactly(diagnosisId);
        // an ICD code we do not hold is kept as text, not dropped
        assertThat(imported.description()).isEqualTo("Seen at OPD\nDiagnoses from Minet: J18.9 Pneumonia, unspecified");
        assertThat(imported.invoices()).hasSize(1);
        assertThat(imported.invoices().get(0).items()).hasSize(1);
    }

    @Test
    void unknownPassportIsAMatchFailureWithAMaskedPassport() {
        when(visitorService.findIdByPassportNumber("A1234567")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.importClaim(claim("DC", "Outpatient", provider9(), null)))
                .isInstanceOf(MinetMatchException.class)
                .hasMessageContaining("****4567")
                .hasMessageNotContaining("A1234567");
        verify(claimService, never()).importFromMinet(any());
    }

    @Test
    void visitorIsFoundByMembershipNumberWhenThePassportFieldDoesNotMatch() {
        when(visitorService.findIdByPassportNumber("A1234567")).thenReturn(Optional.empty());
        when(visitorService.findIdByPassportNumber("M-1")).thenReturn(Optional.of(visitorId));

        service.importClaim(claim("DC", "Outpatient", provider9(), null));

        ArgumentCaptor<MinetClaimImport> captor = ArgumentCaptor.forClass(MinetClaimImport.class);
        verify(claimService).importFromMinet(captor.capture());
        assertThat(captor.getValue().visitorId()).isEqualTo(visitorId);
    }

    @Test
    void unmappedProviderIsAMatchFailure() {
        when(serviceProviderService.findByMinetServiceProviderId("prov-9")).thenReturn(List.of());

        assertThatThrownBy(() -> service.importClaim(claim("DC", "Outpatient", provider9(), null)))
                .isInstanceOf(MinetMatchException.class)
                .hasMessageContaining("prov-9");
    }

    @Test
    void branchesSharingTheMinetIdArePickedByBranchName() {
        UUID westlands = UUID.randomUUID();
        when(serviceProviderService.findByMinetServiceProviderId("prov-9")).thenReturn(List.of(
                provider(providerId, "Nairobi Hospital"), provider(westlands, "Nairobi Hospital - Westlands")));

        service.importClaim(claim("DC", "Outpatient",
                new MinetInboundRecordRequests.Provider("prov-9", "Nairobi Hospital", "Nairobi Hospital Westlands"),
                null));

        ArgumentCaptor<MinetClaimImport> captor = ArgumentCaptor.forClass(MinetClaimImport.class);
        verify(claimService).importFromMinet(captor.capture());
        assertThat(captor.getValue().serviceProviderId()).isEqualTo(westlands);
    }

    @Test
    void branchesSharingTheMinetIdWithNoNameMatchUseTheFirstByName() {
        UUID branchA = UUID.randomUUID();
        when(serviceProviderService.findByMinetServiceProviderId("prov-9")).thenReturn(List.of(
                provider(UUID.randomUUID(), "Branch B"), provider(branchA, "Branch A")));

        service.importClaim(claim("DC", "Outpatient",
                new MinetInboundRecordRequests.Provider("prov-9", "Other", null), null));

        ArgumentCaptor<MinetClaimImport> captor = ArgumentCaptor.forClass(MinetClaimImport.class);
        verify(claimService).importFromMinet(captor.capture());
        assertThat(captor.getValue().serviceProviderId()).isEqualTo(branchA);
        assertThat(captor.getValue().minetClaimId()).isNotBlank();
    }

    @Test
    void unknownBenefitNameWithSeveralBenefitsIsAMatchFailure() {
        assertThatThrownBy(() -> service.importClaim(claim("DC", "Dental", provider9(), null)))
                .isInstanceOf(MinetMatchException.class)
                .hasMessageContaining("no benefit named Dental")
                .hasMessageContaining("Outpatient, Inpatient");
    }

    @Test
    void visitorsOnlyBenefitIsUsedWhenTheNameDoesNotMatch() {
        when(visitorBenefitService.listAllByVisitor(visitorId)).thenReturn(List.of(benefit(outpatientId, "Medical")));

        service.importClaim(claim("PROXY", "Outpatient", provider9(), null));

        ArgumentCaptor<MinetClaimImport> captor = ArgumentCaptor.forClass(MinetClaimImport.class);
        verify(claimService).importFromMinet(captor.capture());
        assertThat(captor.getValue().benefitId()).isEqualTo(outpatientId);
        assertThat(captor.getValue().type()).isEqualTo(MinetCaptureType.PROXY);
    }

    @Test
    void typeOtherThanDcOrProxyIsRejected() {
        assertThatThrownBy(() -> service.importClaim(claim("Reimbursement", "Outpatient", provider9(), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DC or PROXY");
    }

    @Test
    void claimIsLinkedToAPreauthWeHoldAndNotToAnUnknownOne() {
        UUID preauthId = UUID.randomUUID();
        when(preauthorizationService.exists(preauthId)).thenReturn(true);

        service.importClaim(claim("DC", "Outpatient", provider9(), preauthId.toString()));
        service.importClaim(claim("DC", "Outpatient", provider9(), UUID.randomUUID().toString()));

        ArgumentCaptor<MinetClaimImport> captor = ArgumentCaptor.forClass(MinetClaimImport.class);
        verify(claimService, org.mockito.Mockito.times(2)).importFromMinet(captor.capture());
        assertThat(captor.getAllValues().get(0).preauthorizationId()).isEqualTo(preauthId);
        assertThat(captor.getAllValues().get(1).preauthorizationId()).isNull();
    }

    @Test
    void importsAPreauthWithItsFirstMatchedDiagnosis() {
        MinetInboundRecordRequests.Preauth request = new MinetInboundRecordRequests.Preauth(
                "e-1", " pa-77 ", "PA-77", "proxy", "Pending",
                new MinetInboundRecordRequests.Member("A1234567", null, null), provider9(),
                "Inpatient", "In_Patient",
                List.of(new MinetInboundRecordRequests.Diagnosis("CA40", "Pneumonia")),
                "Admission", LocalDate.of(2026, 12, 8), null, new BigDecimal("50000"), null,
                List.of(new MinetInboundRecordRequests.LineItem("Admission", null, null, new BigDecimal("50000"), null)));

        service.importPreauth(request);

        ArgumentCaptor<MinetPreauthImport> captor = ArgumentCaptor.forClass(MinetPreauthImport.class);
        verify(preauthorizationService).importFromMinet(captor.capture());
        MinetPreauthImport imported = captor.getValue();
        assertThat(imported.minetPreauthId()).isEqualTo("pa-77");
        assertThat(imported.type()).isEqualTo(MinetCaptureType.PROXY);
        assertThat(imported.benefitId()).isEqualTo(inpatientId);
        assertThat(imported.icd11CodeId()).isEqualTo(diagnosisId);
        assertThat(imported.visitType()).isEqualTo(VisitType.INPATIENT);
        assertThat(imported.items()).hasSize(1);
    }

    @Test
    void preauthStatusChangeGoesToThePreauthNamedByTheReference() {
        UUID preauthId = UUID.randomUUID();
        when(preauthorizationService.applyMinetStatusUpdate(any(), any(), any(), any(), any(), any()))
                .thenReturn(true);

        MinetInboundRecordRequests.PreauthStatusUpdateResponse response = service.applyPreauthStatus(
                new MinetInboundRecordRequests.PreauthStatusUpdate("e-2", preauthId.toString(), null, null, null,
                        "Approved", BigDecimal.TEN, null, null));

        assertThat(response.preauthorizationId()).isEqualTo(preauthId);
        assertThat(response.applied()).isTrue();
        verify(preauthorizationService).applyMinetStatusUpdate(preauthId, "e-2", "Approved", BigDecimal.TEN, null, null);
    }

    @Test
    void preauthStatusChangeWithoutAReferenceIsRejected() {
        assertThatThrownBy(() -> service.applyPreauthStatus(new MinetInboundRecordRequests.PreauthStatusUpdate(
                "e-2", "not-a-uuid", null, null, null, "Approved", null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private MinetInboundRecordRequests.Claim claim(String type, String benefitName,
                                                   MinetInboundRecordRequests.Provider provider,
                                                   String preauthReference) {
        return new MinetInboundRecordRequests.Claim(
                "e-1", "6af2ef28", "CLM-1", type, "Pending",
                new MinetInboundRecordRequests.Member("A1234567", "M-1", "Jane Doe"),
                provider, benefitName, "OUTPATIENT",
                List.of(new MinetInboundRecordRequests.Diagnosis("CA40", "Pneumonia"),
                        new MinetInboundRecordRequests.Diagnosis("J18.9", "Pneumonia, unspecified")),
                "Seen at OPD", "KES", new BigDecimal("1500.00"), null, preauthReference,
                List.of(new MinetInboundRecordRequests.Invoice("INV-1", LocalDate.of(2026, 12, 8),
                        new BigDecimal("1500.00"), List.of(new MinetInboundRecordRequests.LineItem(
                        "Consultation", BigDecimal.ONE, new BigDecimal("1500.00"), new BigDecimal("1500.00"),
                        null)))));
    }

    private static MinetInboundRecordRequests.Provider provider9() {
        return new MinetInboundRecordRequests.Provider("prov-9", "Nairobi Hospital", null);
    }

    private static ServiceProviderResponse provider(UUID id, String name) {
        return new ServiceProviderResponse(id, name, null, null, null, null, null, null, null, null, null, "prov-9");
    }

    private VisitorBenefitResponse benefit(UUID benefitId, String name) {
        return new VisitorBenefitResponse(UUID.randomUUID(), visitorId, benefitId, name, null, null, null, null,
                null, null, java.time.LocalDate.now().plusDays(90));
    }
}

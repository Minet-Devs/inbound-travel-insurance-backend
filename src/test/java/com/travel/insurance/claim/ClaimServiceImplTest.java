package com.travel.insurance.claim;

import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.actor.ActorContext;
import com.travel.insurance.claim.dto.ClaimUpdateRequest;
import com.travel.insurance.invoice.InvoiceChangedEvent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.travel.insurance.common.domain.VisitType;
import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.benefit.dto.BenefitResponse;
import com.travel.insurance.claim.dto.AttachInvoiceRequest;
import com.travel.insurance.claim.dto.ClaimDashboardSummary;
import com.travel.insurance.claim.dto.ClaimDecisionRequest;
import com.travel.insurance.claim.dto.ClaimExportRow;
import com.travel.insurance.claim.dto.ClaimRequest;
import com.travel.insurance.claim.dto.ClaimListSummary;
import com.travel.insurance.claim.dto.ClaimResponse;
import com.travel.insurance.claim.dto.ClaimSearchCriteria;
import com.travel.insurance.claim.dto.ConvertInvoiceRequest;
import com.travel.insurance.claim.dto.CountryDiagnosisDistribution;
import com.travel.insurance.claim.dto.DiagnosisDistribution;
import com.travel.insurance.claim.dto.ConvertPreauthorizationRequest;
import com.travel.insurance.claim.dto.InsurerClaimDistribution;
import com.travel.insurance.claim.dto.ServiceProviderClaimDistribution;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.common.messaging.EventPublisher;
import com.travel.insurance.common.service.CurrencyConversionService;
import com.travel.insurance.common.util.AuthenticatedUser;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.icd11.dto.Icd11CodeResponse;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.insurer.dto.InsurerResponse;
import com.travel.insurance.invoice.Invoice;
import com.travel.insurance.invoice.InvoiceService;
import com.travel.insurance.invoice.dto.InvoiceItemRequest;
import com.travel.insurance.invoice.dto.InvoiceItemResponse;
import com.travel.insurance.invoice.dto.InvoiceRequest;
import com.travel.insurance.medicalservice.MedicalServiceService;
import com.travel.insurance.medicalservice.dto.MedicalServiceResponse;
import com.travel.insurance.invoice.dto.InvoiceResponse;
import com.travel.insurance.policy.Policy;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.preauthorization.Preauthorization;
import com.travel.insurance.preauthorization.PreauthorizationService;
import com.travel.insurance.preauthorization.PreauthorizationStatus;
import com.travel.insurance.preauthorization.dto.PreauthorizationItemResponse;
import com.travel.insurance.preauthorization.dto.PreauthorizationResponse;
import com.travel.insurance.procedure.ProcedureService;
import com.travel.insurance.procedure.dto.ProcedureResponse;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.serviceprovider.dto.ServiceProviderResponse;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.dto.VisitorResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClaimServiceImplTest {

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
    private org.springframework.context.ApplicationEventPublisher applicationEventPublisher;

    @Mock
    private PreauthorizationService preauthorizationService;

    private final ClaimMapper claimMapper = new ClaimMapper();

    private ClaimServiceImpl claimService;

    private UUID policyId;
    private UUID benefitId;
    private UUID visitorId;
    private UUID insurerId;
    private UUID invoiceId;
    private UUID documentId;
    private UUID diagnosisId1;
    private UUID diagnosisId2;
    private UUID procedureId1;

    private static final BigDecimal KES_TO_USD = new BigDecimal("0.0077");

    @Mock
    private com.travel.insurance.visitorbenefit.VisitorBenefitExpiryService visitorBenefitExpiryService;

    @BeforeEach
    void setUp() {
        claimService = new ClaimServiceImpl(
                claimRepository, claimMapper, policyService, benefitService,
                visitorService, insurerService, serviceProviderService, invoiceService,
                medicalServiceService, icd11CodeService, procedureService,
                currencyConversionService, eventPublisher, preauthorizationService, applicationEventPublisher, new ActorContext(), visitorBenefitExpiryService);
        policyId = UUID.randomUUID();
        benefitId = UUID.randomUUID();
        visitorId = UUID.randomUUID();
        insurerId = UUID.randomUUID();
        invoiceId = UUID.randomUUID();
        documentId = UUID.randomUUID();
        diagnosisId1 = UUID.randomUUID();
        diagnosisId2 = UUID.randomUUID();
        procedureId1 = UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(UUID organizationId, String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), organizationId, role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    private Policy policyCoveredBy(UUID insurerId) {
        Policy policy = new Policy();
        policy.setId(policyId);
        policy.setInsurerId(insurerId);
        return policy;
    }

    private ClaimRequest baseRequest() {
        return new ClaimRequest(
                policyId, benefitId, null, null, null,
                new BigDecimal("50000.00"), null, null,
                Set.of(diagnosisId1), Set.of(procedureId1), null, null, null);
    }

    private ClaimRequest fullRequest() {
        return new ClaimRequest(
                policyId, benefitId, null, null, visitorId,
                new BigDecimal("50000.00"), "Hospital stay",
                "Paracetamol 500mg twice daily",
                Set.of(diagnosisId1, diagnosisId2),
                Set.of(procedureId1),
                Set.of(invoiceId),
                Set.of(documentId), VisitType.INPATIENT);
    }

    private Visitor visitorOnPolicy() {
        Visitor visitor = new Visitor();
        visitor.setId(visitorId);
        visitor.setPolicyId(policyId);
        return visitor;
    }

    private VisitorResponse visitorResponse() {
        return new VisitorResponse(visitorId, policyId, insurerId, "Jane Traveler", "P1234567",
                null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, Instant.now(), Instant.now());
    }

    private InsurerResponse insurerResponse() {
        return new InsurerResponse(insurerId, policyId, "Jubilee Insurance", null, null, null, null,
                null, null, null, null, null, null, null, Instant.now(), Instant.now());
    }

    private InvoiceResponse invoiceResponse() {
        return new InvoiceResponse(invoiceId, null, "INV-2026-001", null, "KES",
                new BigDecimal("45000.00"), KES_TO_USD, "USD", new BigDecimal("346.50"),
                LocalDateTime.now(), null, Instant.now(), Instant.now());
    }

    private Invoice invoiceWithBaseTotal(String baseTotal) {
        Invoice invoice = new Invoice();
        invoice.setBaseTotalAmount(new BigDecimal(baseTotal));
        return invoice;
    }

    private Icd11CodeResponse icd11Response(UUID id) {
        return new Icd11CodeResponse(id, "B54", "Malaria", Instant.now(), Instant.now());
    }

    private ProcedureResponse procedureResponse(UUID id) {
        return new ProcedureResponse(id, "P-001", "Blood smear",
                "Malaria microscopy", UUID.randomUUID(), true, null, Instant.now(), Instant.now());
    }

    @Test
    void createSavesClaimWithAllReferenceFields() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(visitorService.getEntityById(visitorId)).thenReturn(visitorOnPolicy());
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(invoiceService.getEntityById(invoiceId)).thenReturn(invoiceWithBaseTotal("45000.00"));
        when(icd11CodeService.getEntityById(diagnosisId1)).thenReturn(null);
        when(icd11CodeService.getEntityById(diagnosisId2)).thenReturn(null);
        when(icd11CodeService.getById(diagnosisId1)).thenReturn(icd11Response(diagnosisId1));
        when(icd11CodeService.getById(diagnosisId2)).thenReturn(icd11Response(diagnosisId2));
        when(procedureService.getById(procedureId1)).thenReturn(procedureResponse(procedureId1));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(invoiceService.listByClaimId(any())).thenReturn(List.of(invoiceResponse()));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(insurerService.getById(insurerId)).thenReturn(insurerResponse());

        ClaimResponse response = claimService.create(fullRequest());

        assertThat(response.visitorId()).isEqualTo(visitorId);
        assertThat(response.insurerId()).isEqualTo(insurerId);
        assertThat(response.prescription()).isEqualTo("Paracetamol 500mg twice daily");
        assertThat(response.diagnoses()).extracting(Icd11CodeResponse::code).containsExactly("B54", "B54");
        assertThat(response.procedures()).extracting(ProcedureResponse::procedureCode).containsExactly("P-001");
        assertThat(response.documentIds()).containsExactly(documentId);
        assertThat(response.status()).isEqualTo(ClaimStatus.OPEN);
        assertThat(response.visitor().fullName()).isEqualTo("Jane Traveler");
        assertThat(response.insurer().name()).isEqualTo("Jubilee Insurance");
        assertThat(response.invoices()).extracting(InvoiceResponse::invoiceNumber)
                .containsExactly("INV-2026-001");
        assertThat(response.claimedAmount()).isEqualByComparingTo("50000.00");
        assertThat(response.currency()).isEqualTo("KES");
        assertThat(response.baseCurrency()).isEqualTo("USD");
        assertThat(response.claimedAmountBase()).isEqualByComparingTo("45000.00");
        assertThat(response.exchangeRate()).isEqualByComparingTo("0.0077");
        assertThat(response.fxRateDate()).isNotNull();
        verify(claimRepository).save(any(Claim.class));
    }

    @Test
    void createPersistsVisitTypeWhenProvided() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(icd11CodeService.getEntityById(diagnosisId1)).thenReturn(null);
        when(procedureService.getById(procedureId1)).thenReturn(procedureResponse(procedureId1));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(insurerService.getById(insurerId)).thenReturn(insurerResponse());
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        ClaimRequest request = new ClaimRequest(
                policyId, benefitId, null, null, null,
                new BigDecimal("50000.00"), null, null,
                Set.of(diagnosisId1), Set.of(procedureId1), null, null, VisitType.INPATIENT);

        ClaimResponse response = claimService.create(request);

        assertThat(response.visitType()).isEqualTo(VisitType.INPATIENT);
    }

    @Test
    void createDefaultsVisitTypeToOutpatientWhenOmitted() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(icd11CodeService.getEntityById(diagnosisId1)).thenReturn(null);
        when(procedureService.getById(procedureId1)).thenReturn(procedureResponse(procedureId1));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(insurerService.getById(insurerId)).thenReturn(insurerResponse());
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        ClaimResponse response = claimService.create(baseRequest());

        assertThat(response.visitType()).isEqualTo(VisitType.OUTPATIENT);
    }

    @Test
    void createConvertsRawClaimedAmountWhenNoInvoicesAttached() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(icd11CodeService.getEntityById(diagnosisId1)).thenReturn(null);
        when(procedureService.getById(procedureId1)).thenReturn(procedureResponse(procedureId1));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(insurerService.getById(insurerId)).thenReturn(insurerResponse());
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        ClaimResponse response = claimService.create(baseRequest());

        assertThat(response.claimedAmount()).isEqualByComparingTo("50000.00");
        assertThat(response.currency()).isEqualTo("KES");
        assertThat(response.baseCurrency()).isEqualTo("USD");
        assertThat(response.claimedAmountBase()).isEqualByComparingTo("385.00");
        assertThat(response.exchangeRate()).isEqualByComparingTo("0.0077");
        assertThat(response.fxRateDate()).isNotNull();
    }

    @Test
    void createRejectsEmptyDiagnosisIds() {
        ClaimRequest request = new ClaimRequest(
                policyId, benefitId, null, null, null,
                new BigDecimal("50000.00"), null, null,
                null, Set.of(procedureId1), null, null, null);

        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(procedureService.getById(procedureId1)).thenReturn(procedureResponse(procedureId1));

        assertThatThrownBy(() -> claimService.create(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("diagnosisIds");
        verify(claimRepository, never()).save(any());
    }

    @Test
    void createRejectsEmptyProcedureIds() {
        ClaimRequest request = new ClaimRequest(
                policyId, benefitId, null, null, null,
                new BigDecimal("50000.00"), null, null,
                Set.of(diagnosisId1), null, null, null, null);

        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(icd11CodeService.getEntityById(diagnosisId1)).thenReturn(null);

        assertThatThrownBy(() -> claimService.create(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("procedureIds");
        verify(claimRepository, never()).save(any());
    }

    @Test
    void createAutoPopulatesDiagnosisFromPreauthorization() {
        UUID preauthId = UUID.randomUUID();
        UUID icd11Id = UUID.randomUUID();
        ClaimRequest request = new ClaimRequest(
                policyId, benefitId, null, preauthId, null,
                new BigDecimal("50000.00"), null, null,
                null, Set.of(procedureId1), null, null, null);

        Preauthorization preauth = new Preauthorization();
        preauth.setId(preauthId);
        preauth.setIcd11CodeId(icd11Id);

        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(procedureService.getById(procedureId1)).thenReturn(procedureResponse(procedureId1));
        when(preauthorizationService.getEntityById(preauthId)).thenReturn(preauth);
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(insurerService.getById(insurerId)).thenReturn(insurerResponse());
        when(icd11CodeService.getById(icd11Id)).thenReturn(icd11Response(icd11Id));
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        ClaimResponse response = claimService.create(request);

        assertThat(response.diagnoses()).hasSize(1);
        assertThat(response.diagnoses().getFirst().id()).isEqualTo(icd11Id);
        verify(preauthorizationService).getEntityById(preauthId);
    }

    @Test
    void createRejectsVisitorNotOnClaimPolicy() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        Visitor visitorOnOtherPolicy = new Visitor();
        visitorOnOtherPolicy.setId(visitorId);
        visitorOnOtherPolicy.setPolicyId(UUID.randomUUID());
        when(visitorService.getEntityById(visitorId)).thenReturn(visitorOnOtherPolicy);

        assertThatThrownBy(() -> claimService.create(fullRequest()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Visitor does not belong to the claim's policy");
        verify(claimRepository, never()).save(any());
    }

    @Test
    void createRejectsDerivedInsurerThatDoesNotExist() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(false);

        assertThatThrownBy(() -> claimService.create(baseRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(claimRepository, never()).save(any());
    }

    @Test
    void createRejectsUnknownInvoice() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(visitorService.getEntityById(visitorId)).thenReturn(visitorOnPolicy());
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(invoiceService.getEntityById(invoiceId))
                .thenThrow(new ResourceNotFoundException("Invoice", invoiceId));
        when(icd11CodeService.getEntityById(diagnosisId1)).thenReturn(null);
        when(icd11CodeService.getEntityById(diagnosisId2)).thenReturn(null);
        when(procedureService.getById(procedureId1)).thenReturn(procedureResponse(procedureId1));

        assertThatThrownBy(() -> claimService.create(fullRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(claimRepository, never()).save(any());
    }

    @Test
    void createRejectsUnknownDiagnosis() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(icd11CodeService.getEntityById(diagnosisId1))
                .thenThrow(new ResourceNotFoundException("Icd11Code", diagnosisId1));

        assertThatThrownBy(() -> claimService.create(baseRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(claimRepository, never()).save(any());
    }

    @Test
    void createRejectsUnknownProcedure() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        when(icd11CodeService.getEntityById(diagnosisId1)).thenReturn(null);
        when(procedureService.getById(procedureId1))
                .thenThrow(new ResourceNotFoundException("Procedure", procedureId1));

        assertThatThrownBy(() -> claimService.create(baseRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(claimRepository, never()).save(any());
    }

    @Test
    void getByIdReturnsClaim() {
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(invoiceService.listByClaimId(id)).thenReturn(List.of());

        ClaimResponse response = claimService.getById(id);

        assertThat(response.id()).isEqualTo(id);
        assertThat(response.status()).isEqualTo(ClaimStatus.SUBMITTED);
    }

    @Test
    void listForExportEmitsOneRowPerClaimSummingInvoicesAndLooksEachReferenceUpOnce() {
        UUID providerId = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        UUID claimId = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(claimId);
        claim.setVisitorId(visitorId);
        claim.setBenefitId(benefitId);
        claim.setServiceProviderId(providerId);
        claim.setClaimedAmount(new BigDecimal("1000.00"));
        claim.setClaimedAmountBase(new BigDecimal("7.70"));
        claim.setExchangeRate(new BigDecimal("0.007700"));
        claim.setVisitType(VisitType.OUTPATIENT);
        claim.setDiagnosisIds(Set.of(diagnosisId1));
        Instant from = LocalDate.of(2026, 10, 1).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        Instant to = LocalDate.of(2026, 11, 1).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        when(claimRepository.findAllForExport(ClaimStatus.APPROVED, insurerId, from, to))
                .thenReturn(List.of(claim));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(serviceProviderService.getById(providerId)).thenReturn(new ServiceProviderResponse(providerId,
                "Aga Khan Hospital", null, null, null, null, null, null, null, Instant.now(), Instant.now()));
        when(benefitService.getById(benefitId)).thenReturn(
                new BenefitResponse(benefitId, "Outpatient", new BigDecimal("5000"), Instant.now(), Instant.now()));
        when(icd11CodeService.getById(diagnosisId1)).thenReturn(
                new Icd11CodeResponse(diagnosisId1, "1A00", "Cholera", Instant.now(), Instant.now()));
        when(medicalServiceService.getById(serviceId)).thenReturn(new MedicalServiceResponse(
                serviceId, "Consultation", UUID.randomUUID(), "General Medicine", Instant.now(), Instant.now()));
        InvoiceItemResponse item1 = new InvoiceItemResponse(UUID.randomUUID(), serviceId, "Consultation",
                "Consult", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("500"),
                new BigDecimal("3.85"), new BigDecimal("3.85"), LocalDate.of(2026, 10, 3));
        InvoiceItemResponse item2 = new InvoiceItemResponse(UUID.randomUUID(), serviceId, "Consultation",
                "Follow-up", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("500"),
                new BigDecimal("3.85"), new BigDecimal("3.85"), LocalDate.of(2026, 10, 4));
        InvoiceResponse invoice1 = new InvoiceResponse(invoiceId, claimId,
                "INV-1", LocalDate.of(2026, 10, 5), "KES", new BigDecimal("1000.00"), new BigDecimal("0.0077"),
                "USD", new BigDecimal("7.70"), LocalDateTime.now(), List.of(item1, item2),
                Instant.now(), Instant.now());
        InvoiceResponse invoice2 = new InvoiceResponse(UUID.randomUUID(), claimId,
                "INV-2", LocalDate.of(2026, 10, 6), "KES", new BigDecimal("250.50"), new BigDecimal("0.0077"),
                "USD", new BigDecimal("1.93"), LocalDateTime.now(), List.of(), Instant.now(), Instant.now());
        when(invoiceService.listByClaimId(claimId)).thenReturn(List.of(invoice1, invoice2));

        List<ClaimExportRow> rows = claimService.listForExport(
                ClaimStatus.APPROVED, insurerId, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31));

        assertThat(rows).hasSize(1);
        ClaimExportRow row = rows.get(0);
        assertThat(row.serviceProviderName()).isEqualTo("Aga Khan Hospital");
        assertThat(row.serviceProviderId()).isEqualTo(providerId);
        assertThat(row.benefitName()).isEqualTo("Outpatient");
        assertThat(row.passportNumber()).isEqualTo("P1234567");
        assertThat(row.visitType()).isEqualTo(VisitType.OUTPATIENT);
        assertThat(row.status()).isNotNull();
        assertThat(row.diagnosisCodes()).isEqualTo("1A00");
        assertThat(row.diagnosisDescriptions()).isEqualTo("Cholera");
        assertThat(row.visitDate()).isEqualTo(LocalDate.of(2026, 10, 3));
        assertThat(row.claimedAmount()).isEqualByComparingTo("1000.00");
        assertThat(row.invoiceNumber()).isEqualTo("INV-1; INV-2");
        assertThat(row.invoiceAmount()).isEqualByComparingTo("1250.50");
        assertThat(row.serviceName()).isEqualTo("Consultation");
        assertThat(row.departmentName()).isEqualTo("General Medicine");
        assertThat(row.claimedAmountBase()).isEqualByComparingTo("7.70");
        assertThat(row.exchangeRate()).isEqualByComparingTo("0.007700");
        verify(visitorService, org.mockito.Mockito.times(1)).getById(visitorId);
        verify(medicalServiceService, org.mockito.Mockito.times(1)).getById(serviceId);
    }

    @Test
    void listForExportEmitsOneRowWithBlankInvoiceColumnsWhenClaimHasNoInvoice() {
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(UUID.randomUUID());
        claim.setVisitorId(null);
        claim.setBenefitId(benefitId);
        claim.setServiceProviderId(null);
        claim.setDiagnosisIds(Set.of());
        when(claimRepository.findAllForExport(null, null, null, null)).thenReturn(List.of(claim));
        when(benefitService.getById(benefitId)).thenReturn(
                new BenefitResponse(benefitId, "Outpatient", new BigDecimal("5000"), Instant.now(), Instant.now()));
        when(invoiceService.listByClaimId(claim.getId())).thenReturn(List.of());

        List<ClaimExportRow> rows = claimService.listForExport(null, null, null, null);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).serviceProviderName()).isNull();
        assertThat(rows.get(0).serviceProviderId()).isNull();
        assertThat(rows.get(0).passportNumber()).isNull();
        assertThat(rows.get(0).invoiceNumber()).isNull();
        assertThat(rows.get(0).serviceName()).isNull();
        assertThat(rows.get(0).visitDate()).isNull();
        assertThat(rows.get(0).benefitName()).isEqualTo("Outpatient");
    }

    @Test
    void listByVisitorReturnsClaimsForThatVisitor() {
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(UUID.randomUUID());
        claim.setVisitorId(visitorId);
        when(claimRepository.findAllByVisitorId(visitorId)).thenReturn(List.of(claim));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        List<ClaimResponse> responses = claimService.listByVisitor(visitorId);

        assertThat(responses).hasSize(1);
        assertThat(responses.getFirst().visitorId()).isEqualTo(visitorId);
    }

    @Test
    void listScopesToServiceProviderForProviderUserViaOrganizationId() {
        UUID organizationId = UUID.randomUUID();
        UUID serviceProviderId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(serviceProviderId));
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(UUID.randomUUID());
        Pageable pageable = PageRequest.of(0, 10);
        when(claimRepository.findAllByServiceProviderId(serviceProviderId, pageable))
                .thenReturn(new PageImpl<>(List.of(claim)));
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        Page<ClaimResponse> result = claimService.list(pageable);

        assertThat(result.getContent()).hasSize(1);
        verify(claimRepository).findAllByServiceProviderId(serviceProviderId, pageable);
        verify(claimRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void listScopesToInsurerForInsurerUserViaOrganizationId() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(insurerId));
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(UUID.randomUUID());
        claim.setInsurerId(insurerId);
        Pageable pageable = PageRequest.of(0, 10);
        when(claimRepository.findAllByInsurerId(insurerId, pageable)).thenReturn(new PageImpl<>(List.of(claim)));
        when(insurerService.getById(insurerId)).thenReturn(insurerResponse());
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        Page<ClaimResponse> result = claimService.list(pageable);

        assertThat(result.getContent()).hasSize(1);
        verify(claimRepository).findAllByInsurerId(insurerId, pageable);
        verify(claimRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void listReturnsEmptyForInsurerUserWithoutInsurer() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.empty());
        Pageable pageable = PageRequest.of(0, 10);

        Page<ClaimResponse> result = claimService.list(pageable);

        assertThat(result.getContent()).isEmpty();
        verify(claimRepository, never()).findAll(any(Pageable.class));
        verify(claimRepository, never()).findAllByInsurerId(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchQueriesBySpecificationForAdmin() {
        authenticateAs(null, "ADMIN");
        Pageable pageable = PageRequest.of(0, 10);
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(UUID.randomUUID());
        when(claimRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(new PageImpl<>(List.of(claim)));
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        Page<ClaimResponse> result = claimService.search(ClaimSearchCriteria.none(), pageable);

        assertThat(result.getContent()).extracting(ClaimResponse::id).containsExactly(claim.getId());
        verify(claimRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void searchReturnsEmptyForProviderUserWithoutServiceProvider() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.empty());

        Page<ClaimResponse> result = claimService.search(ClaimSearchCriteria.none(), PageRequest.of(0, 10));

        assertThat(result.getContent()).isEmpty();
        verifyNoInteractions(claimRepository);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchResolvesFreeTextThroughOwningServices() {
        authenticateAs(null, "ADMIN");
        Pageable pageable = PageRequest.of(0, 10);
        when(invoiceService.findClaimIdsByInvoiceNumber("A123")).thenReturn(List.of());
        when(visitorService.findIdByPassportNumber("A123")).thenReturn(Optional.of(visitorId));
        when(icd11CodeService.search(eq("A123"), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        when(claimRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(new PageImpl<>(List.of()));

        claimService.search(new ClaimSearchCriteria(null, "  A123 ", null, null, null, null, null, null,
                null, null, null, null, null, null), pageable);

        verify(invoiceService).findClaimIdsByInvoiceNumber("A123");
        verify(visitorService).findIdByPassportNumber("A123");
        verify(icd11CodeService).search(eq("A123"), any(Pageable.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void summaryCountsEveryStatusAndKpis() {
        authenticateAs(null, "ADMIN");
        Map<ClaimStatus, Long> counts = new EnumMap<>(ClaimStatus.class);
        counts.put(ClaimStatus.SUBMITTED, 2L);
        counts.put(ClaimStatus.UNDER_REVIEW, 1L);
        counts.put(ClaimStatus.PAID, 4L);
        when(claimRepository.countByStatus(any(Specification.class))).thenReturn(counts);
        when(claimRepository.sumClaimedAmountBase(any(Specification.class))).thenReturn(new BigDecimal("812.40"));
        when(claimRepository.count(any(Specification.class))).thenReturn(1L, 5L);

        ClaimListSummary summary = claimService.summary(new ClaimSearchCriteria(ClaimStatus.PAID, null, null, null,
                null, null, null, null, null, null, null, null, null, null));

        assertThat(summary.total()).isEqualTo(7);
        assertThat(summary.countsByStatus()).containsOnlyKeys(ClaimStatus.values());
        assertThat(summary.countsByStatus().get(ClaimStatus.APPROVED)).isZero();
        assertThat(summary.countsByStatus().get(ClaimStatus.PAID)).isEqualTo(4);
        assertThat(summary.awaitingDecision()).isEqualTo(3);
        assertThat(summary.totalValueBase()).isEqualByComparingTo("812.40");
        assertThat(summary.needsAttention()).isEqualTo(1);
        assertThat(summary.notSentToMinet()).isEqualTo(5);
    }

    @Test
    @SuppressWarnings("unchecked")
    void summarySkipsAggregatesWhenNothingMatches() {
        authenticateAs(null, "ADMIN");
        when(claimRepository.countByStatus(any(Specification.class))).thenReturn(Map.of());

        ClaimListSummary summary = claimService.summary(ClaimSearchCriteria.none());

        assertThat(summary.total()).isZero();
        assertThat(summary.totalValueBase()).isEqualByComparingTo("0");
        verify(claimRepository, never()).sumClaimedAmountBase(any());
        verify(claimRepository, never()).count(any(Specification.class));
    }

    @Test
    void summaryIsEmptyForInsurerUserWithoutInsurer() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.empty());

        ClaimListSummary summary = claimService.summary(ClaimSearchCriteria.none());

        assertThat(summary.total()).isZero();
        assertThat(summary.countsByStatus()).containsOnlyKeys(ClaimStatus.values());
        verifyNoInteractions(claimRepository);
    }

    @Test
    void listReturnsAllClaimsForAdmin() {
        authenticateAs(null, "ADMIN");
        Pageable pageable = PageRequest.of(0, 10);
        when(claimRepository.findAll(pageable)).thenReturn(new PageImpl<>(List.of()));

        claimService.list(pageable);

        verify(claimRepository).findAll(pageable);
        verify(claimRepository, never()).findAllByInsurerId(any(), any());
    }

    @Test
    void getByIdReturnsOwnClaimForInsurerUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(insurerId));
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setInsurerId(insurerId);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(insurerService.getById(insurerId)).thenReturn(insurerResponse());
        when(invoiceService.listByClaimId(id)).thenReturn(List.of());

        assertThat(claimService.getById(id).id()).isEqualTo(id);
    }

    @Test
    void getByIdRejectsOtherInsurersClaimForInsurerUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(UUID.randomUUID()));
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setInsurerId(insurerId);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));

        assertThatThrownBy(() -> claimService.getById(id))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void getByIdReturnsOwnClaimForProviderUser() {
        UUID organizationId = UUID.randomUUID();
        UUID serviceProviderId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(serviceProviderId));
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setServiceProviderId(serviceProviderId);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(invoiceService.listByClaimId(id)).thenReturn(List.of());

        assertThat(claimService.getById(id).id()).isEqualTo(id);
    }

    @Test
    void getByIdRejectsOtherProvidersClaimForProviderUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(UUID.randomUUID()));
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setServiceProviderId(UUID.randomUUID());
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));

        assertThatThrownBy(() -> claimService.getById(id))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void listByVisitorPagedReturnsOnlyThatVisitorsClaims() {
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(UUID.randomUUID());
        claim.setVisitorId(visitorId);
        Pageable pageable = PageRequest.of(0, 10);
        when(claimRepository.findAllByVisitorId(visitorId, pageable)).thenReturn(new PageImpl<>(List.of(claim)));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(invoiceService.listByClaimId(any())).thenReturn(List.of());

        Page<ClaimResponse> result = claimService.listByVisitor(visitorId, pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().visitorId()).isEqualTo(visitorId);
        verify(claimRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void getByIdThrowsWhenUnknown() {
        UUID id = UUID.randomUUID();
        when(claimRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> claimService.getById(id))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void decideApprovesWithinClaimedAmount() {
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setStatus(ClaimStatus.UNDER_REVIEW);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(invoiceService.listByClaimId(id)).thenReturn(List.of());

        ClaimResponse response = claimService.decide(id,
                new ClaimDecisionRequest(ClaimStatus.APPROVED, new BigDecimal("40000.00"), "Approved"));

        assertThat(response.status()).isEqualTo(ClaimStatus.APPROVED);
        assertThat(response.approvedAmount()).isEqualByComparingTo("40000.00");
        verify(eventPublisher).publish(any(), any());
    }

    @Test
    void decideRejectsAmountAboveClaimed() {
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setStatus(ClaimStatus.UNDER_REVIEW);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));

        assertThatThrownBy(() -> claimService.decide(id,
                new ClaimDecisionRequest(ClaimStatus.APPROVED, new BigDecimal("60000.00"), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Approved amount cannot exceed claimed amount");
        verify(eventPublisher, never()).publish(any(), any());
    }

    @Test
    void deleteRemovesClaim() {
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));

        claimService.delete(id);

        verify(claimRepository).delete(claim);
    }

    @Test
    void attachInvoiceAttachesToOpenClaimAndReturnsPopulatedInvoices() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(claimId);
        claim.setStatus(ClaimStatus.OPEN);

        when(claimRepository.findById(claimId)).thenReturn(Optional.of(claim));
        when(invoiceService.getEntityById(invoiceId)).thenReturn(invoiceWithBaseTotal("45000.00"));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(invoiceService.listByClaimId(claimId)).thenReturn(List.of(invoiceResponse()));

        ClaimResponse response = claimService.attachInvoice(claimId, new AttachInvoiceRequest(invoiceId));

        assertThat(response.id()).isEqualTo(claimId);
        assertThat(response.status()).isEqualTo(ClaimStatus.SUBMITTED);
        assertThat(response.invoices()).extracting(InvoiceResponse::invoiceNumber)
                .containsExactly("INV-2026-001");
        assertThat(response.claimedAmountBase()).isEqualByComparingTo("45000.00");
        verify(claimRepository).save(claim);
        verify(invoiceService).attachToClaim(invoiceId, claimId);
    }

    @Test
    void attachInvoiceAggregatesBaseAmountsAcrossAllInvoices() {
        UUID claimId = UUID.randomUUID();
        UUID secondInvoiceId = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(claimId);
        claim.setStatus(ClaimStatus.OPEN);
        claim.getInvoiceIds().add(secondInvoiceId);

        when(claimRepository.findById(claimId)).thenReturn(Optional.of(claim));
        when(invoiceService.getEntityById(invoiceId)).thenReturn(invoiceWithBaseTotal("100.00"));
        when(invoiceService.getEntityById(secondInvoiceId)).thenReturn(invoiceWithBaseTotal("250.00"));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(invoiceService.listByClaimId(claimId)).thenReturn(List.of(invoiceResponse()));

        ClaimResponse response = claimService.attachInvoice(claimId, new AttachInvoiceRequest(invoiceId));

        assertThat(response.claimedAmountBase()).isEqualByComparingTo("350.00");
        verify(invoiceService).attachToClaim(invoiceId, claimId);
    }

    private Claim editableClaim(UUID id, ClaimStatus status) {
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setStatus(status);
        return claim;
    }

    private Claim minetClaim(UUID id, ClaimStatus status) {
        Claim claim = editableClaim(id, status);
        claim.setSource(RecordSource.MINET);
        return claim;
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"CONTACT_CENTER", "PROVIDER_USER", "INSURER_USER"})
    void minetClaimsAreReadOnlyForNonAdmins(String role) {
        UUID id = UUID.randomUUID();
        authenticateAs(UUID.randomUUID(), role);
        when(claimRepository.findById(id)).thenReturn(Optional.of(minetClaim(id, ClaimStatus.OPEN)));
        org.mockito.Mockito.lenient().when(serviceProviderService.findIdByOrganizationId(any())).thenReturn(Optional.empty());

        org.assertj.core.api.ThrowableAssert.ThrowingCallable[] writes = {
                () -> claimService.update(id, updateRequest()),
                () -> claimService.decide(id, new ClaimDecisionRequest(ClaimStatus.REJECTED, null, "no")),
                () -> claimService.markPaid(id),
                () -> claimService.delete(id),
                () -> claimService.attachInvoice(id, new AttachInvoiceRequest(UUID.randomUUID())),
                () -> claimService.onInvoiceChanged(new InvoiceChangedEvent(id))};
        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable write : writes) {
            assertThatThrownBy(write).isInstanceOfAny(IllegalStateException.class,
                            org.springframework.security.access.AccessDeniedException.class);
        }
        verify(claimRepository, never()).save(any());
        verify(claimRepository, never()).delete(any(Claim.class));
    }

    @Test
    void minetClaimReadOnlyMessageIsReportedAsAConflict() {
        UUID id = UUID.randomUUID();
        authenticateAs(UUID.randomUUID(), "CONTACT_CENTER");
        when(claimRepository.findById(id)).thenReturn(Optional.of(minetClaim(id, ClaimStatus.OPEN)));

        assertThatThrownBy(() -> claimService.delete(id))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("created in Minet and is read-only");
    }

    @Test
    void adminAndSystemCodeMayStillChangeMinetClaims() {
        UUID id = UUID.randomUUID();
        Claim claim = minetClaim(id, ClaimStatus.OPEN);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));

        claimService.delete(id);
        authenticateAs(UUID.randomUUID(), "ADMIN");
        claimService.delete(id);

        verify(claimRepository, org.mockito.Mockito.times(2)).delete(claim);
    }

    private ClaimUpdateRequest updateRequest() {
        return new ClaimUpdateRequest("Corrected notes", "Amoxicillin 500mg",
                Set.of(diagnosisId2), Set.of(procedureId1), VisitType.INPATIENT, null);
    }

    @ParameterizedTest
    @EnumSource(value = ClaimStatus.class, names = {"OPEN", "AWAITING_MORE_INFORMATION", "SUBMITTED"})
    void updateReplacesClinicalDetailsWhileEditable(ClaimStatus status) {
        UUID id = UUID.randomUUID();
        Claim claim = editableClaim(id, status);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(icd11CodeService.getEntityById(diagnosisId2)).thenReturn(null);
        when(procedureService.getById(procedureId1)).thenReturn(procedureResponse(procedureId1));
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClaimResponse response = claimService.update(id, updateRequest());

        assertThat(claim.getDescription()).isEqualTo("Corrected notes");
        assertThat(claim.getPrescription()).isEqualTo("Amoxicillin 500mg");
        assertThat(claim.getDiagnosisIds()).containsExactly(diagnosisId2);
        assertThat(claim.getProcedureIds()).containsExactly(procedureId1);
        assertThat(claim.getVisitType()).isEqualTo(VisitType.INPATIENT);
        assertThat(response.claimedAmount()).isEqualByComparingTo("50000.00");
        assertThat(response.status()).isEqualTo(status);
    }

    @ParameterizedTest
    @EnumSource(value = ClaimStatus.class, names = {"UNDER_REVIEW", "APPROVED", "REJECTED", "PAID", "CLOSED"})
    void updateRejectsLockedClaim(ClaimStatus status) {
        UUID id = UUID.randomUUID();
        when(claimRepository.findById(id)).thenReturn(Optional.of(editableClaim(id, status)));

        assertThatThrownBy(() -> claimService.update(id, updateRequest()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(status.name());
        verify(claimRepository, never()).save(any());
    }

    @Test
    void updateRequiresAtLeastOneDiagnosis() {
        UUID id = UUID.randomUUID();
        when(claimRepository.findById(id)).thenReturn(Optional.of(editableClaim(id, ClaimStatus.OPEN)));

        assertThatThrownBy(() -> claimService.update(id,
                new ClaimUpdateRequest(null, null, Set.of(), null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(claimRepository, never()).save(any());
    }

    @Test
    void updateRejectsProviderEditingAnotherProvidersClaim() {
        UUID id = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.OPEN);
        claim.setServiceProviderId(UUID.randomUUID());
        authenticateAs(orgId, "PROVIDER_USER");
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(serviceProviderService.findIdByOrganizationId(orgId)).thenReturn(Optional.of(UUID.randomUUID()));

        assertThatThrownBy(() -> claimService.update(id, updateRequest()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(claimRepository, never()).save(any());
    }

    private ClaimUpdateRequest moveTo(UUID providerId) {
        return new ClaimUpdateRequest(null, null, Set.of(diagnosisId1), Set.of(), null, providerId);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"ADMIN", "CONTACT_CENTER"})
    void updateLetsAdminAndContactCentreChangeProvider(String role) {
        UUID id = UUID.randomUUID();
        UUID newProviderId = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.SUBMITTED);
        claim.setServiceProviderId(UUID.randomUUID());
        authenticateAs(null, role);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(serviceProviderService.exists(newProviderId)).thenReturn(true);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        claimService.update(id, moveTo(newProviderId));

        assertThat(claim.getServiceProviderId()).isEqualTo(newProviderId);
        verify(preauthorizationService, never()).reassignServiceProvider(any(), any());
    }

    @Test
    void changingProviderAlsoMovesTheLinkedPreauthorization() {
        UUID id = UUID.randomUUID();
        UUID newProviderId = UUID.randomUUID();
        UUID linkedPreauthId = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.OPEN);
        claim.setServiceProviderId(UUID.randomUUID());
        claim.setPreauthorizationId(linkedPreauthId);
        authenticateAs(null, "ADMIN");
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(serviceProviderService.exists(newProviderId)).thenReturn(true);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        claimService.update(id, moveTo(newProviderId));

        verify(preauthorizationService).reassignServiceProvider(linkedPreauthId, newProviderId);
    }

    @Test
    void unchangedProviderLeavesLinkedPreauthorizationAlone() {
        UUID id = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.OPEN);
        claim.setServiceProviderId(providerId);
        claim.setPreauthorizationId(UUID.randomUUID());
        authenticateAs(null, "ADMIN");
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        claimService.update(id, moveTo(providerId));

        verify(preauthorizationService, never()).reassignServiceProvider(any(), any());
    }

    @Test
    void updateRejectsProviderUserChangingProvider() {
        UUID id = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID ownProviderId = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.OPEN);
        claim.setServiceProviderId(ownProviderId);
        authenticateAs(orgId, "PROVIDER_USER");
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(serviceProviderService.findIdByOrganizationId(orgId)).thenReturn(Optional.of(ownProviderId));

        assertThatThrownBy(() -> claimService.update(id, moveTo(UUID.randomUUID())))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(claim.getServiceProviderId()).isEqualTo(ownProviderId);
        verify(claimRepository, never()).save(any());
    }

    @Test
    void updateKeepsProviderWhenProviderUserResendsTheirOwn() {
        UUID id = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID ownProviderId = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.OPEN);
        claim.setServiceProviderId(ownProviderId);
        authenticateAs(orgId, "PROVIDER_USER");
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(serviceProviderService.findIdByOrganizationId(orgId)).thenReturn(Optional.of(ownProviderId));
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        claimService.update(id, moveTo(ownProviderId));

        assertThat(claim.getServiceProviderId()).isEqualTo(ownProviderId);
    }

    @Test
    void updateRejectsUnknownProvider() {
        UUID id = UUID.randomUUID();
        UUID unknownProviderId = UUID.randomUUID();
        authenticateAs(null, "ADMIN");
        when(claimRepository.findById(id)).thenReturn(Optional.of(editableClaim(id, ClaimStatus.OPEN)));
        when(serviceProviderService.exists(unknownProviderId)).thenReturn(false);

        assertThatThrownBy(() -> claimService.update(id, moveTo(unknownProviderId)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(claimRepository, never()).save(any());
    }

    private InvoiceResponse invoiceOf(String currency, String total, String baseTotal) {
        return new InvoiceResponse(UUID.randomUUID(), null, "INV-" + total, null, currency,
                new BigDecimal(total), KES_TO_USD, "USD", new BigDecimal(baseTotal),
                LocalDateTime.now(), null, Instant.now(), Instant.now());
    }

    @Test
    void invoiceChangeSetsClaimedAmountToSumOfInvoices() {
        UUID id = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.AWAITING_MORE_INFORMATION);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(invoiceService.listByClaimId(id)).thenReturn(List.of(
                invoiceOf("KES", "30000.00", "231.00"),
                invoiceOf("KES", "12500.00", "96.25")));

        claimService.onInvoiceChanged(new InvoiceChangedEvent(id));

        assertThat(claim.getClaimedAmount()).isEqualByComparingTo("42500.00");
        assertThat(claim.getClaimedAmountBase()).isEqualByComparingTo("327.25");
        verify(claimRepository).save(claim);
    }

    @Test
    void invoiceChangeConvertsInvoicesInAnotherCurrencyViaBase() {
        UUID id = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.OPEN);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(invoiceService.listByClaimId(id)).thenReturn(List.of(
                invoiceOf("KES", "10000.00", "77.00"),
                invoiceOf("USD", "77.00", "77.00")));

        claimService.onInvoiceChanged(new InvoiceChangedEvent(id));

        assertThat(claim.getClaimedAmount()).isEqualByComparingTo("20000.00");
        assertThat(claim.getClaimedAmountBase()).isEqualByComparingTo("154.00");
    }

    @Test
    void invoiceChangeKeepsAmountWhenClaimHasNoInvoicesLeft() {
        UUID id = UUID.randomUUID();
        Claim claim = editableClaim(id, ClaimStatus.OPEN);
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(invoiceService.listByClaimId(id)).thenReturn(List.of());

        claimService.onInvoiceChanged(new InvoiceChangedEvent(id));

        assertThat(claim.getClaimedAmount()).isEqualByComparingTo("50000.00");
    }

    @Test
    void invoiceChangeOnLockedClaimIsRejected() {
        UUID id = UUID.randomUUID();
        when(claimRepository.findById(id)).thenReturn(Optional.of(editableClaim(id, ClaimStatus.UNDER_REVIEW)));

        assertThatThrownBy(() -> claimService.onInvoiceChanged(new InvoiceChangedEvent(id)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("UNDER_REVIEW");
        verify(claimRepository, never()).save(any());
    }

    @Test
    void attachInvoiceRejectsUnderReviewClaim() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(claimId);
        claim.setStatus(ClaimStatus.UNDER_REVIEW);

        when(claimRepository.findById(claimId)).thenReturn(Optional.of(claim));

        assertThatThrownBy(() -> claimService.attachInvoice(claimId, new AttachInvoiceRequest(invoiceId)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Claim is not open for attaching invoices: UNDER_REVIEW");
        verify(claimRepository, never()).save(any());
    }

    @Test
    void attachInvoiceThrowsConflictWhenClaimIsNotOpen() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(claimId);
        claim.setStatus(ClaimStatus.APPROVED);

        when(claimRepository.findById(claimId)).thenReturn(Optional.of(claim));

        assertThatThrownBy(() -> claimService.attachInvoice(claimId, new AttachInvoiceRequest(invoiceId)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Claim is not open for attaching invoices: APPROVED");
        verify(claimRepository, never()).save(any());
    }

    @Test
    void attachInvoiceThrowsNotFoundWhenClaimDoesNotExist() {
        UUID claimId = UUID.randomUUID();
        when(claimRepository.findById(claimId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> claimService.attachInvoice(claimId, new AttachInvoiceRequest(invoiceId)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(claimRepository, never()).save(any());
    }

    @Test
    void attachInvoiceThrowsNotFoundWhenInvoiceDoesNotExist() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(claimId);
        claim.setStatus(ClaimStatus.OPEN);

        when(claimRepository.findById(claimId)).thenReturn(Optional.of(claim));
        when(invoiceService.getEntityById(invoiceId))
                .thenThrow(new ResourceNotFoundException("Invoice", invoiceId));

        assertThatThrownBy(() -> claimService.attachInvoice(claimId, new AttachInvoiceRequest(invoiceId)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(claimRepository, never()).save(any());
    }

    private PreauthorizationResponse preauthResponse(PreauthorizationStatus status, Boolean converted,
                                                     List<PreauthorizationItemResponse> items) {
        return preauthResponse(status, converted, items, VisitType.OUTPATIENT);
    }

    private PreauthorizationResponse preauthResponse(PreauthorizationStatus status, Boolean converted,
                                                     List<PreauthorizationItemResponse> items, VisitType visitType) {
        return new PreauthorizationResponse(preauthId, policyId, insurerId, visitorId, "Jane Traveler", "A1234567",
                diagnosisId1, "B54", "Malaria", benefitId, "Inpatient", serviceProviderId, "City Hospital",
                medicalServiceId, "Ward admission", new BigDecimal("60000.00"), new BigDecimal("50000.00"),
                "Admission for malaria", null, status, Instant.now(), Instant.now(), null, null,
                items, converted, visitType, null, null, null, null, List.of(), null, null);
    }

    private final UUID preauthId = UUID.randomUUID();
    private final UUID serviceProviderId = UUID.randomUUID();
    private final UUID medicalServiceId = UUID.randomUUID();

    private InvoiceItemRequest invoiceLine(UUID serviceId, String amount) {
        return new InvoiceItemRequest(serviceId, "Ward bed", new BigDecimal("2"),
                new BigDecimal(amount).divide(new BigDecimal("2")), new BigDecimal(amount), LocalDate.of(2026, 10, 1));
    }

    private ConvertInvoiceRequest convertInvoice(String invoiceNumber, InvoiceItemRequest... lines) {
        return new ConvertInvoiceRequest(invoiceNumber, LocalDate.of(2026, 10, 2), List.of(lines));
    }

    private ConvertPreauthorizationRequest convertRequest(String invoiceNumber, InvoiceItemRequest... lines) {
        return new ConvertPreauthorizationRequest(List.of(convertInvoice(invoiceNumber, lines)), null);
    }

    @Test
    void createFromPreauthorizationRaisesOneInvoicePerRequestedInvoice() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, false, List.of()));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        claimService.createFromPreauthorization(preauthId, new ConvertPreauthorizationRequest(List.of(
                convertInvoice("INV-90", invoiceLine(null, "20000.00"), invoiceLine(null, "5000.00")),
                new ConvertInvoiceRequest(" INV-91 ", LocalDate.of(2026, 10, 5),
                        List.of(invoiceLine(null, "25000.00")))), null));

        ArgumentCaptor<Claim> claimCaptor = ArgumentCaptor.forClass(Claim.class);
        verify(claimRepository).save(claimCaptor.capture());
        assertThat(claimCaptor.getValue().getClaimedAmount()).isEqualByComparingTo("50000.00");

        ArgumentCaptor<InvoiceRequest> invoiceCaptor = ArgumentCaptor.forClass(InvoiceRequest.class);
        verify(invoiceService, times(2)).create(invoiceCaptor.capture());
        List<InvoiceRequest> invoices = invoiceCaptor.getAllValues();
        assertThat(invoices).extracting(InvoiceRequest::invoiceNumber).containsExactly("INV-90", "INV-91");
        assertThat(invoices.get(0).totalAmount()).isEqualByComparingTo("25000.00");
        assertThat(invoices.get(0).invoiceItems()).hasSize(2);
        assertThat(invoices.get(1).totalAmount()).isEqualByComparingTo("25000.00");
        assertThat(invoices.get(1).issueDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(invoices).allSatisfy(invoice -> {
            assertThat(invoice.currency()).isEqualTo("KES");
            assertThat(invoice.invoiceItems()).extracting(InvoiceItemRequest::medicalServiceId)
                    .containsOnly(medicalServiceId);
        });
        verify(preauthorizationService).markPreAuthorizationConvertedToClaim(preauthId);
    }

    @Test
    void createFromPreauthorizationRejectsCombinedInvoiceTotalAboveApprovedAmount() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, false, List.of()));

        assertThatThrownBy(() -> claimService.createFromPreauthorization(preauthId,
                new ConvertPreauthorizationRequest(List.of(
                        convertInvoice("INV-92", invoiceLine(null, "30000.00")),
                        convertInvoice("INV-93", invoiceLine(null, "20000.02"))), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceeds the pre-authorized amount");
        verify(claimRepository, never()).save(any());
        verify(invoiceService, never()).create(any());
    }

    @Test
    void createFromPreauthorizationRejectsDuplicateInvoiceNumbers() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, false, List.of()));

        assertThatThrownBy(() -> claimService.createFromPreauthorization(preauthId,
                new ConvertPreauthorizationRequest(List.of(
                        convertInvoice("INV-94", invoiceLine(null, "100.00")),
                        convertInvoice(" inv-94 ", invoiceLine(null, "100.00"))), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate invoice number");
        verify(claimRepository, never()).save(any());
        verify(invoiceService, never()).create(any());
    }

    @Test
    void createFromPreauthorizationDefaultsVisitTypeToOutpatientWhenNeitherSet() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, false, List.of(), null));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        claimService.createFromPreauthorization(preauthId,
                new ConvertPreauthorizationRequest(List.of(new ConvertInvoiceRequest("INV-78",
                        LocalDate.of(2026, 10, 2), List.of(invoiceLine(null, "1000.00")))), null));

        ArgumentCaptor<Claim> claimCaptor = ArgumentCaptor.forClass(Claim.class);
        verify(claimRepository).save(claimCaptor.capture());
        assertThat(claimCaptor.getValue().getVisitType()).isEqualTo(VisitType.OUTPATIENT);
    }

    @Test
    void createFromPreauthorizationUsesRequestedVisitTypeOverPreauths() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, false, List.of()));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClaimResponse response = claimService.createFromPreauthorization(preauthId,
                new ConvertPreauthorizationRequest(List.of(new ConvertInvoiceRequest("INV-81", null,
                        List.of(invoiceLine(null, "1000.00")))), VisitType.OUTPATIENT));

        ArgumentCaptor<Claim> claimCaptor = ArgumentCaptor.forClass(Claim.class);
        verify(claimRepository).save(claimCaptor.capture());
        assertThat(claimCaptor.getValue().getVisitType()).isEqualTo(VisitType.OUTPATIENT);
        assertThat(response.visitType()).isEqualTo(VisitType.OUTPATIENT);
    }

    @Test
    void createFromPreauthorizationCopiesPreauthAndInvoicesRequestedLines() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.DISCHARGE_APPROVED, false, List.of(), VisitType.INPATIENT));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        UUID otherServiceId = UUID.randomUUID();

        ClaimResponse response = claimService.createFromPreauthorization(preauthId, convertRequest(" INV-77 ",
                invoiceLine(null, "30000.00"), invoiceLine(otherServiceId, "15000.00")));

        ArgumentCaptor<Claim> claimCaptor = ArgumentCaptor.forClass(Claim.class);
        verify(claimRepository).save(claimCaptor.capture());
        Claim saved = claimCaptor.getValue();
        assertThat(saved.getPolicyId()).isEqualTo(policyId);
        assertThat(saved.getInsurerId()).isEqualTo(insurerId);
        assertThat(saved.getVisitorId()).isEqualTo(visitorId);
        assertThat(saved.getBenefitId()).isEqualTo(benefitId);
        assertThat(saved.getServiceProviderId()).isEqualTo(serviceProviderId);
        assertThat(saved.getPreauthorizationId()).isEqualTo(preauthId);
        assertThat(saved.getClaimedAmount()).isEqualByComparingTo("45000.00");
        assertThat(saved.getDescription()).isEqualTo("Admission for malaria");
        assertThat(saved.getVisitType()).isEqualTo(VisitType.INPATIENT);
        assertThat(saved.getDiagnosisIds()).containsExactly(diagnosisId1);
        assertThat(saved.getProcedureIds()).isEmpty();
        assertThat(saved.getStatus()).isEqualTo(ClaimStatus.OPEN);
        assertThat(response.preauthorizationId()).isEqualTo(preauthId);

        ArgumentCaptor<InvoiceRequest> invoiceCaptor = ArgumentCaptor.forClass(InvoiceRequest.class);
        verify(invoiceService).create(invoiceCaptor.capture());
        InvoiceRequest invoice = invoiceCaptor.getValue();
        assertThat(invoice.invoiceNumber()).isEqualTo("INV-77");
        assertThat(invoice.issueDate()).isEqualTo(LocalDate.of(2026, 10, 2));
        assertThat(invoice.currency()).isEqualTo("KES");
        assertThat(invoice.totalAmount()).isEqualByComparingTo("45000.00");
        assertThat(invoice.invoiceItems()).extracting(InvoiceItemRequest::medicalServiceId)
                .containsExactly(medicalServiceId, otherServiceId);

        verify(preauthorizationService).markPreAuthorizationConvertedToClaim(preauthId);
        verify(applicationEventPublisher).publishEvent(
                new PreauthorizationConvertedToClaimEvent(saved.getId(), preauthId));
    }

    @Test
    void findIdsWithSameProviderBenefitAndVisitorMatchesOnAllThree() {
        UUID claimId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID benefitId = UUID.randomUUID();
        UUID visitorId = UUID.randomUUID();
        Claim claim = claimWithId(claimId);
        claim.setServiceProviderId(providerId);
        claim.setBenefitId(benefitId);
        claim.setVisitorId(visitorId);
        Claim sibling = new Claim();
        sibling.setId(UUID.randomUUID());
        when(claimRepository.findAllByServiceProviderIdAndBenefitIdAndVisitorId(providerId, benefitId, visitorId))
                .thenReturn(List.of(claim, sibling));

        assertThat(claimService.findIdsWithSameProviderBenefitAndVisitor(claimId))
                .containsExactly(claimId, sibling.getId());
    }

    @Test
    void findIdsWithSameProviderBenefitAndVisitorIsEmptyForUnknownClaim() {
        UUID claimId = UUID.randomUUID();
        when(claimRepository.findById(claimId)).thenReturn(Optional.empty());

        assertThat(claimService.findIdsWithSameProviderBenefitAndVisitor(claimId)).isEmpty();
    }

    private Claim claimWithId(UUID claimId) {
        Claim claim = new Claim();
        claim.setId(claimId);
        when(claimRepository.findById(claimId)).thenReturn(Optional.of(claim));
        return claim;
    }

    @Test
    void minetStatusUpdateSetsStatusChangedAtAndComments() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimWithId(claimId);
        Instant changedAt = Instant.parse("2026-11-10T09:15:00Z");

        boolean applied = claimService.applyMinetStatusUpdate(
                claimId, "evt-1", "Awaiting_More_Information", changedAt, List.of("first", "second"));

        assertThat(applied).isTrue();
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.AWAITING_MORE_INFORMATION);
        assertThat(claim.getStatusChangedAt()).isEqualTo(changedAt);
        assertThat(claim.getStatusComments()).isEqualTo("first\nsecond");
        assertThat(claim.getMinetLastEventId()).isEqualTo("evt-1");
        verify(claimRepository).save(claim);
    }

    @Test
    void minetStatusUpdateAcceptsApprovedAndFinanceRejectedSpellings() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimWithId(claimId);

        claimService.applyMinetStatusUpdate(claimId, "e1", "Approved", null, null);
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.APPROVED);
        claimService.applyMinetStatusUpdate(claimId, "e2", "FinanceRejected", null, null);
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.FINANCE_REJECTED);
    }

    @Test
    void minetStatusUpdateWithUnknownStatusKeepsStatusButStoresTheRest() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimWithId(claimId);
        claim.setStatus(ClaimStatus.SUBMITTED);

        boolean applied = claimService.applyMinetStatusUpdate(
                claimId, "e1", "Some_New_Status", Instant.parse("2026-11-10T09:15:00Z"), List.of("note"));

        assertThat(applied).isTrue();
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.SUBMITTED);
        assertThat(claim.getStatusComments()).isEqualTo("note");
    }

    @Test
    void minetStatusUpdateWithAllFieldsMissingStillSucceeds() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimWithId(claimId);
        claim.setStatus(ClaimStatus.OPEN);

        assertThat(claimService.applyMinetStatusUpdate(claimId, null, null, null, null)).isTrue();

        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.OPEN);
        assertThat(claim.getStatusChangedAt()).isNull();
        assertThat(claim.getStatusComments()).isNull();
    }

    @Test
    void minetStatusUpdateIgnoresRepeatedEventId() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimWithId(claimId);
        claim.setMinetLastEventId("evt-1");
        claim.setStatus(ClaimStatus.SUBMITTED);

        boolean applied = claimService.applyMinetStatusUpdate(claimId, "evt-1", "Approved", null, List.of("x"));

        assertThat(applied).isFalse();
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.SUBMITTED);
        verify(claimRepository, never()).save(any(Claim.class));
    }

    @Test
    void minetStatusUpdateIgnoresOlderChangedAt() {
        UUID claimId = UUID.randomUUID();
        Claim claim = claimWithId(claimId);
        claim.setStatusChangedAt(Instant.parse("2026-11-10T10:00:00Z"));
        claim.setStatus(ClaimStatus.APPROVED);

        boolean applied = claimService.applyMinetStatusUpdate(
                claimId, "evt-2", "Rejected", Instant.parse("2026-11-10T09:00:00Z"), List.of("late"));

        assertThat(applied).isFalse();
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.APPROVED);
        verify(claimRepository, never()).save(any(Claim.class));
    }

    @Test
    void minetStatusUpdateForUnknownClaimThrowsNotFound() {
        UUID claimId = UUID.randomUUID();
        when(claimRepository.findById(claimId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> claimService.applyMinetStatusUpdate(claimId, "e", "Approved", null, null))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void markSentToMinetSetsTheFlag() {
        UUID claimId = UUID.randomUUID();
        Claim claim = new Claim();
        claim.setId(claimId);
        when(claimRepository.findById(claimId)).thenReturn(Optional.of(claim));

        claimService.markSentToMinet(claimId);

        assertThat(claim.isSentToMinet()).isTrue();
        verify(claimRepository).save(claim);
    }

    @Test
    void createFromPreauthorizationAllowsInvoiceTotalEqualToApprovedAmount() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, null, List.of()));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        claimService.createFromPreauthorization(preauthId, convertRequest("INV-78", invoiceLine(null, "50000.00")));

        ArgumentCaptor<InvoiceRequest> invoiceCaptor = ArgumentCaptor.forClass(InvoiceRequest.class);
        verify(invoiceService).create(invoiceCaptor.capture());
        assertThat(invoiceCaptor.getValue().totalAmount()).isEqualByComparingTo("50000.00");
    }

    @Test
    void createFromPreauthorizationRejectsInvoiceTotalAboveApprovedAmount() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, false, List.of()));

        assertThatThrownBy(() -> claimService.createFromPreauthorization(preauthId,
                convertRequest("INV-81", invoiceLine(null, "40000.00"), invoiceLine(null, "10000.02"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceeds the pre-authorized amount");
        verify(claimRepository, never()).save(any());
        verify(invoiceService, never()).create(any());
    }

    @Test
    void createFromPreauthorizationLetsProviderConvertOwnPreauth() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(serviceProviderId));
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, false, List.of()));
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(KES_TO_USD);
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        claimService.createFromPreauthorization(preauthId, convertRequest("INV-82", invoiceLine(null, "100.00")));

        verify(invoiceService).create(any());
    }

    @Test
    void createFromPreauthorizationHidesOtherProvidersPreauth() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(UUID.randomUUID()));
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, false, List.of()));

        assertThatThrownBy(() -> claimService.createFromPreauthorization(
                preauthId, convertRequest("INV-83", invoiceLine(null, "100.00"))))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(claimRepository, never()).save(any());
    }

    @Test
    void createFromPreauthorizationRejectsUndecidedPreauth() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.PENDING, false, List.of()));

        assertThatThrownBy(() -> claimService.createFromPreauthorization(
                preauthId, convertRequest("INV-79", invoiceLine(null, "100.00"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only APPROVED or PARTIALLY_APPROVED");
        verify(claimRepository, never()).save(any());
        verify(invoiceService, never()).create(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = PreauthorizationStatus.class,
            names = {"APPROVED", "PARTIALLY_APPROVED", "DISCHARGE_REQUESTED", "PENDING"})
    void createFromPreauthorizationRejectsInpatientUntilDischargeIsApproved(PreauthorizationStatus status) {
        when(preauthorizationService.getById(preauthId))
                .thenReturn(preauthResponse(status, false, List.of(), VisitType.INPATIENT));

        assertThatThrownBy(() -> claimService.createFromPreauthorization(
                preauthId, convertRequest("INV-81", invoiceLine(null, "100.00"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("discharge");
        verify(claimRepository, never()).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = PreauthorizationStatus.class,
            names = {"INCOMPLETE", "REJECTED", "EXPIRED", "DISCHARGE_APPROVED"})
    void createFromPreauthorizationRejectsPreauthThatIsNotApproved(PreauthorizationStatus status) {
        when(preauthorizationService.getById(preauthId)).thenReturn(preauthResponse(status, false, List.of()));

        assertThatThrownBy(() -> claimService.createFromPreauthorization(
                preauthId, convertRequest("INV-80", invoiceLine(null, "100.00"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(status.name());
        verify(claimRepository, never()).save(any());
    }

    @Test
    void createFromPreauthorizationRejectsAlreadyConvertedPreauth() {
        when(preauthorizationService.getById(preauthId)).thenReturn(
                preauthResponse(PreauthorizationStatus.APPROVED, true, List.of()));

        assertThatThrownBy(() -> claimService.createFromPreauthorization(
                preauthId, convertRequest("INV-80", invoiceLine(null, "100.00"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been converted");
        verify(claimRepository, never()).save(any());
        verify(invoiceService, never()).create(any());
    }

    @Test
    void decideStoresApprovedAmountInUsdUsingClaimedBaseRatio() {
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setStatus(ClaimStatus.UNDER_REVIEW);
        claim.setClaimedAmount(new BigDecimal("50000.00"));
        claim.setClaimedAmountBase(new BigDecimal("385.00"));
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(invoiceService.listByClaimId(id)).thenReturn(List.of());

        claimService.decide(id, new ClaimDecisionRequest(ClaimStatus.APPROVED, new BigDecimal("40000.00"), "ok"));

        assertThat(claim.getApprovedAmountBase()).isEqualByComparingTo("308.00");
    }

    @Test
    void decideRejectionStoresZeroApprovedAmountInUsd() {
        UUID id = UUID.randomUUID();
        Claim claim = claimMapper.toEntity(baseRequest());
        claim.setId(id);
        claim.setStatus(ClaimStatus.UNDER_REVIEW);
        claim.setClaimedAmount(new BigDecimal("50000.00"));
        claim.setClaimedAmountBase(new BigDecimal("385.00"));
        when(claimRepository.findById(id)).thenReturn(Optional.of(claim));
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(invoiceService.listByClaimId(id)).thenReturn(List.of());

        claimService.decide(id, new ClaimDecisionRequest(ClaimStatus.REJECTED, null, "no cover"));

        assertThat(claim.getApprovedAmountBase()).isEqualByComparingTo("0.00");
    }

    private ClaimDiagnosisTotal diagnosisTotal(UUID visitorId, UUID diagnosisId, long count) {
        return new ClaimDiagnosisTotal() {
            @Override
            public UUID getVisitorId() {
                return visitorId;
            }

            @Override
            public UUID getDiagnosisId() {
                return diagnosisId;
            }

            @Override
            public long getClaimCount() {
                return count;
            }
        };
    }

    @Test
    void diagnosisDistributionOrdersByCountAndComputesPercentages() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        when(claimRepository.countByDiagnosis(null, null, null, null)).thenReturn(List.of(
                diagnosisTotal(null, diagnosisId1, 1), diagnosisTotal(null, diagnosisId2, 2)));
        when(icd11CodeService.getByIds(any())).thenReturn(List.of(
                new Icd11CodeResponse(diagnosisId1, "B54", "Malaria", Instant.now(), Instant.now()),
                new Icd11CodeResponse(diagnosisId2, "1A00", "Cholera", Instant.now(), Instant.now())));

        List<DiagnosisDistribution> result = claimService.diagnosisDistribution(null, null);

        assertThat(result).extracting(DiagnosisDistribution::code).containsExactly("1A00", "B54");
        assertThat(result).extracting(DiagnosisDistribution::claimCount).containsExactly(2L, 1L);
        assertThat(result.get(0).percentage()).isEqualByComparingTo("66.67");
        assertThat(result.get(1).percentage()).isEqualByComparingTo("33.33");
        assertThat(result.get(0).title()).isEqualTo("Cholera");
    }

    @Test
    void diagnosisDistributionIsEmptyWhenScopeCannotBeResolved() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.empty());

        assertThat(claimService.diagnosisDistribution(null, null)).isEmpty();
        assertThat(claimService.diagnosisDistributionByCountry(null, null)).isEmpty();
        verify(claimRepository, never()).countByDiagnosis(any(), any(), any(), any());
        verify(claimRepository, never()).countByVisitorAndDiagnosis(any(), any(), any(), any());
    }

    @Test
    void diagnosisDistributionByCountryRollsVisitorsUpToNationalities() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        UUID otherVisitorId = UUID.randomUUID();
        UUID noNationalityVisitorId = UUID.randomUUID();
        when(claimRepository.countByVisitorAndDiagnosis(null, null, null, null)).thenReturn(List.of(
                diagnosisTotal(visitorId, diagnosisId1, 2),
                diagnosisTotal(otherVisitorId, diagnosisId1, 1),
                diagnosisTotal(otherVisitorId, diagnosisId2, 1),
                diagnosisTotal(noNationalityVisitorId, diagnosisId2, 3),
                diagnosisTotal(null, diagnosisId2, 1)));
        when(visitorService.nationalitiesByIds(any())).thenReturn(Map.of(
                visitorId, " usa", otherVisitorId, "USA", noNationalityVisitorId, " "));
        when(icd11CodeService.getByIds(any())).thenReturn(List.of(
                new Icd11CodeResponse(diagnosisId1, "B54", "Malaria", Instant.now(), Instant.now()),
                new Icd11CodeResponse(diagnosisId2, "1A00", "Cholera", Instant.now(), Instant.now())));

        List<CountryDiagnosisDistribution> result = claimService.diagnosisDistributionByCountry(null, null);

        assertThat(result).extracting(CountryDiagnosisDistribution::country).containsExactly("UNKNOWN", "USA");
        assertThat(result.get(0).totalDiagnoses()).isEqualTo(4);
        assertThat(result.get(0).diagnoses()).hasSize(1);
        CountryDiagnosisDistribution usa = result.get(1);
        assertThat(usa.totalDiagnoses()).isEqualTo(4);
        assertThat(usa.diagnoses()).extracting(DiagnosisDistribution::code).containsExactly("B54", "1A00");
        assertThat(usa.diagnoses()).extracting(DiagnosisDistribution::claimCount).containsExactly(3L, 1L);
        assertThat(usa.diagnoses().get(0).percentage()).isEqualByComparingTo("75.00");
    }

    private ClaimDashboardTotal dashboardTotal(UUID groupId, long count, String usd) {
        return new ClaimDashboardTotal() {
            @Override
            public UUID getGroupId() {
                return groupId;
            }

            @Override
            public long getClaimCount() {
                return count;
            }

            @Override
            public BigDecimal getApprovedAmountUsd() {
                return new BigDecimal(usd);
            }
        };
    }

    @Test
    void dashboardSummaryTotalsAllClaimsForAdmin() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        Instant from = LocalDate.of(2026, 10, 1).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        Instant to = LocalDate.of(2026, 11, 1).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        when(claimRepository.summarize(ClaimStatus.APPROVED, null, null, from, to))
                .thenReturn(dashboardTotal(null, 7, "1234.50"));

        ClaimDashboardSummary summary = claimService.dashboardSummary(
                ClaimStatus.APPROVED, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31));

        assertThat(summary.totalClaims()).isEqualTo(7);
        assertThat(summary.totalApprovedAmountUsd()).isEqualByComparingTo("1234.50");
    }

    @Test
    void dashboardSummaryIsScopedToInsurerUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(insurerId));
        when(claimRepository.summarize(isNull(), eq(insurerId), isNull(), isNull(), isNull()))
                .thenReturn(dashboardTotal(null, 2, "10.00"));

        ClaimDashboardSummary summary = claimService.dashboardSummary(null, null, null);

        assertThat(summary.totalClaims()).isEqualTo(2);
    }

    @Test
    void dashboardSummaryIsScopedToProviderUser() {
        UUID organizationId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(providerId));
        when(claimRepository.summarize(isNull(), isNull(), eq(providerId), isNull(), isNull()))
                .thenReturn(dashboardTotal(null, 3, "20.00"));

        assertThat(claimService.dashboardSummary(null, null, null).totalClaims()).isEqualTo(3);
    }

    @Test
    void dashboardIsEmptyWhenInsurerUserHasNoInsurer() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.empty());

        assertThat(claimService.dashboardSummary(null, null, null).totalClaims()).isZero();
        assertThat(claimService.distributionByInsurer(null, null, null)).isEmpty();
        assertThat(claimService.distributionByServiceProvider(null, null, null, null)).isEmpty();
        verify(claimRepository, never()).summarize(any(), any(), any(), any(), any());
        verify(claimRepository, never()).summarizeByInsurer(any(), any(), any(), any(), any());
    }

    @Test
    void distributionByInsurerIncludesZeroClaimInsurersAndUnknownBucket() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        UUID quietInsurerId = UUID.randomUUID();
        when(insurerService.listAll()).thenReturn(List.of(
                insurerResponse(),
                new InsurerResponse(quietInsurerId, null, "Quiet Insurance", null, null, null, null,
                        null, null, null, null, null, null, null, Instant.now(), Instant.now())));
        when(claimRepository.summarizeByInsurer(null, null, null, null, null)).thenReturn(List.of(
                dashboardTotal(insurerId, 4, "100.00"), dashboardTotal(null, 1, "5.00")));

        List<InsurerClaimDistribution> result = claimService.distributionByInsurer(null, null, null);

        assertThat(result).extracting(InsurerClaimDistribution::insurerName)
                .containsExactly("Jubilee Insurance", "Quiet Insurance", "Unknown");
        assertThat(result).extracting(InsurerClaimDistribution::claimCount).containsExactly(4L, 0L, 1L);
        assertThat(result.get(1).approvedAmountUsd()).isEqualByComparingTo("0");
        assertThat(result.get(2).insurerId()).isNull();
    }

    @Test
    void distributionByInsurerShowsInsurerUserOnlyTheirOwnRow() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(insurerId));
        when(insurerService.listAll()).thenReturn(List.of(
                insurerResponse(),
                new InsurerResponse(UUID.randomUUID(), null, "Other Insurance", null, null, null, null,
                        null, null, null, null, null, null, null, Instant.now(), Instant.now())));
        when(claimRepository.summarizeByInsurer(null, insurerId, null, null, null))
                .thenReturn(List.of(dashboardTotal(insurerId, 4, "100.00")));

        List<InsurerClaimDistribution> result = claimService.distributionByInsurer(null, null, null);

        assertThat(result).extracting(InsurerClaimDistribution::insurerName).containsExactly("Jubilee Insurance");
    }

    @Test
    void distributionByServiceProviderIncludesZeroClaimProvidersAndUnknownBucket() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        UUID busyId = UUID.randomUUID();
        UUID quietId = UUID.randomUUID();
        when(serviceProviderService.listAll()).thenReturn(List.of(
                new ServiceProviderResponse(busyId, "Aga Khan Hospital", null, null, null, null, null, null, null,
                        Instant.now(), Instant.now()),
                new ServiceProviderResponse(quietId, "Quiet Clinic", null, null, null, null, null, null, null,
                        Instant.now(), Instant.now())));
        when(claimRepository.summarizeByServiceProvider(null, null, null, null, null)).thenReturn(List.of(
                dashboardTotal(busyId, 9, "900.00"), dashboardTotal(null, 2, "0.00")));

        List<ServiceProviderClaimDistribution> result =
                claimService.distributionByServiceProvider(null, null, null, null);

        assertThat(result).extracting(ServiceProviderClaimDistribution::serviceProviderName)
                .containsExactly("Aga Khan Hospital", "Quiet Clinic", "Unknown");
        assertThat(result).extracting(ServiceProviderClaimDistribution::claimCount).containsExactly(9L, 0L, 2L);
    }

    @Test
    void distributionByServiceProviderShowsProviderUserOnlyTheirOwnRow() {
        UUID organizationId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(providerId));
        when(serviceProviderService.listAll()).thenReturn(List.of(
                new ServiceProviderResponse(providerId, "Mine", null, null, null, null, null, null, null,
                        Instant.now(), Instant.now()),
                new ServiceProviderResponse(UUID.randomUUID(), "Theirs", null, null, null, null, null, null, null,
                        Instant.now(), Instant.now())));
        when(claimRepository.summarizeByServiceProvider(null, null, providerId, null, null))
                .thenReturn(List.of(dashboardTotal(providerId, 1, "10.00")));

        assertThat(claimService.distributionByServiceProvider(null, null, null, null))
                .extracting(ServiceProviderClaimDistribution::serviceProviderName).containsExactly("Mine");
    }

    @Test
    void distributionByServiceProviderWithLimitReturnsTopProvidersByClaimCount() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        UUID idle = UUID.randomUUID();
        when(serviceProviderService.listAll()).thenReturn(List.of(
                providerResponse(a, "A"), providerResponse(b, "B"), providerResponse(c, "C"),
                providerResponse(idle, "Idle")));
        when(claimRepository.summarizeByServiceProvider(null, null, null, null, null)).thenReturn(List.of(
                dashboardTotal(a, 5, "10.00"), dashboardTotal(b, 9, "5.00"), dashboardTotal(c, 5, "50.00"),
                dashboardTotal(null, 20, "1.00")));

        List<ServiceProviderClaimDistribution> result =
                claimService.distributionByServiceProvider(null, null, null, 2);

        assertThat(result).extracting(ServiceProviderClaimDistribution::serviceProviderName)
                .containsExactly("B", "C");
    }

    @Test
    void distributionByServiceProviderWithLimitDropsZeroClaimProvidersAndUnknown() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        UUID a = UUID.randomUUID();
        when(serviceProviderService.listAll()).thenReturn(List.of(
                providerResponse(a, "A"), providerResponse(UUID.randomUUID(), "Idle")));
        when(claimRepository.summarizeByServiceProvider(null, null, null, null, null)).thenReturn(List.of(
                dashboardTotal(a, 1, "1.00"), dashboardTotal(null, 3, "1.00")));

        assertThat(claimService.distributionByServiceProvider(null, null, null, 10))
                .extracting(ServiceProviderClaimDistribution::serviceProviderName).containsExactly("A");
    }

    @Test
    void distributionByServiceProviderRejectsNonPositiveLimit() {
        assertThatThrownBy(() -> claimService.distributionByServiceProvider(null, null, null, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit must be at least 1");
    }

    private ServiceProviderResponse providerResponse(UUID id, String name) {
        return new ServiceProviderResponse(id, name, null, null, null, null, null, null, null,
                Instant.now(), Instant.now());
    }

    @Test
    void createRejectsWhenVisitorBenefitIsExpired() {
        when(policyService.getEntityById(policyId)).thenReturn(policyCoveredBy(insurerId));
        when(benefitService.getEntityById(benefitId)).thenReturn(null);
        when(insurerService.exists(insurerId)).thenReturn(true);
        Visitor visitor = new Visitor();
        visitor.setId(visitorId);
        visitor.setPolicyId(policyId);
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor);
        org.mockito.Mockito.doThrow(new IllegalStateException("Benefit expired"))
                .when(visitorBenefitExpiryService).assertNotExpired(visitorId, benefitId);

        assertThatThrownBy(() -> claimService.create(fullRequest()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Benefit expired");
        verify(claimRepository, never()).save(any());
    }
}

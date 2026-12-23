package com.travel.insurance.preauthorization;

import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.actor.ActorContext;
import java.util.Set;
import java.time.ZoneOffset;
import com.travel.insurance.minet.MinetPreauthOutbox;
import com.travel.insurance.preauthorization.dto.ServiceProviderPreauthorizationDistribution;
import com.travel.insurance.preauthorization.dto.PreauthorizationDashboardSummary;
import com.travel.insurance.preauthorization.dto.CountryPreauthorizationTotal;
import com.travel.insurance.preauthorization.dto.InsurerPreauthorizationDistribution;
import com.travel.insurance.insurer.dto.InsurerResponse;
import org.mockito.ArgumentCaptor;
import com.travel.insurance.preauthorization.dto.OfflineApproval;
import com.travel.insurance.common.domain.VisitType;
import com.travel.insurance.benefit.Benefit;
import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.common.exception.ExchangeRateUnavailableException;
import com.travel.insurance.common.messaging.EventPublisher;
import com.travel.insurance.common.service.CurrencyConversionService;
import com.travel.insurance.common.util.AuthenticatedUser;
import com.travel.insurance.config.RabbitConfig;
import com.travel.insurance.icd11.Icd11Code;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.medicalservice.MedicalServiceService;
import com.travel.insurance.medicalservice.dto.MedicalServiceResponse;
import com.travel.insurance.policy.Policy;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.policy.PolicyStatus;
import com.travel.insurance.preauthorization.dto.PreauthorizationDecisionRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationDischargeRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationEnhancementRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationItemDecisionRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationItemRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationItemResponse;
import com.travel.insurance.preauthorization.dto.PreauthorizationListSummary;
import com.travel.insurance.preauthorization.dto.PreauthorizationSearchCriteria;
import com.travel.insurance.preauthorization.dto.PreauthorizationRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationUpdateRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationResponse;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.serviceprovider.dto.ServiceProviderResponse;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PreauthorizationServiceImplTest {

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

    private final PreauthorizationMapper preauthorizationMapper = new PreauthorizationMapper();

    private PreauthorizationServiceImpl preauthorizationService;

    private final UUID policyId = UUID.randomUUID();
    private final UUID insurerId = UUID.randomUUID();
    private final UUID visitorId = UUID.randomUUID();
    private final UUID icd11CodeId = UUID.randomUUID();
    private final UUID benefitId = UUID.randomUUID();
    private final UUID serviceProviderId = UUID.randomUUID();
    private final UUID medicalServiceId = UUID.randomUUID();

    @Mock
    private com.travel.insurance.visitorbenefit.VisitorBenefitExpiryService visitorBenefitExpiryService;

    @BeforeEach
    void setUp() {
        preauthorizationService = new PreauthorizationServiceImpl(
                preauthorizationRepository, preauthorizationEnhancementRepository, preauthorizationItemRepository,
                preauthorizationMapper, policyService, benefitService, visitorService, icd11CodeService,
                serviceProviderService, insurerService, medicalServiceService, eventPublisher,
                currencyConversionService, minetPreauthOutbox, new ActorContext(), visitorBenefitExpiryService);

        lenient().when(policyService.getEntityById(policyId)).thenReturn(activePolicy());
        lenient().when(visitorService.getEntityById(visitorId)).thenReturn(visitor());
        lenient().when(icd11CodeService.getEntityById(icd11CodeId)).thenReturn(icd11Code());
        lenient().when(benefitService.getEntityById(benefitId)).thenReturn(benefit());
        lenient().when(serviceProviderService.getById(serviceProviderId)).thenReturn(serviceProviderResponse());
        lenient().when(preauthorizationEnhancementRepository.save(any(PreauthorizationEnhancement.class)))
                .thenAnswer(invocation -> {
                    PreauthorizationEnhancement enhancement = invocation.getArgument(0);
                    enhancement.setId(UUID.randomUUID());
                    return enhancement;
                });
        lenient().when(preauthorizationEnhancementRepository.findFirstByPreauthorizationIdOrderByRoundNumberDesc(any()))
                .thenReturn(Optional.empty());
        lenient().when(preauthorizationEnhancementRepository.findAllByPreauthorizationIdOrderByRoundNumberAsc(any()))
                .thenReturn(List.of());
        lenient().when(preauthorizationItemRepository.findAllByEnhancementId(any())).thenReturn(List.of());
        lenient().when(preauthorizationItemRepository.findAllByEnhancementIdIn(any())).thenReturn(List.of());
        lenient().when(preauthorizationItemRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Policy activePolicy() {
        Policy policy = new Policy();
        policy.setId(policyId);
        policy.setStatus(PolicyStatus.ACTIVE);
        policy.setInsurerId(insurerId);
        return policy;
    }

    private Visitor visitor() {
        Visitor visitor = new Visitor();
        visitor.setId(visitorId);
        visitor.setPolicyId(policyId);
        visitor.setFullName("Jane Traveler");
        visitor.setPassportNumber("A1234567");
        return visitor;
    }

    private Icd11Code icd11Code() {
        Icd11Code icd11Code = new Icd11Code();
        icd11Code.setId(icd11CodeId);
        icd11Code.setCode("1A00");
        icd11Code.setTitle("Cholera");
        return icd11Code;
    }

    private Benefit benefit() {
        Benefit benefit = new Benefit();
        benefit.setId(benefitId);
        benefit.setBenefitName("Medical Expenses");
        benefit.setLimitAmount(new BigDecimal("20000.00"));
        return benefit;
    }

    private ServiceProviderResponse serviceProviderResponse() {
        return new ServiceProviderResponse(serviceProviderId, "Aga Khan Hospital",
                "contact@agakhan.co.ke", null, null, null, null, null, null, Instant.now(), Instant.now());
    }

    private MedicalServiceResponse medicalServiceResponse() {
        return new MedicalServiceResponse(medicalServiceId, "Malaria Test", UUID.randomUUID(),
                "Laboratory", Instant.now(), Instant.now());
    }

    private PreauthorizationRequest validRequest() {
        return new PreauthorizationRequest(
                policyId, visitorId, icd11CodeId, benefitId, serviceProviderId, null,
                new BigDecimal("500.00"), "X-ray", null, VisitType.INPATIENT);
    }

    private PreauthorizationUpdateRequest validUpdateRequest() {
        return updateRequest(null, new BigDecimal("500.00"), "X-ray", null, VisitType.INPATIENT,
                null, null, null, null, null);
    }

    private PreauthorizationUpdateRequest updateRequest(
            UUID medicalServiceId, BigDecimal requestedAmount, String description,
            List<PreauthorizationItemRequest> items, VisitType visitType, BigDecimal approvedAmount,
            BigDecimal exchangeRate, PreauthorizationStatus status, String decisionReason, UUID decidedBy) {
        return new PreauthorizationUpdateRequest(
                policyId, visitorId, icd11CodeId, benefitId, serviceProviderId, medicalServiceId,
                requestedAmount, description, items, visitType, approvedAmount, exchangeRate, null,
                status, decisionReason, decidedBy, null, null, null, null);
    }

    private PreauthorizationUpdateRequest withDatesAndFlags(
            PreauthorizationUpdateRequest r, Instant decidedAt, Boolean convertedToClaim,
            LocalDate treatmentDate, LocalDate dischargeDate) {
        return new PreauthorizationUpdateRequest(
                r.policyId(), r.visitorId(), r.icd11CodeId(), r.benefitId(), r.serviceProviderId(),
                r.medicalServiceId(), r.requestedAmount(), r.serviceDescription(), r.preauthorizationItems(),
                r.visitType(), r.approvedAmount(), r.exchangeRate(), r.approvedAmountInDollars(), r.status(),
                r.decisionReason(), r.decidedBy(), decidedAt, convertedToClaim, treatmentDate, dischargeDate);
    }

    @Test
    void reassignServiceProviderMovesPreauthorization() {
        Preauthorization preauthorization = pendingPreauthorization();
        UUID id = UUID.randomUUID();
        UUID newProviderId = UUID.randomUUID();
        when(preauthorizationRepository.findById(id)).thenReturn(Optional.of(preauthorization));

        preauthorizationService.reassignServiceProvider(id, newProviderId);

        assertThat(preauthorization.getServiceProviderId()).isEqualTo(newProviderId);
        verify(preauthorizationRepository).save(preauthorization);
    }

    @Test
    void reassignServiceProviderToSameProviderDoesNothing() {
        Preauthorization preauthorization = pendingPreauthorization();
        UUID id = UUID.randomUUID();
        when(preauthorizationRepository.findById(id)).thenReturn(Optional.of(preauthorization));

        preauthorizationService.reassignServiceProvider(id, preauthorization.getServiceProviderId());

        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void reassignServiceProviderOfUnknownPreauthorizationIsNotFound() {
        UUID id = UUID.randomUUID();
        when(preauthorizationRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> preauthorizationService.reassignServiceProvider(id, UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private Preauthorization pendingPreauthorization() {
        Preauthorization preauthorization = new Preauthorization();
        preauthorization.setId(UUID.randomUUID());
        preauthorization.setPolicyId(policyId);
        preauthorization.setInsurerId(insurerId);
        preauthorization.setVisitorId(visitorId);
        preauthorization.setIcd11CodeId(icd11CodeId);
        preauthorization.setBenefitId(benefitId);
        preauthorization.setServiceProviderId(serviceProviderId);
        preauthorization.setRequestedAmount(new BigDecimal("500.00"));
        preauthorization.setStatus(PreauthorizationStatus.PENDING);
        return preauthorization;
    }

    private Preauthorization legacyPreauthorizationWithoutVisitorOrDiagnosis() {
        Preauthorization preauthorization = pendingPreauthorization();
        preauthorization.setVisitorId(null);
        preauthorization.setIcd11CodeId(null);
        return preauthorization;
    }

    private void authenticateAs(UUID organizationId, String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), organizationId, role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    private record StatusCountRow(PreauthorizationStatus status, long count) implements PreauthorizationStatusCount {
        public PreauthorizationStatus getStatus() {
            return status;
        }

        public long getStatusCount() {
            return count;
        }
    }

    private record DashboardTotalRow(UUID groupId, long count, BigDecimal amount)
            implements PreauthorizationDashboardTotal {
        public UUID getGroupId() {
            return groupId;
        }

        public long getPreauthorizationCount() {
            return count;
        }

        public BigDecimal getApprovedAmount() {
            return amount;
        }
    }

    private PreauthorizationStatusCount statusCount(PreauthorizationStatus status, long count) {
        return new StatusCountRow(status, count);
    }

    private PreauthorizationDashboardTotal dashboardTotal(UUID groupId, long count, String amount) {
        return new DashboardTotalRow(groupId, count, new BigDecimal(amount));
    }

    @Test
    void dashboardSummaryCountsEachStatusAndTotal() {
        LocalDate from = LocalDate.of(2026, 10, 1);
        LocalDate to = LocalDate.of(2026, 10, 31);
        when(preauthorizationRepository.countByStatus(null, null,
                from.atStartOfDay().toInstant(ZoneOffset.UTC), to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)))
                .thenReturn(List.of(
                        statusCount(PreauthorizationStatus.APPROVED, 5),
                        statusCount(PreauthorizationStatus.REJECTED, 2),
                        statusCount(PreauthorizationStatus.PARTIALLY_APPROVED, 1),
                        statusCount(PreauthorizationStatus.PENDING, 3)));

        PreauthorizationDashboardSummary summary = preauthorizationService.dashboardSummary(from, to);

        assertThat(summary.totalPreauthorizations()).isEqualTo(11);
        assertThat(summary.approved()).isEqualTo(5);
        assertThat(summary.rejected()).isEqualTo(2);
        assertThat(summary.partiallyApproved()).isEqualTo(1);
    }

    @Test
    void dashboardSummaryIsZeroWhenStatusesAreAbsent() {
        when(preauthorizationRepository.countByStatus(null, null, null, null)).thenReturn(List.of());

        PreauthorizationDashboardSummary summary = preauthorizationService.dashboardSummary(null, null);

        assertThat(summary).isEqualTo(new PreauthorizationDashboardSummary(0, 0, 0, 0));
    }

    @Test
    void dashboardScopesInsurerUserToOwnInsurerAndEmptyWhenUnresolvable() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId))
                .thenReturn(Optional.of(insurerId)).thenReturn(Optional.empty());
        when(preauthorizationRepository.countByStatus(insurerId, null, null, null))
                .thenReturn(List.of(statusCount(PreauthorizationStatus.APPROVED, 4)));

        assertThat(preauthorizationService.dashboardSummary(null, null).approved()).isEqualTo(4);
        assertThat(preauthorizationService.dashboardSummary(null, null))
                .isEqualTo(new PreauthorizationDashboardSummary(0, 0, 0, 0));
        verify(preauthorizationRepository, never()).countByStatus(eq(null), eq(null), any(), any());
    }

    @Test
    void distributionByInsurerListsEveryInsurerIncludingThoseWithNone() {
        UUID otherInsurerId = UUID.randomUUID();
        when(insurerService.listAll()).thenReturn(List.of(
                insurerResponse(insurerId, "Jubilee Insurance"), insurerResponse(otherInsurerId, "Pioneer")));
        when(preauthorizationRepository.summarizeByInsurer(
                Set.of(PreauthorizationStatus.APPROVED, PreauthorizationStatus.PARTIALLY_APPROVED,
                        PreauthorizationStatus.DISCHARGE_APPROVED),
                null, null, null, null))
                .thenReturn(List.of(dashboardTotal(insurerId, 3, "1500.00")));

        List<InsurerPreauthorizationDistribution> result = preauthorizationService.distributionByInsurer(null, null);

        assertThat(result).containsExactly(
                new InsurerPreauthorizationDistribution(insurerId, "Jubilee Insurance", 3, new BigDecimal("1500.00")),
                new InsurerPreauthorizationDistribution(otherInsurerId, "Pioneer", 0, BigDecimal.ZERO));
    }

    @Test
    void topServiceProvidersOrdersByCountThenAmountAndLimitsToTenByDefault() {
        List<PreauthorizationDashboardTotal> totals = new java.util.ArrayList<>();
        java.util.Map<UUID, String> names = new java.util.HashMap<>();
        for (int i = 0; i < 12; i++) {
            UUID id = UUID.randomUUID();
            totals.add(dashboardTotal(id, 20 - i, "100.00"));
            names.put(id, "Provider " + i);
        }
        UUID tieWinner = UUID.randomUUID();
        totals.add(dashboardTotal(tieWinner, 20, "999.00"));
        names.put(tieWinner, "Tie winner");
        when(preauthorizationRepository.summarizeByServiceProvider(
                Set.of(PreauthorizationStatus.APPROVED, PreauthorizationStatus.PARTIALLY_APPROVED,
                        PreauthorizationStatus.DISCHARGE_APPROVED),
                null, null, null, null)).thenReturn(totals);
        when(serviceProviderService.namesByIds(any())).thenReturn(names);

        List<ServiceProviderPreauthorizationDistribution> result =
                preauthorizationService.topServiceProviders(null, null, null);

        assertThat(result).hasSize(10);
        assertThat(result.get(0).serviceProviderName()).isEqualTo("Tie winner");
        assertThat(result.get(1).serviceProviderName()).isEqualTo("Provider 0");
        assertThat(result.get(9).preauthorizationCount()).isEqualTo(12);
    }

    @Test
    void topServiceProvidersRejectsNonPositiveLimit() {
        assertThatThrownBy(() -> preauthorizationService.topServiceProviders(null, null, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
    }

    private record VisitorTotalRow(UUID visitorId, long count, BigDecimal requested, BigDecimal approved)
            implements PreauthorizationVisitorTotal {
        public UUID getVisitorId() {
            return visitorId;
        }

        public long getPreauthorizationCount() {
            return count;
        }

        public BigDecimal getRequestedAmount() {
            return requested;
        }

        public BigDecimal getApprovedAmount() {
            return approved;
        }
    }

    @Test
    void totalsByCountryRollsVisitorsUpToNormalizedNationalitiesAndPassesFilters() {
        UUID visitorA = UUID.randomUUID();
        UUID visitorB = UUID.randomUUID();
        UUID visitorC = UUID.randomUUID();
        LocalDate from = LocalDate.of(2026, 10, 1);
        LocalDate to = LocalDate.of(2026, 10, 31);
        when(preauthorizationRepository.summarizeByVisitor(PreauthorizationStatus.APPROVED, null, null,
                from.atStartOfDay().toInstant(ZoneOffset.UTC), to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)))
                .thenReturn(List.of(
                        new VisitorTotalRow(visitorA, 2, new BigDecimal("300.00"), new BigDecimal("250.00")),
                        new VisitorTotalRow(visitorB, 1, new BigDecimal("100.00"), new BigDecimal("100.00")),
                        new VisitorTotalRow(visitorC, 4, new BigDecimal("900.00"), new BigDecimal("800.00"))));
        when(visitorService.nationalitiesByIds(any())).thenReturn(java.util.Map.of(
                visitorA, "USA", visitorB, " usa ", visitorC, "GBR"));

        List<CountryPreauthorizationTotal> result =
                preauthorizationService.totalsByCountry(PreauthorizationStatus.APPROVED, from, to);

        assertThat(result).containsExactly(
                new CountryPreauthorizationTotal("GBR", 4, new BigDecimal("900.00"), new BigDecimal("800.00")),
                new CountryPreauthorizationTotal("USA", 3, new BigDecimal("400.00"), new BigDecimal("350.00")));
    }

    @Test
    void totalsByCountryGroupsVisitorsWithoutNationalityUnderUnknown() {
        UUID visitorId = UUID.randomUUID();
        when(preauthorizationRepository.summarizeByVisitor(null, null, null, null, null)).thenReturn(List.of(
                new VisitorTotalRow(visitorId, 1, new BigDecimal("50.00"), BigDecimal.ZERO)));
        when(visitorService.nationalitiesByIds(any())).thenReturn(java.util.Map.of());

        assertThat(preauthorizationService.totalsByCountry(null, null, null)).containsExactly(
                new CountryPreauthorizationTotal("UNKNOWN", 1, new BigDecimal("50.00"), BigDecimal.ZERO));
    }

    private InsurerResponse insurerResponse(UUID id, String name) {
        return new InsurerResponse(id, policyId, name, null, null, null, null,
                null, null, null, null, null, null, null, Instant.now(), Instant.now());
    }

    @Test
    void createRejectsWhenPolicyIsNotActive() {
        Policy draftPolicy = new Policy();
        draftPolicy.setId(policyId);
        draftPolicy.setStatus(PolicyStatus.DRAFT);
        when(policyService.getEntityById(policyId)).thenReturn(draftPolicy);

        assertThatThrownBy(() -> preauthorizationService.create(validRequest()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(policyId.toString());
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void createValidatesIcd11CodeExists() {
        when(icd11CodeService.getEntityById(icd11CodeId))
                .thenThrow(new ResourceNotFoundException("Icd11Code", icd11CodeId));

        assertThatThrownBy(() -> preauthorizationService.create(validRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void createValidatesServiceProviderExists() {
        when(serviceProviderService.getById(serviceProviderId))
                .thenThrow(new ResourceNotFoundException("ServiceProvider", serviceProviderId));

        assertThatThrownBy(() -> preauthorizationService.create(validRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void createValidatesMedicalServiceWhenProvided() {
        when(medicalServiceService.getById(medicalServiceId))
                .thenThrow(new ResourceNotFoundException("MedicalService", medicalServiceId));

        PreauthorizationRequest request = new PreauthorizationRequest(
                policyId, visitorId, icd11CodeId, benefitId, serviceProviderId, medicalServiceId,
                new BigDecimal("500.00"), "X-ray", null, null);

        assertThatThrownBy(() -> preauthorizationService.create(request))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void createIsProxyWithoutAnActorAndDirectWithOne() {
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(preauthorizationService.create(validRequest()).submissionChannel()).isEqualTo("PROXY");
        assertThat(preauthorizationService.create(validRequest()).source())
                .isEqualTo(com.travel.insurance.common.domain.RecordSource.INBOUND);

        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setAttribute(com.travel.insurance.common.actor.Actor.REQUEST_ATTRIBUTE,
                new com.travel.insurance.common.actor.Actor("jdoe", "", ""));
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                new org.springframework.web.context.request.ServletRequestAttributes(request));
        try {
            assertThat(preauthorizationService.create(validRequest()).submissionChannel()).isEqualTo("DIRECT");
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    void createSavesPreauthorizationWhenAllReferencesAreValid() {
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PreauthorizationResponse response = preauthorizationService.create(validRequest());

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.PENDING);
        assertThat(response.insurerId()).isEqualTo(insurerId);
        assertThat(response.visitorId()).isEqualTo(visitorId);
        assertThat(response.visitorName()).isEqualTo("Jane Traveler");
        assertThat(response.passportNumber()).isEqualTo("A1234567");
        assertThat(response.icd11Code()).isEqualTo("1A00");
        assertThat(response.icd11Title()).isEqualTo("Cholera");
        assertThat(response.benefitName()).isEqualTo("Medical Expenses");
        assertThat(response.serviceProviderName()).isEqualTo("Aga Khan Hospital");
        assertThat(response.requestedAmount()).isEqualByComparingTo("500.00");
        assertThat(response.visitType()).isEqualTo(VisitType.INPATIENT);
        assertThat(response.decidedBy()).isNull();
        assertThat(response.decidedAt()).isNull();
        verify(preauthorizationRepository).save(any(Preauthorization.class));
        verify(preauthorizationEnhancementRepository).save(any(PreauthorizationEnhancement.class));
    }

    @Test
    void createStoresKesToUsdExchangeRate() {
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(new BigDecimal("0.007752"));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PreauthorizationResponse response = preauthorizationService.create(validRequest());

        assertThat(response.exchangeRate()).isEqualByComparingTo("0.007752");
    }

    @Test
    void createLeavesExchangeRateNullWhenRateServiceUnavailable() {
        when(currencyConversionService.getExchangeRate("KES", "USD"))
                .thenThrow(new ExchangeRateUnavailableException("down"));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PreauthorizationResponse response = preauthorizationService.create(validRequest());

        assertThat(response.exchangeRate()).isNull();
        assertThat(response.status()).isEqualTo(PreauthorizationStatus.PENDING);
    }

    @Test
    void updateReplacesDetailsEnhancementAndItems() {
        Preauthorization existing = pendingPreauthorization();
        when(preauthorizationRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(medicalServiceService.getById(medicalServiceId)).thenReturn(medicalServiceResponse());
        UUID enhancementId = UUID.randomUUID();
        PreauthorizationEnhancement enhancement = new PreauthorizationEnhancement();
        enhancement.setId(enhancementId);
        enhancement.setPreauthorizationId(existing.getId());
        enhancement.setRequestedAmount(new BigDecimal("100.00"));
        when(preauthorizationEnhancementRepository.findFirstByPreauthorizationIdOrderByRoundNumberDesc(existing.getId()))
                .thenReturn(Optional.of(enhancement));
        doReturn(enhancement).when(preauthorizationEnhancementRepository).save(enhancement);
        PreauthorizationItem oldItem = new PreauthorizationItem();
        when(preauthorizationItemRepository.findAllByEnhancementId(enhancementId)).thenReturn(List.of(oldItem));

        PreauthorizationItemRequest itemRequest = new PreauthorizationItemRequest(
                "CT scan", new BigDecimal("1"), new BigDecimal("900.00"),
                new BigDecimal("900.00"), LocalDate.of(2026, 8, 10));
        PreauthorizationUpdateRequest request = updateRequest(
                medicalServiceId, new BigDecimal("900.00"), "CT scan", List.of(itemRequest), VisitType.OUTPATIENT,
                null, null, null, null, null);

        PreauthorizationResponse response = preauthorizationService.update(existing.getId(), request);

        assertThat(response.requestedAmount()).isEqualByComparingTo("900.00");
        assertThat(response.serviceDescription()).isEqualTo("CT scan");
        assertThat(response.visitType()).isEqualTo(VisitType.OUTPATIENT);
        assertThat(response.status()).isEqualTo(PreauthorizationStatus.PENDING);
        assertThat(enhancement.getMedicalServiceId()).isEqualTo(medicalServiceId);
        assertThat(enhancement.getRequestedAmount()).isEqualByComparingTo("900.00");
        verify(preauthorizationItemRepository).deleteAll(List.of(oldItem));
        verify(preauthorizationItemRepository).saveAll(any());
    }

    @Test
    void updateAcceptsAllEditableFieldsOnDecidedPreauthorization() {
        Preauthorization existing = pendingPreauthorization();
        existing.setStatus(PreauthorizationStatus.APPROVED);
        when(preauthorizationRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        UUID decidedBy = UUID.randomUUID();
        Instant decidedAt = Instant.parse("2026-10-29T14:21:59Z");

        PreauthorizationUpdateRequest request = updateRequest(
                null, new BigDecimal("500.00"), "X-ray", null, VisitType.INPATIENT,
                new BigDecimal("400.00"), new BigDecimal("0.0077"), PreauthorizationStatus.REJECTED,
                "not covered", decidedBy);
        request = withDatesAndFlags(request, decidedAt, true,
                LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 5));

        preauthorizationService.update(existing.getId(), request);

        assertThat(existing.getStatus()).isEqualTo(PreauthorizationStatus.REJECTED);
        assertThat(existing.getApprovedAmount()).isEqualByComparingTo("400.00");
        assertThat(existing.getExchangeRate()).isEqualByComparingTo("0.0077");
        assertThat(existing.getApprovedAmountInDollars()).isEqualByComparingTo("3.08");
        assertThat(existing.getDecisionReason()).isEqualTo("not covered");
        assertThat(existing.getDecidedBy()).isEqualTo(decidedBy);
        assertThat(existing.getDecidedAt()).isEqualTo(decidedAt);
        assertThat(existing.getConvertedToClaim()).isTrue();
        assertThat(existing.getTreatmentDate()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(existing.getDischargeDate()).isEqualTo(LocalDate.of(2026, 10, 5));
    }

    @Test
    void updateLeavesOptionalFieldsUntouchedWhenOmitted() {
        Preauthorization existing = pendingPreauthorization();
        existing.setStatus(PreauthorizationStatus.APPROVED);
        existing.setApprovedAmount(new BigDecimal("300.00"));
        existing.setExchangeRate(new BigDecimal("0.01"));
        existing.setApprovedAmountInDollars(new BigDecimal("3.00"));
        when(preauthorizationRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        preauthorizationService.update(existing.getId(), updateRequest(
                null, new BigDecimal("500.00"), "X-ray", null, null, null, null, null, null, null));

        assertThat(existing.getStatus()).isEqualTo(PreauthorizationStatus.APPROVED);
        assertThat(existing.getApprovedAmount()).isEqualByComparingTo("300.00");
        assertThat(existing.getExchangeRate()).isEqualByComparingTo("0.01");
        assertThat(existing.getApprovedAmountInDollars()).isEqualByComparingTo("3.00");
    }

    @Test
    void updateRejectsApprovedAmountAboveRequested() {
        Preauthorization existing = pendingPreauthorization();
        when(preauthorizationRepository.findById(existing.getId())).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> preauthorizationService.update(existing.getId(), updateRequest(
                null, new BigDecimal("500.00"), "X-ray", null, null,
                new BigDecimal("600.00"), null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Approved amount");
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void updateAcceptsNullIcd11Code() {
        Preauthorization existing = pendingPreauthorization();
        when(preauthorizationRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        PreauthorizationUpdateRequest base = validUpdateRequest();
        PreauthorizationUpdateRequest request = new PreauthorizationUpdateRequest(
                base.policyId(), base.visitorId(), null, base.benefitId(), base.serviceProviderId(), null,
                base.requestedAmount(), base.serviceDescription(), null, base.visitType(),
                null, null, null, null, null, null, null, null, null, null);

        preauthorizationService.update(existing.getId(), request);

        assertThat(existing.getIcd11CodeId()).isNull();
        verify(icd11CodeService, never()).getEntityById(any());
    }

    @Test
    void updateThrowsWhenPreauthorizationMissing() {
        UUID missing = UUID.randomUUID();
        when(preauthorizationRepository.findById(missing)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> preauthorizationService.update(missing, validUpdateRequest()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateRejectsWhenPolicyIsNotActive() {
        Preauthorization existing = pendingPreauthorization();
        when(preauthorizationRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        Policy draftPolicy = new Policy();
        draftPolicy.setId(policyId);
        draftPolicy.setStatus(PolicyStatus.DRAFT);
        when(policyService.getEntityById(policyId)).thenReturn(draftPolicy);

        assertThatThrownBy(() -> preauthorizationService.update(existing.getId(), validUpdateRequest()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(policyId.toString());
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void createOfflineApprovalSavesApprovedPreauthorizationWithDates() {
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> {
                    Preauthorization saved = invocation.getArgument(0);
                    saved.setId(UUID.randomUUID());
                    return saved;
                });

        UUID id = preauthorizationService.createOfflineApproval(new OfflineApproval(
                visitorId, benefitId, serviceProviderId, new BigDecimal("1234.50"), VisitType.OUTPATIENT,
                LocalDate.of(2026, 10, 10), null));

        ArgumentCaptor<Preauthorization> captor = ArgumentCaptor.forClass(Preauthorization.class);
        verify(preauthorizationRepository).save(captor.capture());
        Preauthorization saved = captor.getValue();
        assertThat(id).isEqualTo(saved.getId());
        assertThat(saved.getStatus()).isEqualTo(PreauthorizationStatus.APPROVED);
        assertThat(saved.getPolicyId()).isEqualTo(policyId);
        assertThat(saved.getInsurerId()).isEqualTo(insurerId);
        assertThat(saved.getRequestedAmount()).isEqualByComparingTo("1234.50");
        assertThat(saved.getApprovedAmount()).isEqualByComparingTo("1234.50");
        assertThat(saved.getVisitType()).isEqualTo(VisitType.OUTPATIENT);
        assertThat(saved.getTreatmentDate()).isEqualTo(LocalDate.of(2026, 10, 10));
        assertThat(saved.getDischargeDate()).isNull();
        assertThat(saved.getIcd11CodeId()).isNull();
    }

    @Test
    void createOfflineApprovalStoresExchangeRate() {
        when(currencyConversionService.getExchangeRate("KES", "USD")).thenReturn(new BigDecimal("0.007752"));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        preauthorizationService.createOfflineApproval(new OfflineApproval(
                visitorId, benefitId, serviceProviderId, new BigDecimal("100.00"), VisitType.OUTPATIENT,
                LocalDate.of(2026, 10, 10), null));

        ArgumentCaptor<Preauthorization> captor = ArgumentCaptor.forClass(Preauthorization.class);
        verify(preauthorizationRepository).save(captor.capture());
        assertThat(captor.getValue().getExchangeRate()).isEqualByComparingTo("0.007752");
        assertThat(captor.getValue().getApprovedAmountInDollars()).isEqualByComparingTo("0.78");
    }

    @Test
    void createOfflineApprovalRejectsDuplicate() {
        when(preauthorizationRepository
                .existsByVisitorIdAndServiceProviderIdAndBenefitIdAndTreatmentDateAndRequestedAmount(
                        visitorId, serviceProviderId, benefitId, LocalDate.of(2026, 10, 10),
                        new BigDecimal("1234.50"))).thenReturn(true);

        assertThatThrownBy(() -> preauthorizationService.createOfflineApproval(new OfflineApproval(
                visitorId, benefitId, serviceProviderId, new BigDecimal("1234.50"), null,
                LocalDate.of(2026, 10, 10), null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already exists");
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void createPersistsEnhancementAndLineItemsInOneCall() {
        when(medicalServiceService.getById(medicalServiceId)).thenReturn(medicalServiceResponse());
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PreauthorizationItemRequest itemRequest = new PreauthorizationItemRequest(
                "Malaria test (rapid)", new BigDecimal("1"), new BigDecimal("500.00"),
                new BigDecimal("500.00"), LocalDate.of(2026, 8, 10));
        PreauthorizationRequest request = new PreauthorizationRequest(
                policyId, visitorId, icd11CodeId, benefitId, serviceProviderId, medicalServiceId,
                new BigDecimal("500.00"), "X-ray", List.of(itemRequest), null);

        UUID savedEnhancementId = UUID.randomUUID();
        PreauthorizationEnhancement savedEnhancement = preauthorizationMapper.toEnhancement(UUID.randomUUID(), request);
        savedEnhancement.setId(savedEnhancementId);
        when(preauthorizationEnhancementRepository.save(any(PreauthorizationEnhancement.class)))
                .thenReturn(savedEnhancement);
        when(preauthorizationEnhancementRepository.findAllByPreauthorizationIdOrderByRoundNumberAsc(any()))
                .thenReturn(List.of(savedEnhancement));
        PreauthorizationItem savedItem = preauthorizationMapper.toItem(itemRequest, savedEnhancementId);
        when(preauthorizationItemRepository.findAllByEnhancementIdIn(List.of(savedEnhancementId)))
                .thenReturn(List.of(savedItem));

        PreauthorizationResponse response = preauthorizationService.create(request);

        assertThat(response.medicalServiceId()).isEqualTo(medicalServiceId);
        assertThat(response.medicalServiceName()).isEqualTo("Malaria Test");
        assertThat(response.preauthorizationItems()).hasSize(1);
        assertThat(response.preauthorizationItems().getFirst().description()).isEqualTo("Malaria test (rapid)");
        verify(preauthorizationItemRepository).saveAll(any());
    }

    @Test
    void getByIdToleratesLegacyRowsMissingVisitorAndDiagnosis() {
        Preauthorization legacy = legacyPreauthorizationWithoutVisitorOrDiagnosis();
        when(preauthorizationRepository.findById(legacy.getId())).thenReturn(Optional.of(legacy));

        PreauthorizationResponse response = preauthorizationService.getById(legacy.getId());

        assertThat(response.visitorId()).isNull();
        assertThat(response.visitorName()).isNull();
        assertThat(response.passportNumber()).isNull();
        assertThat(response.icd11CodeId()).isNull();
        assertThat(response.icd11Code()).isNull();
        assertThat(response.icd11Title()).isNull();
        assertThat(response.medicalServiceId()).isNull();
        assertThat(response.medicalServiceName()).isNull();
        assertThat(response.preauthorizationItems()).isEmpty();
        assertThat(response.benefitName()).isEqualTo("Medical Expenses");
    }

    @Test
    void minetPreauthorizationsAreReadOnlyForNonAdmins() {
        Preauthorization minet = pendingPreauthorization();
        minet.setSource(RecordSource.MINET);
        when(preauthorizationRepository.findById(minet.getId())).thenReturn(Optional.of(minet));
        authenticateAs(UUID.randomUUID(), "CONTACT_CENTER");
        PreauthorizationDecisionRequest decision = new PreauthorizationDecisionRequest(
                PreauthorizationStatus.REJECTED, null, "no");

        assertThatThrownBy(() -> preauthorizationService.decide(minet.getId(), decision))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("read-only");
        assertThatThrownBy(() -> preauthorizationService.delete(minet.getId()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("read-only");
        assertThatThrownBy(() -> preauthorizationService.reassignServiceProvider(minet.getId(), UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("read-only");
        verify(preauthorizationRepository, never()).save(any());
        verify(preauthorizationRepository, never()).delete(any(Preauthorization.class));
    }

    @Test
    void adminMayStillDeleteAMinetPreauthorization() {
        Preauthorization minet = pendingPreauthorization();
        minet.setSource(RecordSource.MINET);
        when(preauthorizationRepository.findById(minet.getId())).thenReturn(Optional.of(minet));
        authenticateAs(UUID.randomUUID(), "ADMIN");

        preauthorizationService.delete(minet.getId());

        verify(preauthorizationRepository).delete(minet);
    }

    @Test
    void decideRejectsAlreadyDecidedPreauthorization() {
        Preauthorization decided = pendingPreauthorization();
        decided.setStatus(PreauthorizationStatus.APPROVED);
        when(preauthorizationRepository.findById(decided.getId())).thenReturn(Optional.of(decided));

        PreauthorizationDecisionRequest request = new PreauthorizationDecisionRequest(
                PreauthorizationStatus.REJECTED, null, "duplicate");

        assertThatThrownBy(() -> preauthorizationService.decide(decided.getId(), request))
                .isInstanceOf(IllegalStateException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void decideRejectsNonDecisionStatus() {
        Preauthorization pending = pendingPreauthorization();
        when(preauthorizationRepository.findById(pending.getId())).thenReturn(Optional.of(pending));

        PreauthorizationDecisionRequest request = new PreauthorizationDecisionRequest(
                PreauthorizationStatus.PENDING, null, null);

        assertThatThrownBy(() -> preauthorizationService.decide(pending.getId(), request))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void decideRejectsApprovedAmountAboveRequestedAmount() {
        Preauthorization pending = pendingPreauthorization();
        when(preauthorizationRepository.findById(pending.getId())).thenReturn(Optional.of(pending));

        PreauthorizationDecisionRequest request = new PreauthorizationDecisionRequest(
                PreauthorizationStatus.APPROVED, new BigDecimal("999.00"), "approved");

        assertThatThrownBy(() -> preauthorizationService.decide(pending.getId(), request))
                .isInstanceOf(IllegalArgumentException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void decideDefaultsApprovedAmountToRequestedAmountAndPublishesEvent() {
        Preauthorization pending = pendingPreauthorization();
        when(preauthorizationRepository.findById(pending.getId())).thenReturn(Optional.of(pending));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PreauthorizationDecisionRequest request = new PreauthorizationDecisionRequest(
                PreauthorizationStatus.APPROVED, null, "approved in full");

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(), request);

        assertThat(response.approvedAmount()).isEqualByComparingTo("500.00");
        verify(eventPublisher).publish(eq(RabbitConfig.PREAUTHORIZATION_DECIDED_KEY), any());
        // the decision is copied to Minet
        verify(minetPreauthOutbox).markChanged(pending);
    }

    @Test
    void decideComputesApprovedAmountInDollarsFromExchangeRate() {
        Preauthorization pending = pendingPreauthorization();
        pending.setExchangeRate(new BigDecimal("0.007702"));
        when(preauthorizationRepository.findById(pending.getId())).thenReturn(Optional.of(pending));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, new BigDecimal("400.00"), "ok"));

        assertThat(response.approvedAmountInDollars()).isEqualByComparingTo("3.08");
    }

    @Test
    void decideLeavesApprovedAmountInDollarsNullWithoutExchangeRate() {
        Preauthorization pending = pendingPreauthorization();
        pending.setExchangeRate(null);
        when(preauthorizationRepository.findById(pending.getId())).thenReturn(Optional.of(pending));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, null, "ok"));

        assertThat(response.approvedAmountInDollars()).isNull();
    }

    @Test
    void decideSetsApprovedAmountToZeroWhenRejected() {
        Preauthorization pending = pendingPreauthorization();
        when(preauthorizationRepository.findById(pending.getId())).thenReturn(Optional.of(pending));
        when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PreauthorizationDecisionRequest request = new PreauthorizationDecisionRequest(
                PreauthorizationStatus.REJECTED, null, "not covered");

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(), request);

        assertThat(response.approvedAmount()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void listQueriesBySpecificationForProviderUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(serviceProviderId));
        Pageable pageable = PageRequest.of(0, 10);
        when(preauthorizationRepository.findAll(anySpecification(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(pendingPreauthorization())));

        Page<PreauthorizationResponse> result = preauthorizationService.list(null, pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().serviceProviderName()).isEqualTo("Aga Khan Hospital");
        verify(preauthorizationRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void listReturnsEmptyForProviderUserWithoutServiceProvider() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.empty());

        Page<PreauthorizationResponse> result = preauthorizationService.list(null, PageRequest.of(0, 10));

        assertThat(result.getContent()).isEmpty();
        verify(preauthorizationRepository, never()).findAll(anySpecification(), any(Pageable.class));
    }

    @Test
    void listReturnsEmptyForInsurerUserWithoutInsurer() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.empty());

        Page<PreauthorizationResponse> result = preauthorizationService.list(null, PageRequest.of(0, 10));

        assertThat(result.getContent()).isEmpty();
        verify(preauthorizationRepository, never()).findAll(anySpecification(), any(Pageable.class));
    }

    @Test
    void getByIdReturnsOwnPreauthorizationForInsurerUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(insurerId));
        Preauthorization preauthorization = pendingPreauthorization();
        when(preauthorizationRepository.findById(preauthorization.getId())).thenReturn(Optional.of(preauthorization));

        assertThat(preauthorizationService.getById(preauthorization.getId()).id()).isEqualTo(preauthorization.getId());
    }

    @Test
    void getByIdRejectsOtherInsurersPreauthorizationForInsurerUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "INSURER_USER");
        when(insurerService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(UUID.randomUUID()));
        Preauthorization preauthorization = pendingPreauthorization();
        when(preauthorizationRepository.findById(preauthorization.getId())).thenReturn(Optional.of(preauthorization));

        assertThatThrownBy(() -> preauthorizationService.getById(preauthorization.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void getByIdReturnsOwnPreauthorizationForProviderUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(serviceProviderId));
        Preauthorization preauthorization = pendingPreauthorization();
        when(preauthorizationRepository.findById(preauthorization.getId())).thenReturn(Optional.of(preauthorization));

        assertThat(preauthorizationService.getById(preauthorization.getId()).id()).isEqualTo(preauthorization.getId());
    }

    @Test
    void getByIdRejectsOtherProvidersPreauthorizationForProviderUser() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(UUID.randomUUID()));
        Preauthorization preauthorization = pendingPreauthorization();
        when(preauthorizationRepository.findById(preauthorization.getId())).thenReturn(Optional.of(preauthorization));

        assertThatThrownBy(() -> preauthorizationService.getById(preauthorization.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void listByVisitorReturnsOnlyThatVisitorsPreauthorizations() {
        UUID visitorId = UUID.randomUUID();
        Page<Preauthorization> page = new PageImpl<>(List.of(pendingPreauthorization()));
        Pageable pageable = PageRequest.of(0, 10);
        when(preauthorizationRepository.findAllByVisitorId(visitorId, pageable)).thenReturn(page);

        Page<PreauthorizationResponse> result = preauthorizationService.listByVisitor(visitorId, pageable);

        assertThat(result.getContent()).hasSize(1);
        verify(preauthorizationRepository).findAllByVisitorId(visitorId, pageable);
        verify(preauthorizationRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void listReturnsAllForNonProviderUser() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        Pageable pageable = PageRequest.of(0, 10);
        when(preauthorizationRepository.findAll(anySpecification(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(pendingPreauthorization())));

        Page<PreauthorizationResponse> result = preauthorizationService.list(null, pageable);

        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    void searchByPassportNumberFiltersToThatVisitor() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        Pageable pageable = PageRequest.of(0, 10);
        when(visitorService.findIdByPassportNumber("A1234567")).thenReturn(Optional.of(visitorId));
        when(preauthorizationRepository.findAll(anySpecification(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(pendingPreauthorization())));

        Page<PreauthorizationResponse> result = preauthorizationService.search(
                new PreauthorizationSearchCriteria(null, null, null, null, null, null, null, " A1234567 ", null, null), pageable);

        assertThat(result.getContent()).hasSize(1);
        verify(visitorService).findIdByPassportNumber("A1234567");
    }

    @Test
    void searchByUnknownPassportNumberStillQueriesWithAMatchNothingFilter() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        Pageable pageable = PageRequest.of(0, 10);
        when(visitorService.findIdByPassportNumber("NOPE")).thenReturn(Optional.empty());
        when(preauthorizationRepository.findAll(anySpecification(), eq(pageable))).thenReturn(Page.empty(pageable));

        Page<PreauthorizationResponse> result = preauthorizationService.search(
                new PreauthorizationSearchCriteria(null, null, null, null, null, null, null, "NOPE", null, null), pageable);

        assertThat(result.getContent()).isEmpty();
    }

    // ---- enhancement rounds and per-line decisions -------------------------------------------------

    private PreauthorizationEnhancement round(Preauthorization preauthorization, int number, String requested,
                                              String approved) {
        PreauthorizationEnhancement round = new PreauthorizationEnhancement();
        round.setId(UUID.randomUUID());
        round.setPreauthorizationId(preauthorization.getId());
        round.setRoundNumber(number);
        round.setRequestedAmount(new BigDecimal(requested));
        if (approved != null) {
            round.setApprovedAmount(new BigDecimal(approved));
            round.setDecidedAt(Instant.now());
        }
        return round;
    }

    private PreauthorizationItem item(PreauthorizationEnhancement round, String description, String amount) {
        PreauthorizationItem item = new PreauthorizationItem();
        item.setId(UUID.randomUUID());
        item.setEnhancementId(round.getId());
        item.setDescription(description);
        item.setQuantity(BigDecimal.ONE);
        item.setUnitPrice(new BigDecimal(amount));
        item.setAmount(new BigDecimal(amount));
        return item;
    }

    private void stubRounds(Preauthorization preauthorization, PreauthorizationEnhancement... rounds) {
        when(preauthorizationRepository.findById(preauthorization.getId())).thenReturn(Optional.of(preauthorization));
        lenient().when(preauthorizationRepository.save(any(Preauthorization.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(preauthorizationEnhancementRepository
                        .findAllByPreauthorizationIdOrderByRoundNumberAsc(preauthorization.getId()))
                .thenReturn(List.of(rounds));
    }

    @Test
    void decideAppliesPerLineDecisionsAndSumsApprovedLines() {
        authenticateAs(UUID.randomUUID(), "INSURER_USER");
        Preauthorization pending = pendingPreauthorization();
        PreauthorizationEnhancement round1 = round(pending, 1, "500.00", null);
        PreauthorizationItem xray = item(round1, "X-ray", "300.00");
        PreauthorizationItem mri = item(round1, "MRI", "200.00");
        stubRounds(pending, round1);
        when(preauthorizationItemRepository.findAllByEnhancementId(round1.getId())).thenReturn(List.of(xray, mri));

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.INCOMPLETE, null, "need more info",
                        List.of(new PreauthorizationItemDecisionRequest(xray.getId(),
                                        PreauthorizationItemDecision.APPROVED, new BigDecimal("250.00"), "capped"),
                                new PreauthorizationItemDecisionRequest(mri.getId(),
                                        PreauthorizationItemDecision.DECLINED, null, "not indicated"))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.INCOMPLETE);
        assertThat(response.approvedAmount()).isEqualByComparingTo("250.00");
        assertThat(xray.getDecision()).isEqualTo(PreauthorizationItemDecision.APPROVED);
        assertThat(xray.getApprovedAmount()).isEqualByComparingTo("250.00");
        assertThat(xray.getDecisionComment()).isEqualTo("capped");
        assertThat(mri.getDecision()).isEqualTo(PreauthorizationItemDecision.DECLINED);
        assertThat(mri.getApprovedAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(round1.getApprovedAmount()).isEqualByComparingTo("250.00");
        assertThat(round1.isDecided()).isTrue();
        assertThat(pending.getDecidedAt()).isNotNull();
        assertThat(pending.getDecidedBy()).isNotNull();
        verify(preauthorizationItemRepository).saveAll(List.of(xray, mri));
    }

    @Test
    void decideDefaultsApprovedLineToItsFullAmount() {
        Preauthorization pending = pendingPreauthorization();
        PreauthorizationEnhancement round1 = round(pending, 1, "500.00", null);
        PreauthorizationItem xray = item(round1, "X-ray", "500.00");
        stubRounds(pending, round1);
        when(preauthorizationItemRepository.findAllByEnhancementId(round1.getId())).thenReturn(List.of(xray));

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, null, null,
                        List.of(new PreauthorizationItemDecisionRequest(xray.getId(),
                                PreauthorizationItemDecision.APPROVED, null, null))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.APPROVED);
        assertThat(response.approvedAmount()).isEqualByComparingTo("500.00");
    }

    @Test
    void decideAccumulatesApprovedAmountOverEarlierRounds() {
        Preauthorization pending = pendingPreauthorization();
        pending.setRequestedAmount(new BigDecimal("800.00"));
        pending.setApprovedAmount(new BigDecimal("400.00"));
        PreauthorizationEnhancement round1 = round(pending, 1, "500.00", "400.00");
        PreauthorizationEnhancement round2 = round(pending, 2, "300.00", null);
        PreauthorizationItem physio = item(round2, "Physiotherapy", "300.00");
        stubRounds(pending, round1, round2);
        when(preauthorizationItemRepository.findAllByEnhancementId(round2.getId())).thenReturn(List.of(physio));

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, null, "all good",
                        List.of(new PreauthorizationItemDecisionRequest(physio.getId(),
                                PreauthorizationItemDecision.APPROVED, new BigDecimal("200.00"), null))));

        assertThat(response.approvedAmount()).isEqualByComparingTo("600.00");
        assertThat(round2.getApprovedAmount()).isEqualByComparingTo("200.00");
        assertThat(round1.getApprovedAmount()).isEqualByComparingTo("400.00");
    }

    @Test
    void decideRejectsOutrightWhenEveryLineIsDeclinedAndNothingApprovedEarlier() {
        Preauthorization pending = pendingPreauthorization();
        PreauthorizationEnhancement round1 = round(pending, 1, "500.00", null);
        PreauthorizationItem xray = item(round1, "X-ray", "500.00");
        stubRounds(pending, round1);
        when(preauthorizationItemRepository.findAllByEnhancementId(round1.getId())).thenReturn(List.of(xray));

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.INCOMPLETE, null, null,
                        List.of(new PreauthorizationItemDecisionRequest(xray.getId(),
                                PreauthorizationItemDecision.DECLINED, null, "not covered"))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.REJECTED);
        assertThat(response.approvedAmount()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void decideKeepsChosenStatusWhenEveryNewLineIsDeclinedButEarlierRoundsWereApproved() {
        Preauthorization pending = pendingPreauthorization();
        PreauthorizationEnhancement round1 = round(pending, 1, "500.00", "500.00");
        PreauthorizationEnhancement round2 = round(pending, 2, "100.00", null);
        PreauthorizationItem extra = item(round2, "Extra night", "100.00");
        stubRounds(pending, round1, round2);
        when(preauthorizationItemRepository.findAllByEnhancementId(round2.getId())).thenReturn(List.of(extra));

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, null, null,
                        List.of(new PreauthorizationItemDecisionRequest(extra.getId(),
                                PreauthorizationItemDecision.DECLINED, null, null))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.APPROVED);
        assertThat(response.approvedAmount()).isEqualByComparingTo("500.00");
    }

    @Test
    void decideRequiresEveryLineOfThePendingRoundToBeDecided() {
        Preauthorization pending = pendingPreauthorization();
        PreauthorizationEnhancement round1 = round(pending, 1, "500.00", null);
        PreauthorizationItem xray = item(round1, "X-ray", "300.00");
        PreauthorizationItem mri = item(round1, "MRI", "200.00");
        stubRounds(pending, round1);
        when(preauthorizationItemRepository.findAllByEnhancementId(round1.getId())).thenReturn(List.of(xray, mri));

        assertThatThrownBy(() -> preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, null, null,
                        List.of(new PreauthorizationItemDecisionRequest(xray.getId(),
                                PreauthorizationItemDecision.APPROVED, null, null)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void decideRejectsLineApprovedAboveItsAmount() {
        Preauthorization pending = pendingPreauthorization();
        PreauthorizationEnhancement round1 = round(pending, 1, "500.00", null);
        PreauthorizationItem xray = item(round1, "X-ray", "500.00");
        stubRounds(pending, round1);
        when(preauthorizationItemRepository.findAllByEnhancementId(round1.getId())).thenReturn(List.of(xray));

        assertThatThrownBy(() -> preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, null, null,
                        List.of(new PreauthorizationItemDecisionRequest(xray.getId(),
                                PreauthorizationItemDecision.APPROVED, new BigDecimal("501.00"), null)))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void decideRejectedDeclinesEveryLine() {
        Preauthorization pending = pendingPreauthorization();
        PreauthorizationEnhancement round1 = round(pending, 1, "500.00", null);
        PreauthorizationItem xray = item(round1, "X-ray", "500.00");
        stubRounds(pending, round1);
        when(preauthorizationItemRepository.findAllByEnhancementId(round1.getId())).thenReturn(List.of(xray));

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.REJECTED, null, "fraud"));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.REJECTED);
        assertThat(xray.getDecision()).isEqualTo(PreauthorizationItemDecision.DECLINED);
        assertThat(response.approvedAmount()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void decideAcceptsIncompleteForRoundWithoutLines() {
        Preauthorization pending = pendingPreauthorization();
        stubRounds(pending);

        PreauthorizationResponse response = preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.INCOMPLETE, new BigDecimal("200.00"), "more"));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.INCOMPLETE);
        assertThat(response.approvedAmount()).isEqualByComparingTo("200.00");
    }

    @Test
    void submitEnhancementAddsRoundAndSendsBackForApproval() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(serviceProviderId));
        Preauthorization incomplete = pendingPreauthorization();
        incomplete.setStatus(PreauthorizationStatus.INCOMPLETE);
        incomplete.setApprovedAmount(new BigDecimal("400.00"));
        PreauthorizationEnhancement round1 = round(incomplete, 1, "500.00", "400.00");
        stubRounds(incomplete, round1);

        PreauthorizationResponse response = preauthorizationService.submitEnhancement(incomplete.getId(),
                new PreauthorizationEnhancementRequest(null, List.of(
                        new PreauthorizationItemRequest("Physiotherapy", new BigDecimal("2"),
                                new BigDecimal("100.00"), new BigDecimal("200.00"), null),
                        new PreauthorizationItemRequest("Crutches", BigDecimal.ONE,
                                new BigDecimal("50.00"), new BigDecimal("50.00"), null))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.PENDING);
        assertThat(response.requestedAmount()).isEqualByComparingTo("750.00");
        assertThat(response.approvedAmount()).isEqualByComparingTo("400.00");
        org.mockito.ArgumentCaptor<PreauthorizationEnhancement> saved =
                org.mockito.ArgumentCaptor.forClass(PreauthorizationEnhancement.class);
        verify(preauthorizationEnhancementRepository).save(saved.capture());
        assertThat(saved.getValue().getRoundNumber()).isEqualTo(2);
        assertThat(saved.getValue().getRequestedAmount()).isEqualByComparingTo("250.00");
        assertThat(saved.getValue().isDecided()).isFalse();
        verify(preauthorizationItemRepository).saveAll(any());
    }

    @Test
    void submitEnhancementRecordsOriginalRequestAsRoundOneForLegacyPreauth() {
        Preauthorization incomplete = pendingPreauthorization();
        incomplete.setStatus(PreauthorizationStatus.INCOMPLETE);
        incomplete.setApprovedAmount(new BigDecimal("300.00"));
        incomplete.setDecidedAt(Instant.now());
        stubRounds(incomplete);

        preauthorizationService.submitEnhancement(incomplete.getId(),
                new PreauthorizationEnhancementRequest(null, List.of(new PreauthorizationItemRequest(
                        "Extra night", BigDecimal.ONE, new BigDecimal("100.00"), new BigDecimal("100.00"), null))));

        org.mockito.ArgumentCaptor<PreauthorizationEnhancement> saved =
                org.mockito.ArgumentCaptor.forClass(PreauthorizationEnhancement.class);
        verify(preauthorizationEnhancementRepository, org.mockito.Mockito.times(2)).save(saved.capture());
        PreauthorizationEnhancement original = saved.getAllValues().get(0);
        assertThat(original.getRoundNumber()).isEqualTo(1);
        assertThat(original.getRequestedAmount()).isEqualByComparingTo("500.00");
        assertThat(original.getApprovedAmount()).isEqualByComparingTo("300.00");
        assertThat(original.isDecided()).isTrue();
        assertThat(saved.getAllValues().get(1).getRoundNumber()).isEqualTo(2);
        assertThat(incomplete.getRequestedAmount()).isEqualByComparingTo("600.00");
    }

    @Test
    void submitEnhancementRejectsRejectedPreauthorization() {
        Preauthorization rejected = pendingPreauthorization();
        rejected.setStatus(PreauthorizationStatus.REJECTED);
        when(preauthorizationRepository.findById(rejected.getId())).thenReturn(Optional.of(rejected));

        assertThatThrownBy(() -> preauthorizationService.submitEnhancement(rejected.getId(),
                new PreauthorizationEnhancementRequest(null, List.of(new PreauthorizationItemRequest(
                        "Extra", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN, null)))))
                .isInstanceOf(IllegalStateException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void submitEnhancementRejectsOtherProvidersPreauthorization() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.of(UUID.randomUUID()));
        Preauthorization incomplete = pendingPreauthorization();
        incomplete.setStatus(PreauthorizationStatus.INCOMPLETE);
        when(preauthorizationRepository.findById(incomplete.getId())).thenReturn(Optional.of(incomplete));

        assertThatThrownBy(() -> preauthorizationService.submitEnhancement(incomplete.getId(),
                new PreauthorizationEnhancementRequest(null, List.of(new PreauthorizationItemRequest(
                        "Extra", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN, null)))))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ---- inpatient admission and discharge ------------------------------------------------------------

    private Preauthorization admittedInpatient(PreauthorizationStatus status) {
        Preauthorization preauthorization = pendingPreauthorization();
        preauthorization.setVisitType(VisitType.INPATIENT);
        preauthorization.setStatus(status);
        preauthorization.setApprovedAmount(new BigDecimal("400.00"));
        preauthorization.setTreatmentDate(LocalDate.of(2026, 11, 20));
        return preauthorization;
    }

    private static PreauthorizationItemRequest line(String description, String amount) {
        return new PreauthorizationItemRequest(description, BigDecimal.ONE, new BigDecimal(amount),
                new BigDecimal(amount), null);
    }

    @Test
    void submitEnhancementAcceptsAdmittedInpatient() {
        Preauthorization admitted = admittedInpatient(PreauthorizationStatus.PARTIALLY_APPROVED);
        stubRounds(admitted, round(admitted, 1, "500.00", "400.00"));

        PreauthorizationResponse response = preauthorizationService.submitEnhancement(admitted.getId(),
                new PreauthorizationEnhancementRequest(null, List.of(line("Extra night", "150.00"))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.PENDING);
        assertThat(response.requestedAmount()).isEqualByComparingTo("650.00");
    }

    @Test
    void submitEnhancementAcceptsApprovedOutpatientAndSendsItBackForApproval() {
        Preauthorization outpatient = pendingPreauthorization();
        outpatient.setVisitType(VisitType.OUTPATIENT);
        outpatient.setStatus(PreauthorizationStatus.APPROVED);
        outpatient.setApprovedAmount(new BigDecimal("500.00"));
        stubRounds(outpatient, round(outpatient, 1, "500.00", "500.00"));

        PreauthorizationResponse response = preauthorizationService.submitEnhancement(outpatient.getId(),
                new PreauthorizationEnhancementRequest(null, List.of(line("Extra test", "80.00"))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.PENDING);
        assertThat(response.requestedAmount()).isEqualByComparingTo("580.00");
    }

    @Test
    void submitEnhancementRejectsPreauthorizationAlreadyConvertedToClaim() {
        Preauthorization outpatient = pendingPreauthorization();
        outpatient.setVisitType(VisitType.OUTPATIENT);
        outpatient.setStatus(PreauthorizationStatus.PARTIALLY_APPROVED);
        outpatient.setConvertedToClaim(true);
        when(preauthorizationRepository.findById(outpatient.getId())).thenReturn(Optional.of(outpatient));

        assertThatThrownBy(() -> preauthorizationService.submitEnhancement(outpatient.getId(),
                new PreauthorizationEnhancementRequest(null, List.of(line("Extra", "10.00")))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("converted to a claim");
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void requestDischargeAddsDischargeRoundAndAwaitsReview() {
        Preauthorization admitted = admittedInpatient(PreauthorizationStatus.PARTIALLY_APPROVED);
        stubRounds(admitted, round(admitted, 1, "500.00", "400.00"));

        PreauthorizationResponse response = preauthorizationService.requestDischarge(admitted.getId(),
                new PreauthorizationDischargeRequest(LocalDate.of(2026, 11, 25), "Stable, discharged home", null,
                        List.of(line("Discharge medication", "80.00"))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.DISCHARGE_REQUESTED);
        assertThat(response.dischargeDate()).isEqualTo(LocalDate.of(2026, 11, 25));
        assertThat(response.requestedAmount()).isEqualByComparingTo("580.00");
        org.mockito.ArgumentCaptor<PreauthorizationEnhancement> saved =
                org.mockito.ArgumentCaptor.forClass(PreauthorizationEnhancement.class);
        verify(preauthorizationEnhancementRepository).save(saved.capture());
        assertThat(saved.getValue().isDischarge()).isTrue();
        assertThat(saved.getValue().getNote()).isEqualTo("Stable, discharged home");
        assertThat(saved.getValue().getRoundNumber()).isEqualTo(2);
    }

    @Test
    void requestDischargeWithoutFinalServicesSavesNoLines() {
        Preauthorization admitted = admittedInpatient(PreauthorizationStatus.APPROVED);
        stubRounds(admitted, round(admitted, 1, "500.00", "400.00"));

        PreauthorizationResponse response = preauthorizationService.requestDischarge(admitted.getId(),
                new PreauthorizationDischargeRequest(LocalDate.of(2026, 11, 25), null, null, null));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.DISCHARGE_REQUESTED);
        assertThat(response.requestedAmount()).isEqualByComparingTo("500.00");
        verify(preauthorizationItemRepository, never()).saveAll(any());
    }

    @Test
    void requestDischargeRejectsOutpatientAndNonAdmittedStays() {
        Preauthorization outpatient = admittedInpatient(PreauthorizationStatus.APPROVED);
        outpatient.setVisitType(VisitType.OUTPATIENT);
        Preauthorization pendingInpatient = admittedInpatient(PreauthorizationStatus.PENDING);
        when(preauthorizationRepository.findById(outpatient.getId())).thenReturn(Optional.of(outpatient));
        when(preauthorizationRepository.findById(pendingInpatient.getId())).thenReturn(Optional.of(pendingInpatient));
        PreauthorizationDischargeRequest request =
                new PreauthorizationDischargeRequest(LocalDate.of(2026, 11, 25), null, null, null);

        assertThatThrownBy(() -> preauthorizationService.requestDischarge(outpatient.getId(), request))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> preauthorizationService.requestDischarge(pendingInpatient.getId(), request))
                .isInstanceOf(IllegalStateException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void requestDischargeRejectsDateBeforeTreatment() {
        Preauthorization admitted = admittedInpatient(PreauthorizationStatus.APPROVED);
        when(preauthorizationRepository.findById(admitted.getId())).thenReturn(Optional.of(admitted));

        assertThatThrownBy(() -> preauthorizationService.requestDischarge(admitted.getId(),
                new PreauthorizationDischargeRequest(LocalDate.of(2026, 11, 19), null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void decideApprovesDischargeAndAccumulatesFinalLines() {
        Preauthorization requested = admittedInpatient(PreauthorizationStatus.DISCHARGE_REQUESTED);
        PreauthorizationEnhancement round1 = round(requested, 1, "500.00", "400.00");
        PreauthorizationEnhancement discharge = round(requested, 2, "80.00", null);
        discharge.setDischarge(true);
        PreauthorizationItem meds = item(discharge, "Discharge medication", "80.00");
        stubRounds(requested, round1, discharge);
        when(preauthorizationItemRepository.findAllByEnhancementId(discharge.getId())).thenReturn(List.of(meds));

        PreauthorizationResponse response = preauthorizationService.decide(requested.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.DISCHARGE_APPROVED, null, null,
                        List.of(new PreauthorizationItemDecisionRequest(meds.getId(),
                                PreauthorizationItemDecision.APPROVED, null, null))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.DISCHARGE_APPROVED);
        assertThat(response.approvedAmount()).isEqualByComparingTo("480.00");
        assertThat(discharge.isDecided()).isTrue();
    }

    @Test
    void decideApprovingDischargeWithEveryFinalLineDeclinedDoesNotReject() {
        Preauthorization requested = admittedInpatient(PreauthorizationStatus.DISCHARGE_REQUESTED);
        requested.setApprovedAmount(BigDecimal.ZERO);
        PreauthorizationEnhancement round1 = round(requested, 1, "500.00", "0.00");
        PreauthorizationEnhancement discharge = round(requested, 2, "80.00", null);
        PreauthorizationItem meds = item(discharge, "Discharge medication", "80.00");
        stubRounds(requested, round1, discharge);
        when(preauthorizationItemRepository.findAllByEnhancementId(discharge.getId())).thenReturn(List.of(meds));

        PreauthorizationResponse response = preauthorizationService.decide(requested.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.DISCHARGE_APPROVED, null, null,
                        List.of(new PreauthorizationItemDecisionRequest(meds.getId(),
                                PreauthorizationItemDecision.DECLINED, null, "not covered"))));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.DISCHARGE_APPROVED);
    }

    @Test
    void decideSendsDischargeBackToTheAdmittedStay() {
        Preauthorization requested = admittedInpatient(PreauthorizationStatus.DISCHARGE_REQUESTED);
        requested.setDischargeDate(LocalDate.of(2026, 11, 25));
        PreauthorizationEnhancement round1 = round(requested, 1, "500.00", "400.00");
        PreauthorizationEnhancement discharge = round(requested, 2, "80.00", null);
        PreauthorizationItem meds = item(discharge, "Discharge medication", "80.00");
        stubRounds(requested, round1, discharge);
        when(preauthorizationItemRepository.findAllByEnhancementId(discharge.getId())).thenReturn(List.of(meds));

        PreauthorizationResponse response = preauthorizationService.decide(requested.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.PARTIALLY_APPROVED, null,
                        "Attach the discharge summary"));

        assertThat(response.status()).isEqualTo(PreauthorizationStatus.PARTIALLY_APPROVED);
        assertThat(response.approvedAmount()).isEqualByComparingTo("400.00");
        assertThat(response.dischargeDate()).isNull();
        assertThat(meds.getDecision()).isEqualTo(PreauthorizationItemDecision.DECLINED);
        assertThat(discharge.getDecisionReason()).isEqualTo("Attach the discharge summary");
    }

    @Test
    void decideOnDischargeRequiresApproveOrSendBackWithReason() {
        Preauthorization requested = admittedInpatient(PreauthorizationStatus.DISCHARGE_REQUESTED);
        stubRounds(requested, round(requested, 1, "500.00", "400.00"));

        assertThatThrownBy(() -> preauthorizationService.decide(requested.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.APPROVED, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> preauthorizationService.decide(requested.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.PARTIALLY_APPROVED, null, " ")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(preauthorizationRepository, never()).save(any());
    }

    @Test
    void decideRejectsDischargeApprovedForAPendingRequest() {
        Preauthorization pending = pendingPreauthorization();
        stubRounds(pending);

        assertThatThrownBy(() -> preauthorizationService.decide(pending.getId(),
                new PreauthorizationDecisionRequest(PreauthorizationStatus.DISCHARGE_APPROVED, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void enrichReturnsRoundsWithTheirLinesAndFlattenedItems() {
        Preauthorization preauthorization = pendingPreauthorization();
        PreauthorizationEnhancement round1 = round(preauthorization, 1, "500.00", "400.00");
        PreauthorizationEnhancement round2 = round(preauthorization, 2, "100.00", null);
        PreauthorizationItem xray = item(round1, "X-ray", "500.00");
        xray.setDecision(PreauthorizationItemDecision.APPROVED);
        xray.setApprovedAmount(new BigDecimal("400.00"));
        PreauthorizationItem extra = item(round2, "Extra night", "100.00");
        stubRounds(preauthorization, round1, round2);
        when(preauthorizationItemRepository.findAllByEnhancementIdIn(List.of(round1.getId(), round2.getId())))
                .thenReturn(List.of(xray, extra));

        PreauthorizationResponse response = preauthorizationService.getById(preauthorization.getId());

        assertThat(response.enhancements()).hasSize(2);
        assertThat(response.enhancements().get(0).roundNumber()).isEqualTo(1);
        assertThat(response.enhancements().get(0).items()).singleElement()
                .satisfies(line -> {
                    assertThat(line.decision()).isEqualTo(PreauthorizationItemDecision.APPROVED);
                    assertThat(line.approvedAmount()).isEqualByComparingTo("400.00");
                    assertThat(line.roundNumber()).isEqualTo(1);
                });
        assertThat(response.enhancements().get(1).decidedAt()).isNull();
        assertThat(response.preauthorizationItems()).extracting(PreauthorizationItemResponse::description)
                .containsExactly("X-ray", "Extra night");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = PreauthorizationStatus.class,
            names = {"APPROVED", "PARTIALLY_APPROVED"})
    void markConvertedForApprovedAndPartiallyApproved(PreauthorizationStatus status) {
        Preauthorization preauthorization = pendingPreauthorization();
        preauthorization.setStatus(status);
        when(preauthorizationRepository.findById(preauthorization.getId())).thenReturn(Optional.of(preauthorization));

        preauthorizationService.markPreAuthorizationConvertedToClaim(preauthorization.getId());

        assertThat(preauthorization.getConvertedToClaim()).isTrue();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = PreauthorizationStatus.class,
            names = {"PENDING", "INCOMPLETE", "REJECTED", "EXPIRED"})
    void markConvertedIgnoresPreauthorizationThatIsNotApproved(PreauthorizationStatus status) {
        Preauthorization preauthorization = pendingPreauthorization();
        preauthorization.setStatus(status);
        when(preauthorizationRepository.findById(preauthorization.getId())).thenReturn(Optional.of(preauthorization));

        preauthorizationService.markPreAuthorizationConvertedToClaim(preauthorization.getId());

        assertThat(preauthorization.getConvertedToClaim()).isFalse();
    }

    @Test
    void summaryReturnsZeroedCountsForEveryStatusWhenNothingMatches() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        when(preauthorizationRepository.countByStatus(anySpecification())).thenReturn(Map.of());

        PreauthorizationListSummary summary = preauthorizationService.summary(PreauthorizationSearchCriteria.none());

        assertThat(summary.total()).isZero();
        assertThat(summary.countsByStatus()).containsOnlyKeys(PreauthorizationStatus.values());
        assertThat(summary.countsByStatus().get(PreauthorizationStatus.INCOMPLETE)).isZero();
    }

    @Test
    void summaryTotalsCountsAndAmounts() {
        authenticateAs(UUID.randomUUID(), "ADMIN");
        when(preauthorizationRepository.countByStatus(anySpecification())).thenReturn(Map.of(
                PreauthorizationStatus.PENDING, 2L, PreauthorizationStatus.INCOMPLETE, 1L));
        when(preauthorizationRepository.sum(anySpecification(), eq("requestedAmount")))
                .thenReturn(new BigDecimal("900.00"));
        when(preauthorizationRepository.sum(anySpecification(), eq("approvedAmount")))
                .thenReturn(new BigDecimal("300.00"));

        PreauthorizationListSummary summary = preauthorizationService.summary(PreauthorizationSearchCriteria.none());

        assertThat(summary.total()).isEqualTo(3);
        assertThat(summary.countsByStatus().get(PreauthorizationStatus.INCOMPLETE)).isEqualTo(1);
        assertThat(summary.totalRequestedAmount()).isEqualByComparingTo("900.00");
        assertThat(summary.totalApprovedAmount()).isEqualByComparingTo("300.00");
    }

    @Test
    void summaryIsEmptyForProviderUserWithoutServiceProvider() {
        UUID organizationId = UUID.randomUUID();
        authenticateAs(organizationId, "PROVIDER_USER");
        when(serviceProviderService.findIdByOrganizationId(organizationId)).thenReturn(Optional.empty());

        PreauthorizationListSummary summary = preauthorizationService.summary(PreauthorizationSearchCriteria.none());

        assertThat(summary.total()).isZero();
        verify(preauthorizationRepository, never()).countByStatus(anySpecification());
    }

    @SuppressWarnings("unchecked")
    private static Specification<Preauthorization> anySpecification() {
        return any(Specification.class);
    }

    @Test
    void createRejectsWhenVisitorBenefitIsExpired() {
        Policy activePolicy = new Policy();
        activePolicy.setId(policyId);
        activePolicy.setStatus(PolicyStatus.ACTIVE);
        when(policyService.getEntityById(policyId)).thenReturn(activePolicy);
        org.mockito.Mockito.doThrow(new IllegalStateException("Benefit expired"))
                .when(visitorBenefitExpiryService).assertNotExpired(any(), any());

        assertThatThrownBy(() -> preauthorizationService.create(validRequest()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Benefit expired");
        verify(preauthorizationRepository, never()).save(any());
    }
}

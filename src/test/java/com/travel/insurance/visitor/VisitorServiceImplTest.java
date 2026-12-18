package com.travel.insurance.visitor;

import com.travel.insurance.common.crypto.BlindIndexService;
import com.travel.insurance.common.exception.ResourceNotFoundException;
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
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitor.dto.VisitorStatusUpdate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VisitorServiceImplTest {

    @Mock
    private VisitorRepository visitorRepository;

    @Mock
    private PolicyService policyService;

    @Mock
    private InsurerRepository insurerRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private BlindIndexService blindIndexService;

    @Mock
    private CertificateSerialNumberGenerator certificateSerialNumberGenerator;

    private final VisitorMapper visitorMapper = new VisitorMapper();

    private VisitorServiceImpl visitorService;

    private UUID policyId;
    private UUID insurerId;
    private VisitorRequest request;

    private static String hashOf(String passportNumber) {
        return "HASH:" + passportNumber;
    }

    private static VisitorTrendProperties trendProperties(LocalDate dataStartDate) {
        VisitorTrendProperties properties = new VisitorTrendProperties();
        properties.setDataStartDate(dataStartDate);
        return properties;
    }

    @BeforeEach
    void setUp() {
        visitorService = new VisitorServiceImpl(
                visitorRepository, visitorMapper, policyService, insurerRepository, eventPublisher,
                blindIndexService, certificateSerialNumberGenerator, trendProperties(LocalDate.of(2000, 1, 1)));
        lenient().when(blindIndexService.hmac(anyString()))
                .thenAnswer(invocation -> hashOf(invocation.getArgument(0)));
        policyId = UUID.randomUUID();
        insurerId = UUID.randomUUID();
        Insurer insurer = new Insurer();
        insurer.setId(insurerId);
        insurer.setName("Minet Insurance");
        insurer.setPolicyToken(1000L);
        lenient().when(insurerRepository.findById(insurerId)).thenReturn(Optional.of(insurer));
        request = new VisitorRequest(
                policyId,
                "Jane Traveler",
                "P1234567",
                LocalDate.of(1990, 5, 12),
                Gender.FEMALE,
                "Germany",
                "12 Example Street, Berlin",
                "jane.traveler@example.com",
                "+254700000000",
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2026, 11, 1),
                MaritalStatus.SINGLE,
                "Tourism",
                "https://storage.example.com/photos/jane.jpg",
                null,
                "John Traveler",
                "+254711111111",
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private Policy samplePolicy() {
        Policy policy = new Policy();
        policy.setInsurerId(insurerId);
        return policy;
    }

    @Test
    void mapperCarriesPremiumAmountPaidFromRequestToResponse() {
        VisitorRequest withPremium = new VisitorRequest(
                request.policyId(), request.fullName(), request.passportNumber(), request.dateOfBirth(),
                request.gender(), request.nationality(), request.address(), request.email(),
                request.phoneNumber(), request.dateIn(), request.dateOut(), request.maritalStatus(),
                request.reasonForTravel(), request.facePhotoUrl(), null, null, null,
                "PAY-1", new BigDecimal("150.50"), null, null, null, null);

        Visitor visitor = visitorMapper.toEntity(withPremium);

        assertThat(visitor.getPremiumAmountPaid()).isEqualByComparingTo("150.50");
        assertThat(visitorMapper.toResponse(visitor).premiumAmountPaid()).isEqualByComparingTo("150.50");
        assertThat(visitorMapper.toResponse(visitorMapper.toEntity(request)).premiumAmountPaid()).isNull();
    }

    @Test
    void createSavesWhenPolicyFreeAndPassportUnique() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(hashOf("P1234567"))).thenReturn(false);
        when(visitorRepository.save(any(Visitor.class))).thenAnswer(invocation -> invocation.getArgument(0));

        VisitorResponse response = visitorService.create(request);

        assertThat(response.fullName()).isEqualTo("Jane Traveler");
        assertThat(response.policyId()).isEqualTo(policyId);
        assertThat(response.insurerId()).isEqualTo(insurerId);
        assertThat(response.visitorStatus()).isEqualTo(VisitorStatus.ACTIVE);
        assertThat(response.policyExpiryDate()).isEqualTo(response.dateIn().plusDays(365));
        verify(visitorRepository).save(any(Visitor.class));
        verify(eventPublisher).publishEvent(any(VisitorCreatedEvent.class));
    }

    @Test
    void createPublishesACreatedEventButCreateForBulkPublishesNone() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(any())).thenReturn(false);
        when(visitorRepository.save(any(Visitor.class))).thenAnswer(invocation -> invocation.getArgument(0));

        visitorService.create(request);
        visitorService.createForBulk(request);

        verify(eventPublisher, org.mockito.Mockito.times(1)).publishEvent(any(VisitorCreatedEvent.class));
    }

    @Test
    void createSetsEmailHashForEmailLookup() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(hashOf("P1234567"))).thenReturn(false);
        ArgumentCaptor<Visitor> captor = ArgumentCaptor.forClass(Visitor.class);
        when(visitorRepository.save(captor.capture())).thenAnswer(invocation -> invocation.getArgument(0));

        visitorService.create(request);

        assertThat(captor.getValue().getEmailHash()).isEqualTo(hashOf("jane.traveler@example.com"));
    }

    @Test
    void createMintsCertificateSerialNumberForActiveVisitor() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(hashOf("P1234567"))).thenReturn(false);
        when(visitorRepository.save(any(Visitor.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(certificateSerialNumberGenerator.next("Minet Insurance")).thenReturn("MINET-2026-000001");

        VisitorResponse response = visitorService.create(request);

        assertThat(response.certificateSerialNumber()).isEqualTo("MINET-2026-000001");
    }

    @Test
    void createAllowsSecondVisitorOnSamePolicy() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(hashOf("P7654321"))).thenReturn(false);
        when(visitorRepository.save(any(Visitor.class))).thenAnswer(invocation -> invocation.getArgument(0));

        VisitorRequest secondVisitor = new VisitorRequest(
                policyId,
                "John Traveler",
                "P7654321",
                LocalDate.of(1988, 2, 3),
                Gender.MALE,
                "Germany",
                "12 Example Street, Berlin",
                "john.traveler@example.com",
                "+254722222222",
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2026, 11, 1),
                MaritalStatus.MARRIED,
                "Business",
                "https://storage.example.com/photos/john.jpg",
                "Diabetes, requires insulin",
                "Jane Traveler",
                "+254700000000",
                null,
                null,
                null,
                null,
                null,
                null);

        VisitorResponse response = visitorService.create(secondVisitor);

        assertThat(response.policyId()).isEqualTo(policyId);
        verify(visitorRepository).save(any(Visitor.class));
    }

    @Test
    void createRejectsDuplicatePassportNumber() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(hashOf("P1234567"))).thenReturn(true);

        assertThatThrownBy(() -> visitorService.create(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("P1234567");
        verify(visitorRepository, never()).save(any());
    }

    private VisitorRequest requestWithTravelPeriod(LocalDate dateIn, LocalDate dateOut) {
        return new VisitorRequest(
                policyId, "Jane Traveler", "P1234567", LocalDate.of(1990, 5, 12), Gender.FEMALE,
                "Germany", "12 Example Street, Berlin", "jane.traveler@example.com", "+254700000000",
                dateIn, dateOut, MaritalStatus.SINGLE, "Tourism",
                "https://storage.example.com/photos/jane.jpg", null, "John Traveler", "+254711111111",
                null, null, null, null, null, null);
    }

    @Test
    void createRejectsDateOutBeforeDateIn() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());

        VisitorRequest reversed = requestWithTravelPeriod(LocalDate.of(2026, 8, 10), LocalDate.of(2026, 8, 1));

        assertThatThrownBy(() -> visitorService.create(reversed))
                .isInstanceOf(IllegalArgumentException.class);
        verify(visitorRepository, never()).save(any());
    }

    @Test
    void createAcceptsSameDayTravelPeriod() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(hashOf("P1234567"))).thenReturn(false);
        when(visitorRepository.save(any(Visitor.class))).thenAnswer(invocation -> invocation.getArgument(0));

        VisitorRequest oneDay = requestWithTravelPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1));

        VisitorResponse response = visitorService.create(oneDay);

        assertThat(response.dateIn()).isEqualTo(LocalDate.of(2026, 1, 1));
        verify(visitorRepository).save(any(Visitor.class));
    }

    @Test
    void createAcceptsUpToTwelveMonthsBoundary() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(hashOf("P1234567"))).thenReturn(false);
        when(visitorRepository.save(any(Visitor.class))).thenAnswer(invocation -> invocation.getArgument(0));

        VisitorRequest threeSixtyFiveDays = requestWithTravelPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

        VisitorResponse response = visitorService.create(threeSixtyFiveDays);

        assertThat(response.dateIn()).isEqualTo(LocalDate.of(2026, 1, 1));
        verify(visitorRepository).save(any(Visitor.class));
    }

    @Test
    void createAcceptsTravelPeriodExceedingTwelveMonths() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(hashOf("P1234567"))).thenReturn(false);
        when(visitorRepository.save(any(Visitor.class))).thenAnswer(invocation -> invocation.getArgument(0));

        VisitorRequest longStay = requestWithTravelPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 6, 1));

        VisitorResponse response = visitorService.create(longStay);

        assertThat(response.dateOut()).isEqualTo(LocalDate.of(2027, 6, 1));
        verify(visitorRepository).save(any(Visitor.class));
    }

    private VisitorRequest requestWithNationality(String nationality) {
        return new VisitorRequest(
                request.policyId(), request.fullName(), request.passportNumber(), request.dateOfBirth(),
                request.gender(), nationality, request.address(), request.email(),
                request.phoneNumber(), request.dateIn(), request.dateOut(), request.maritalStatus(),
                request.reasonForTravel(), request.facePhotoUrl(), null, null, null,
                null, null, null, null, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"KEN", "UGA", "TZA", "RWA", "BDI", "SSD", "COD", "uga", " KEN "})
    void createRejectsExemptNationalities(String nationality) {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());

        assertThatThrownBy(() -> visitorService.create(requestWithNationality(nationality)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exempt");
        verify(visitorRepository, never()).save(any());
    }

    @Test
    void getExemptNationalitiesReturnsSortedCodes() {
        assertThat(visitorService.getExemptNationalities())
                .containsExactly("BDI", "COD", "KEN", "RWA", "SSD", "TZA", "UGA");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COG", "DEU", "ZAF", "SOM"})
    void createAcceptsNonExemptNationalities(String nationality) {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.save(any(Visitor.class))).thenAnswer(invocation -> invocation.getArgument(0));

        visitorService.create(requestWithNationality(nationality));

        verify(visitorRepository).save(any(Visitor.class));
    }

    @Test
    void updateRejectsExemptNationality() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());

        assertThatThrownBy(() -> visitorService.update(id, requestWithNationality("KEN")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exempt");
    }

    @Test
    void getByPassportNumberReturnsVisitorKyc() {
        Visitor existing = visitorMapper.toEntity(request);
        when(visitorRepository.findByPassportNumberHash(hashOf("P1234567")))
                .thenReturn(Optional.of(existing));

        VisitorResponse response = visitorService.getByPassportNumber("P1234567");

        assertThat(response.passportNumber()).isEqualTo("P1234567");
        assertThat(response.fullName()).isEqualTo("Jane Traveler");
        assertThat(response.policyId()).isEqualTo(policyId);
    }

    @Test
    void getByCertificateSerialNumberReturnsVisitorAndTrimsInput() {
        Visitor existing = visitorMapper.toEntity(request);
        when(visitorRepository.findByCertificateSerialNumber("ACME-2026-000123"))
                .thenReturn(Optional.of(existing));

        VisitorResponse response = visitorService.getByCertificateSerialNumber("  ACME-2026-000123 ");

        assertThat(response.fullName()).isEqualTo("Jane Traveler");
    }

    @Test
    void takeNotSentToMinetReturnsTheOldestUpToTheLimitAndMarksThemSent() {
        Visitor unsent = visitorMapper.toEntity(request);
        when(visitorRepository.findBySentToMinetFalseOrderByCreatedDateAsc(
                org.springframework.data.domain.PageRequest.of(0, 1000)))
                .thenReturn(java.util.List.of(unsent));

        assertThat(visitorService.takeNotSentToMinet(1000))
                .extracting(VisitorResponse::fullName).containsExactly("Jane Traveler");
        assertThat(unsent.isSentToMinet()).isTrue();
    }

    @Test
    void getByCertificateSerialNumberThrowsWhenUnknown() {
        when(visitorRepository.findByCertificateSerialNumber("NOPE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> visitorService.getByCertificateSerialNumber("NOPE"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("NOPE");
    }

    @Test
    void getByPassportNumberThrowsWhenUnknown() {
        when(visitorRepository.findByPassportNumberHash(hashOf("UNKNOWN")))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> visitorService.getByPassportNumber("UNKNOWN"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("UNKNOWN");
    }

    @Test
    void updateRejectsPassportUsedByAnotherVisitor() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHashAndIdNot(hashOf("P1234567"), id)).thenReturn(true);

        assertThatThrownBy(() -> visitorService.update(id, request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("P1234567");
        verify(visitorRepository, never()).save(any());
    }

    @Test
    void updateAllowsKeepingOwnPassportNumber() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHashAndIdNot(hashOf("P1234567"), id)).thenReturn(false);

        VisitorResponse response = visitorService.update(id, request);

        assertThat(response.passportNumber()).isEqualTo("P1234567");
    }

    @Test
    void listWithoutFilterReturnsAllVisitors() {
        Pageable pageable = PageRequest.of(0, 10);
        Visitor existing = visitorMapper.toEntity(request);
        existing.setInsurerId(insurerId);
        when(visitorRepository.findAll(pageable)).thenReturn(new PageImpl<>(List.of(existing)));

        Page<VisitorResponse> result = visitorService.list(null, pageable);

        assertThat(result.getContent()).hasSize(1);
        verify(visitorRepository, never()).findByInsurerId(any(), any());
    }

    @Test
    void listFiltersByInsurerId() {
        Pageable pageable = PageRequest.of(0, 10);
        Visitor existing = visitorMapper.toEntity(request);
        existing.setInsurerId(insurerId);
        when(visitorRepository.findByInsurerId(insurerId, pageable)).thenReturn(new PageImpl<>(List.of(existing)));

        Page<VisitorResponse> result = visitorService.list(insurerId, pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).insurerId()).isEqualTo(insurerId);
        verify(visitorRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void listByInsurerMapsSummaryFields() {
        Pageable pageable = PageRequest.of(0, 10);
        Visitor existing = visitorMapper.toEntity(request);
        existing.setInsurerId(insurerId);
        existing.setCertificateSerialNumber("CERT-1");
        when(visitorRepository.findByInsurerIdAndFetchedByInsurerFalse(insurerId, pageable)).thenReturn(new PageImpl<>(List.of(existing)));

        Page<InsurerVisitorResponse> result = visitorService.listByInsurer(insurerId, pageable);

        assertThat(result.getContent()).hasSize(1);
        InsurerVisitorResponse row = result.getContent().get(0);
        assertThat(row.fullName()).isEqualTo(existing.getFullName());
        assertThat(row.passportNumber()).isEqualTo(existing.getPassportNumber());
        assertThat(row.certificateSerialNumber()).isEqualTo("CERT-1");
        assertThat(row.fetchedByInsurer()).isFalse();
        verify(visitorRepository, never()).findByInsurerId(any(), any());
    }

    @Test
    void updateFetchedByInsurerUpdatesAllFoundAndReportsMissing() {
        Visitor first = visitorMapper.toEntity(request);
        Visitor second = visitorMapper.toEntity(request);
        when(visitorRepository.findByPassportNumberHash(hashOf("P1")))
                .thenReturn(Optional.of(first));
        when(visitorRepository.findByPassportNumberHash(hashOf("P2")))
                .thenReturn(Optional.of(second));
        when(visitorRepository.findByPassportNumberHash(hashOf("UNKNOWN")))
                .thenReturn(Optional.empty());

        FetchedByInsurerUpdateResponse result = visitorService.updateFetchedByInsurerByPassportNumbers(
                List.of("P1", "UNKNOWN", "P2", "P1"), true);

        assertThat(result.updated()).hasSize(2);
        assertThat(result.updated()).allMatch(InsurerVisitorResponse::fetchedByInsurer);
        assertThat(result.notFound()).containsExactly("UNKNOWN");
        assertThat(first.isFetchedByInsurer()).isTrue();
        assertThat(second.isFetchedByInsurer()).isTrue();
    }

    @Test
    void updateFetchedByInsurerCanClearTheFlag() {
        Visitor existing = visitorMapper.toEntity(request);
        existing.setFetchedByInsurer(true);
        when(visitorRepository.findByPassportNumberHash(hashOf("P1")))
                .thenReturn(Optional.of(existing));

        FetchedByInsurerUpdateResponse result = visitorService.updateFetchedByInsurerByPassportNumbers(
                List.of("P1"), false);

        assertThat(result.updated().get(0).fetchedByInsurer()).isFalse();
        assertThat(existing.isFetchedByInsurer()).isFalse();
        assertThat(result.notFound()).isEmpty();
    }

    @Test
    void updateResolvesInsurerIdFromPolicy() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        existing.setInsurerId(insurerId);
        UUID newInsurerId = UUID.randomUUID();
        Policy newPolicy = new Policy();
        newPolicy.setInsurerId(newInsurerId);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));
        when(policyService.getEntityById(policyId)).thenReturn(newPolicy);
        when(visitorRepository.existsByPassportNumberHashAndIdNot(hashOf("P1234567"), id)).thenReturn(false);

        VisitorResponse response = visitorService.update(id, request);

        assertThat(response.insurerId()).isEqualTo(newInsurerId);
    }

    @Test
    void updateVisitorStatusAppliesAllowedTransitionAndPublishesEvent() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        existing.setVisitorStatus(VisitorStatus.PENDING);
        existing.setInsurerId(insurerId);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));

        visitorService.updateVisitorStatus(id, new VisitorStatusUpdate(VisitorStatus.ACTIVE));

        assertThat(existing.getVisitorStatus()).isEqualTo(VisitorStatus.ACTIVE);
        ArgumentCaptor<VisitorStatusChangedEvent> captor =
                ArgumentCaptor.forClass(VisitorStatusChangedEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().newStatus()).isEqualTo(VisitorStatus.ACTIVE);
    }

    @Test
    void updateVisitorStatusMintsCertificateSerialNumberOnFirstActivation() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        existing.setVisitorStatus(VisitorStatus.PENDING);
        existing.setInsurerId(insurerId);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));
        when(certificateSerialNumberGenerator.next("Minet Insurance")).thenReturn("MINET-2026-000001");

        VisitorResponse response = visitorService.updateVisitorStatus(id, new VisitorStatusUpdate(VisitorStatus.ACTIVE));

        assertThat(response.certificateSerialNumber()).isEqualTo("MINET-2026-000001");
        assertThat(existing.getCertificateSerialNumber()).isEqualTo("MINET-2026-000001");
    }

    @Test
    void updateVisitorStatusReactivationReusesExistingCertificateSerialNumber() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        existing.setVisitorStatus(VisitorStatus.SUSPENDED);
        existing.setInsurerId(insurerId);
        existing.setCertificateSerialNumber("MINET-2026-000042");
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));

        VisitorResponse response = visitorService.updateVisitorStatus(id, new VisitorStatusUpdate(VisitorStatus.ACTIVE));

        assertThat(response.certificateSerialNumber()).isEqualTo("MINET-2026-000042");
        verify(certificateSerialNumberGenerator, never()).next(anyString());
    }

    @Test
    void updateVisitorStatusRejectsInvalidTransition() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        existing.setVisitorStatus(VisitorStatus.DEACTIVATED);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> visitorService.updateVisitorStatus(
                id, new VisitorStatusUpdate(VisitorStatus.ACTIVE)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DEACTIVATED")
                .hasMessageContaining("ACTIVE");
        assertThat(existing.getVisitorStatus()).isEqualTo(VisitorStatus.DEACTIVATED);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void updateVisitorStatusRejectsSameStatus() {
        UUID id = UUID.randomUUID();
        Visitor existing = visitorMapper.toEntity(request);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> visitorService.updateVisitorStatus(
                id, new VisitorStatusUpdate(VisitorStatus.PENDING)))
                .isInstanceOf(IllegalStateException.class);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void updateVisitorStatusByPassportNumberAppliesAllowedTransitionAndPublishesEvent() {
        Visitor existing = visitorMapper.toEntity(request);
        existing.setVisitorStatus(VisitorStatus.PENDING);
        existing.setInsurerId(insurerId);
        when(visitorRepository.findByPassportNumberHash(hashOf("P1234567")))
                .thenReturn(Optional.of(existing));

        visitorService.updateVisitorStatusByPassportNumber(
                "P1234567", new VisitorStatusUpdate(VisitorStatus.ACTIVE));

        assertThat(existing.getVisitorStatus()).isEqualTo(VisitorStatus.ACTIVE);
        ArgumentCaptor<VisitorStatusChangedEvent> captor =
                ArgumentCaptor.forClass(VisitorStatusChangedEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().newStatus()).isEqualTo(VisitorStatus.ACTIVE);
    }

    @Test
    void updateVisitorStatusByPassportNumberRejectsInvalidTransition() {
        Visitor existing = visitorMapper.toEntity(request);
        existing.setVisitorStatus(VisitorStatus.DEACTIVATED);
        when(visitorRepository.findByPassportNumberHash(hashOf("P1234567")))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> visitorService.updateVisitorStatusByPassportNumber(
                "P1234567", new VisitorStatusUpdate(VisitorStatus.ACTIVE)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DEACTIVATED")
                .hasMessageContaining("ACTIVE");
        assertThat(existing.getVisitorStatus()).isEqualTo(VisitorStatus.DEACTIVATED);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void updateVisitorStatusByPassportNumberThrowsWhenVisitorUnknown() {
        when(visitorRepository.findByPassportNumberHash(hashOf("UNKNOWN")))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> visitorService.updateVisitorStatusByPassportNumber(
                "UNKNOWN", new VisitorStatusUpdate(VisitorStatus.ACTIVE)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void updateEntryExitByPassportNumberSetsEntryTimestampOnly() {
        Visitor existing = visitorMapper.toEntity(request);
        when(visitorRepository.findByPassportNumberHash(hashOf("P1234567")))
                .thenReturn(Optional.of(existing));
        Instant entry = Instant.parse("2026-08-01T10:00:00Z");

        VisitorResponse response = visitorService.updateEntryExitByPassportNumber(
                "P1234567", new VisitorEntryExitUpdate(entry, null));

        assertThat(response.entryTimestamp()).isEqualTo(entry);
        assertThat(response.exitTimestamp()).isNull();
    }

    @Test
    void updateEntryExitByPassportNumberSetsExitTimestampOnly() {
        Visitor existing = visitorMapper.toEntity(request);
        existing.setEntryTimestamp(Instant.parse("2026-08-01T10:00:00Z"));
        when(visitorRepository.findByPassportNumberHash(hashOf("P1234567")))
                .thenReturn(Optional.of(existing));
        Instant exit = Instant.parse("2026-08-10T10:00:00Z");

        VisitorResponse response = visitorService.updateEntryExitByPassportNumber(
                "P1234567", new VisitorEntryExitUpdate(null, exit));

        assertThat(response.entryTimestamp()).isEqualTo(Instant.parse("2026-08-01T10:00:00Z"));
        assertThat(response.exitTimestamp()).isEqualTo(exit);
    }

    @Test
    void updateEntryExitByPassportNumberRejectsBothTimestampsProvided() {
        assertThatThrownBy(() -> visitorService.updateEntryExitByPassportNumber(
                "P1234567", new VisitorEntryExitUpdate(Instant.now(), Instant.now())))
                .isInstanceOf(IllegalArgumentException.class);
        verify(visitorRepository, never()).findByPassportNumberHash(anyString());
    }

    @Test
    void updateEntryExitByPassportNumberRejectsNeitherTimestampProvided() {
        assertThatThrownBy(() -> visitorService.updateEntryExitByPassportNumber(
                "P1234567", new VisitorEntryExitUpdate(null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(visitorRepository, never()).findByPassportNumberHash(anyString());
    }

    @Test
    void updateEntryExitByPassportNumberThrowsWhenVisitorUnknown() {
        when(visitorRepository.findByPassportNumberHash(hashOf("UNKNOWN")))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> visitorService.updateEntryExitByPassportNumber(
                "UNKNOWN", new VisitorEntryExitUpdate(Instant.now(), null)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateVisitorStatusThrowsWhenVisitorUnknown() {
        UUID id = UUID.randomUUID();
        when(visitorRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> visitorService.updateVisitorStatus(
                id, new VisitorStatusUpdate(VisitorStatus.ACTIVE)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void findByEmailReturnsVisitorMatchingHash() {
        Visitor visitor = new Visitor();
        visitor.setId(UUID.randomUUID());
        when(visitorRepository.findFirstByEmailHashOrderByCreatedDateDesc(hashOf("jane.traveler@example.com")))
                .thenReturn(Optional.of(visitor));

        Optional<Visitor> found = visitorService.findByEmail("jane.traveler@example.com");

        assertThat(found).contains(visitor);
    }

    @Test
    void findByEmailReturnsEmptyWhenUnknown() {
        when(visitorRepository.findFirstByEmailHashOrderByCreatedDateDesc(hashOf("unknown@example.com")))
                .thenReturn(Optional.empty());

        assertThat(visitorService.findByEmail("unknown@example.com")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void listForExportMapsMatchingVisitors() {
        Visitor visitor = new Visitor();
        visitor.setId(UUID.randomUUID());
        visitor.setFullName("Jane Traveler");
        when(visitorRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Sort.class))).thenReturn(List.of(visitor));

        List<VisitorResponse> result = visitorService.listForExport(
                insurerId, VisitorStatus.ACTIVE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

        assertThat(result).hasSize(1);
        assertThat(result.get(0).fullName()).isEqualTo("Jane Traveler");
    }

    @Test
    void findIdsAwaitingActivationEmailReturnsIdsOfActiveUnemailedVisitors() {
        Visitor visitor = new Visitor();
        UUID id = UUID.randomUUID();
        visitor.setId(id);
        Instant after = Instant.now().minusSeconds(100);
        Instant before = Instant.now();
        when(visitorRepository.findByVisitorStatusAndActivationEmailSentAtIsNullAndCreatedDateBetween(
                eq(VisitorStatus.ACTIVE), eq(after), eq(before), any(Pageable.class)))
                .thenReturn(List.of(visitor));

        assertThat(visitorService.findIdsAwaitingActivationEmail(after, before, 10)).containsExactly(id);
    }

    @Test
    void markActivationEmailSentStampsTheVisitor() {
        UUID id = UUID.randomUUID();
        Visitor visitor = new Visitor();
        visitor.setId(id);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(visitor));

        visitorService.markActivationEmailSent(id);

        assertThat(visitor.getActivationEmailSentAt()).isNotNull();
        verify(visitorRepository).save(visitor);
    }

    private VisitorRequest requestFor(UUID policy, String passport) {
        return new VisitorRequest(policy, request.fullName(), passport, request.dateOfBirth(), request.gender(),
                request.nationality(), request.address(), request.email(), request.phoneNumber(), request.dateIn(),
                request.dateOut(), request.maritalStatus(), request.reasonForTravel(), request.facePhotoUrl(),
                null, null, null, null, null, null, null, null, null);
    }

    @Test
    void createBatchForBulkReadsEachPolicyAndInsurerOnceAndAllocatesSerialsInOneCall() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.findExistingPassportNumberHashes(any())).thenReturn(List.of());
        when(certificateSerialNumberGenerator.nextBatch(any())).thenReturn(List.of("MINET-2026-000001",
                "MINET-2026-000002", "MINET-2026-000003"));
        when(visitorRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<BulkCreateResult> results = visitorService.createBatchForBulk(
                List.of(requestFor(policyId, "P1"), requestFor(policyId, "P2"), requestFor(policyId, "P3")));

        assertThat(results).allSatisfy(r -> assertThat(r.error()).isNull());
        assertThat(results).extracting(r -> r.visitor().certificateSerialNumber())
                .containsExactly("MINET-2026-000001", "MINET-2026-000002", "MINET-2026-000003");
        assertThat(results).extracting(r -> r.visitor().insurerId()).containsOnly(insurerId);
        verify(policyService, org.mockito.Mockito.times(1)).getEntityById(policyId);
        verify(insurerRepository, org.mockito.Mockito.times(1)).findById(insurerId);
        verify(visitorRepository, org.mockito.Mockito.times(1)).findExistingPassportNumberHashes(any());
        verify(certificateSerialNumberGenerator).nextBatch(List.of("Minet Insurance", "Minet Insurance",
                "Minet Insurance"));
        verify(visitorRepository, never()).existsByPassportNumberHash(any());
        verify(visitorRepository, never()).save(any(Visitor.class));
        verify(visitorRepository).flush();
        verify(eventPublisher, never()).publishEvent(any(VisitorCreatedEvent.class));
    }

    @Test
    void bulkCreatedVisitorsAreStampedAsEmailedSoNoActivationEmailIsSent() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.findExistingPassportNumberHashes(any())).thenReturn(List.of());
        when(certificateSerialNumberGenerator.nextBatch(any())).thenReturn(List.of("MINET-2026-000001"));
        ArgumentCaptor<List<Visitor>> saved = ArgumentCaptor.forClass(List.class);
        when(visitorRepository.saveAll(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));

        visitorService.createBatchForBulk(List.of(requestFor(policyId, "P1")));

        assertThat(saved.getValue()).allSatisfy(v -> assertThat(v.getActivationEmailSentAt()).isNotNull());
    }

    @Test
    void singleBulkCreateIsStampedAsEmailedButNormalCreateIsNot() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.existsByPassportNumberHash(any())).thenReturn(false);
        ArgumentCaptor<Visitor> captor = ArgumentCaptor.forClass(Visitor.class);
        when(visitorRepository.save(captor.capture())).thenAnswer(invocation -> invocation.getArgument(0));

        visitorService.create(request);
        visitorService.createForBulk(request);

        assertThat(captor.getAllValues()).extracting(Visitor::getActivationEmailSentAt)
                .satisfies(ts -> {
                    assertThat(ts.get(0)).isNull();
                    assertThat(ts.get(1)).isNotNull();
                });
    }

    @Test
    void createBatchForBulkReportsBadRowsInTheirSlotWithoutAffectingTheOthers() {
        UUID unknownPolicy = UUID.randomUUID();
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(policyService.getEntityById(unknownPolicy))
                .thenThrow(new ResourceNotFoundException("Policy not found: " + unknownPolicy));
        when(visitorRepository.findExistingPassportNumberHashes(any())).thenReturn(List.of(hashOf("TAKEN")));
        when(certificateSerialNumberGenerator.nextBatch(any())).thenReturn(List.of("MINET-2026-000001"));
        when(visitorRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<BulkCreateResult> results = visitorService.createBatchForBulk(List.of(
                requestFor(unknownPolicy, "P1"),
                requestFor(policyId, "TAKEN"),
                requestFor(policyId, "P3"),
                requestFor(policyId, "P3")));

        assertThat(results.get(0).error()).isInstanceOf(ResourceNotFoundException.class);
        assertThat(results.get(1).error()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Visitor already exists with passport number: TAKEN");
        assertThat(results.get(2).error()).isNull();
        assertThat(results.get(2).visitor().passportNumber()).isEqualTo("P3");
        assertThat(results.get(3).error()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("P3");
        verify(eventPublisher, never()).publishEvent(any(VisitorCreatedEvent.class));
    }

    @Test
    void createBatchForBulkRejectsRowsOfAnInsurerWithNoQuota() {
        Insurer exhausted = new Insurer();
        exhausted.setId(insurerId);
        exhausted.setName("Minet Insurance");
        exhausted.setPolicyToken(0L);
        when(insurerRepository.findById(insurerId)).thenReturn(Optional.of(exhausted));
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.findExistingPassportNumberHashes(any())).thenReturn(List.of());
        when(certificateSerialNumberGenerator.nextBatch(any())).thenReturn(List.of());
        when(visitorRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<BulkCreateResult> results = visitorService.createBatchForBulk(
                List.of(requestFor(policyId, "P1"), requestFor(policyId, "P2")));

        assertThat(results).extracting(r -> r.error().getMessage())
                .containsOnly("Insurer 'Minet Insurance' has no available policies left");
        verify(eventPublisher, never()).publishEvent(any(VisitorCreatedEvent.class));
    }

    @Test
    void createBatchForBulkPropagatesADatabaseFailureSoTheCallerCanRetryRowByRow() {
        when(policyService.getEntityById(policyId)).thenReturn(samplePolicy());
        when(visitorRepository.findExistingPassportNumberHashes(any())).thenReturn(List.of());
        when(certificateSerialNumberGenerator.nextBatch(any())).thenReturn(List.of("MINET-2026-000001"));
        when(visitorRepository.saveAll(any()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("duplicate key"));

        assertThatThrownBy(() -> visitorService.createBatchForBulk(List.of(requestFor(policyId, "P1"))))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        verify(eventPublisher, never()).publishEvent(any(VisitorCreatedEvent.class));
    }

    @Test
    void getEntitiesByIdsLoadsThemInOneQueryAndSkipsTheQueryForNoIds() {
        UUID id = UUID.randomUUID();
        Visitor visitor = new Visitor();
        when(visitorRepository.findAllById(List.of(id))).thenReturn(List.of(visitor));

        assertThat(visitorService.getEntitiesByIds(List.of(id))).containsExactly(visitor);
        assertThat(visitorService.getEntitiesByIds(List.of())).isEmpty();
        verify(visitorRepository, org.mockito.Mockito.times(1)).findAllById(any());
    }

    @Test
    void markAllSentToMinetUpdatesInOneStatementAndIgnoresAnEmptyList() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID());

        visitorService.markAllSentToMinet(ids);
        visitorService.markAllSentToMinet(List.of());

        verify(visitorRepository, org.mockito.Mockito.times(1)).markSentToMinet(ids);
    }

    @Test
    void markSentToMinetSetsTheFlag() {
        UUID id = UUID.randomUUID();
        Visitor visitor = new Visitor();
        visitor.setId(id);
        when(visitorRepository.findById(id)).thenReturn(Optional.of(visitor));

        visitorService.markSentToMinet(id);

        assertThat(visitor.isSentToMinet()).isTrue();
        verify(visitorRepository).save(visitor);
    }

    @Test
    void countByInsurerForMonthFiltersOnRegistrationMonth() {
        Insurer insurer = new Insurer();
        insurer.setId(insurerId);
        insurer.setName("Minet Insurance");
        VisitorRepository.InsurerVisitorTotal row = new VisitorRepository.InsurerVisitorTotal() {
            public UUID getInsurerId() { return insurerId; }
            public long getTotal() { return 3; }
        };
        when(visitorRepository.countVisitorsGroupedByInsurerCreatedBetween(
                Instant.parse("2026-02-01T00:00:00Z"), Instant.parse("2026-03-01T00:00:00Z")))
                .thenReturn(List.of(row));
        when(insurerRepository.findAll()).thenReturn(List.of(insurer));

        assertThat(visitorService.countByInsurer(2, 2026))
                .containsExactly(new InsurerVisitorCount(insurerId, "Minet Insurance", 3));
    }

    @Test
    void countByInsurerRejectsInvalidMonthOrYearWithoutMonth() {
        assertThatThrownBy(() -> visitorService.countByInsurer(13, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> visitorService.countByInsurer(null, 2026))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void countByInsurerIncludesInsurersWithZeroVisitors() {
        UUID emptyInsurerId = UUID.randomUUID();
        Insurer withVisitors = new Insurer();
        withVisitors.setId(insurerId);
        withVisitors.setName("Minet Insurance");
        Insurer empty = new Insurer();
        empty.setId(emptyInsurerId);
        empty.setName("Empty Insurance");
        VisitorRepository.InsurerVisitorTotal row = new VisitorRepository.InsurerVisitorTotal() {
            public UUID getInsurerId() { return insurerId; }
            public long getTotal() { return 7; }
        };
        when(visitorRepository.countVisitorsGroupedByInsurer()).thenReturn(List.of(row));
        when(insurerRepository.findAll()).thenReturn(List.of(withVisitors, empty));

        List<InsurerVisitorCount> result = visitorService.countByInsurer(null, null);

        assertThat(result).containsExactly(
                new InsurerVisitorCount(insurerId, "Minet Insurance", 7),
                new InsurerVisitorCount(emptyInsurerId, "Empty Insurance", 0));
    }

    @Test
    void countByCountryGroupsNormalizedNationalities() {
        when(visitorRepository.findAllNationalities()).thenReturn(List.of("USA", "usa", " GBR ", "USA"));

        assertThat(visitorService.countByCountry(null, null, null)).containsExactly(
                new CountryVisitorCount("GBR", 1), new CountryVisitorCount("USA", 3));
    }

    @Test
    void countByCountryFiltersCaseInsensitivelyAndReturnsZeroRowWhenAbsent() {
        when(visitorRepository.findAllNationalities()).thenReturn(List.of("USA", "GBR"));

        assertThat(visitorService.countByCountry("usa", null, null))
                .containsExactly(new CountryVisitorCount("USA", 1));
        assertThat(visitorService.countByCountry("FRA", null, null))
                .containsExactly(new CountryVisitorCount("FRA", 0));
    }

    @Test
    void countByCountryForMonthFiltersOnRegistrationMonth() {
        when(visitorRepository.findNationalitiesCreatedBetween(
                Instant.parse("2026-02-01T00:00:00Z"), Instant.parse("2026-03-01T00:00:00Z")))
                .thenReturn(List.of("USA", "USA"));

        assertThat(visitorService.countByCountry("USA", 2, 2026))
                .containsExactly(new CountryVisitorCount("USA", 2));
    }

    @Test
    void countByCountryRejectsInvalidMonthOrYearWithoutMonth() {
        assertThatThrownBy(() -> visitorService.countByCountry("USA", 13, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> visitorService.countByCountry("USA", null, 2026))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nationalitiesByIdsMapsVisitorIdsToNationalityAndSkipsLookupWhenEmpty() {
        Visitor visitor = new Visitor();
        visitor.setId(UUID.randomUUID());
        visitor.setNationality("USA");
        when(visitorRepository.findAllById(List.of(visitor.getId()))).thenReturn(List.of(visitor));

        assertThat(visitorService.nationalitiesByIds(List.of(visitor.getId())))
                .containsExactlyEntriesOf(java.util.Map.of(visitor.getId(), "USA"));
        assertThat(visitorService.nationalitiesByIds(List.of())).isEmpty();
        verify(visitorRepository, never()).findAllById(List.of());
    }

    @Test
    void identitiesByIdsMapsVisitorIdsToNameAndPassportAndSkipsLookupWhenEmpty() {
        Visitor visitor = new Visitor();
        visitor.setId(UUID.randomUUID());
        visitor.setFullName("Jane Doe");
        visitor.setPassportNumber("P1234567");
        when(visitorRepository.findAllById(List.of(visitor.getId()))).thenReturn(List.of(visitor));

        assertThat(visitorService.identitiesByIds(List.of(visitor.getId())))
                .containsExactlyEntriesOf(java.util.Map.of(visitor.getId(),
                        new com.travel.insurance.visitor.dto.VisitorIdentity("Jane Doe", "P1234567")));
        assertThat(visitorService.identitiesByIds(List.of())).isEmpty();
    }

    private static VisitorRepository.AgeVisitorTotal ageTotal(Integer age, long total) {
        return new VisitorRepository.AgeVisitorTotal() {
            public Integer getAge() { return age; }
            public long getTotal() { return total; }
        };
    }

    private static VisitorRepository.InsurerAgeVisitorTotal insurerAgeTotal(UUID insurerId, Integer age, long total) {
        return new VisitorRepository.InsurerAgeVisitorTotal() {
            public UUID getInsurerId() { return insurerId; }
            public Integer getAge() { return age; }
            public long getTotal() { return total; }
        };
    }

    @Test
    void countByAgeGroupBucketsOnBoundaries() {
        when(visitorRepository.countVisitorsGroupedByAge()).thenReturn(List.of(
                ageTotal(0, 1), ageTotal(2, 1),      // 0-2
                ageTotal(3, 1), ageTotal(17, 1),     // 3-17
                ageTotal(18, 1), ageTotal(70, 1),    // 18+
                ageTotal(null, 5)));                 // Unknown

        List<AgeGroupVisitorCount> result = visitorService.countByAgeGroup();

        assertThat(result).containsExactly(
                new AgeGroupVisitorCount("0-2", 2),
                new AgeGroupVisitorCount("3-17", 2),
                new AgeGroupVisitorCount("18+", 2),
                new AgeGroupVisitorCount("Unknown", 5));
    }

    @Test
    void countByAgeGroupReturnsAllGroupsWhenNoVisitors() {
        when(visitorRepository.countVisitorsGroupedByAge()).thenReturn(List.of());

        assertThat(visitorService.countByAgeGroup()).containsExactly(
                new AgeGroupVisitorCount("0-2", 0),
                new AgeGroupVisitorCount("3-17", 0),
                new AgeGroupVisitorCount("18+", 0),
                new AgeGroupVisitorCount("Unknown", 0));
    }

    @Test
    void countByInsurerAndAgeGroupFiltersByInclusiveDateRange() {
        Insurer minet = new Insurer();
        minet.setId(insurerId);
        minet.setName("Minet Insurance");
        java.time.Instant from = java.time.LocalDate.of(2026, 11, 2).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        java.time.Instant to = java.time.LocalDate.of(2026, 11, 9).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        when(visitorRepository.countVisitorsGroupedByInsurerAndAgeCreatedBetween(from, to))
                .thenReturn(List.of(insurerAgeTotal(insurerId, 30, 4)));
        when(insurerRepository.findAll()).thenReturn(List.of(minet));

        List<InsurerAgeGroupVisitorCount> result = visitorService.countByInsurerAndAgeGroup(
                null, null, java.time.LocalDate.of(2026, 11, 2), java.time.LocalDate.of(2026, 11, 8));

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().totalVisitors()).isEqualTo(4);
        verify(visitorRepository, never()).countVisitorsGroupedByInsurerAndAge();
    }

    @Test
    void countByInsurerAndAgeGroupFiltersByMonth() {
        when(insurerRepository.findAll()).thenReturn(List.of());
        java.time.Instant from = java.time.LocalDate.of(2026, 2, 1).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        java.time.Instant to = java.time.LocalDate.of(2026, 3, 1).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        when(visitorRepository.countVisitorsGroupedByInsurerAndAgeCreatedBetween(from, to)).thenReturn(List.of());

        visitorService.countByInsurerAndAgeGroup(2, 2026, null, null);

        verify(visitorRepository).countVisitorsGroupedByInsurerAndAgeCreatedBetween(from, to);
    }

    @Test
    void countByInsurerAndAgeGroupRejectsInvalidPeriods() {
        assertThatThrownBy(() -> visitorService.countByInsurerAndAgeGroup(13, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> visitorService.countByInsurerAndAgeGroup(null, 2026, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> visitorService.countByInsurerAndAgeGroup(null, null, java.time.LocalDate.of(2026, 1, 1), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> visitorService.countByInsurerAndAgeGroup(
                null, null, java.time.LocalDate.of(2026, 2, 1), java.time.LocalDate.of(2026, 1, 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void countByInsurerAndAgeGroupBucketsPerInsurer() {
        UUID emptyInsurerId = UUID.randomUUID();
        Insurer minet = new Insurer();
        minet.setId(insurerId);
        minet.setName("Minet Insurance");
        Insurer empty = new Insurer();
        empty.setId(emptyInsurerId);
        empty.setName("Empty Insurance");
        when(visitorRepository.countVisitorsGroupedByInsurerAndAge()).thenReturn(List.of(
                insurerAgeTotal(insurerId, 2, 1),
                insurerAgeTotal(insurerId, 3, 1),
                insurerAgeTotal(insurerId, 18, 1),
                insurerAgeTotal(insurerId, null, 2)));
        when(insurerRepository.findAll()).thenReturn(List.of(minet, empty));

        List<InsurerAgeGroupVisitorCount> result = visitorService.countByInsurerAndAgeGroup(null, null, null, null);

        assertThat(result).containsExactly(
                new InsurerAgeGroupVisitorCount(insurerId, "Minet Insurance", List.of(
                        new AgeGroupVisitorCount("0-2", 1),
                        new AgeGroupVisitorCount("3-17", 1),
                        new AgeGroupVisitorCount("18+", 1),
                        new AgeGroupVisitorCount("Unknown", 2)), 5),
                new InsurerAgeGroupVisitorCount(emptyInsurerId, "Empty Insurance", List.of(
                        new AgeGroupVisitorCount("0-2", 0),
                        new AgeGroupVisitorCount("3-17", 0),
                        new AgeGroupVisitorCount("18+", 0),
                        new AgeGroupVisitorCount("Unknown", 0)), 0));
    }

    private static VisitorRepository.InsurerRegistration registration(UUID insurer, Instant createdDate) {
        VisitorRepository.InsurerRegistration row = org.mockito.Mockito.mock(VisitorRepository.InsurerRegistration.class);
        when(row.getInsurerId()).thenReturn(insurer);
        when(row.getCreatedDate()).thenReturn(createdDate);
        return row;
    }

    @Test
    void trendByInsurerReturnsTwelveMonthlyBucketsWithZeroFilledInsurers() {
        UUID emptyInsurerId = UUID.randomUUID();
        Insurer minet = new Insurer();
        minet.setId(insurerId);
        minet.setName("Minet Insurance");
        Insurer empty = new Insurer();
        empty.setId(emptyInsurerId);
        empty.setName("Empty Insurance");
        when(insurerRepository.findAll()).thenReturn(List.of(minet, empty));
        Instant now = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);
        List<VisitorRepository.InsurerRegistration> rows =
                List.of(registration(insurerId, now), registration(insurerId, now));
        when(visitorRepository.findInsurerRegistrationsCreatedBetween(any(), any(), eq(null))).thenReturn(rows);

        List<InsurerVisitorTrendBucket> result = visitorService.trendByInsurer(TrendPeriod.MONTHLY, null);

        assertThat(result).hasSize(12);
        InsurerVisitorTrendBucket last = result.get(11);
        assertThat(last.periodStart()).isEqualTo(LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1));
        assertThat(last.insurers()).containsExactly(
                new InsurerVisitorCount(insurerId, "Minet Insurance", 2),
                new InsurerVisitorCount(emptyInsurerId, "Empty Insurance", 0));
        assertThat(result.get(0).insurers()).extracting(InsurerVisitorCount::totalVisitors).containsOnly(0L);
    }

    @Test
    void trendByInsurerYearlyReturnsFiveBuckets() {
        when(insurerRepository.findAll()).thenReturn(List.of());
        when(visitorRepository.findInsurerRegistrationsCreatedBetween(any(), any(), eq(null))).thenReturn(List.of());

        assertThat(visitorService.trendByInsurer(TrendPeriod.YEARLY, null)).hasSize(5);
    }

    @Test
    void trendByInsurerDefaultsToMonthlyAndWeeklyStartsOnMonday() {
        when(insurerRepository.findAll()).thenReturn(List.of());
        when(visitorRepository.findInsurerRegistrationsCreatedBetween(any(), any(), eq(null))).thenReturn(List.of());

        assertThat(visitorService.trendByInsurer(null, null)).hasSize(12);
        List<InsurerVisitorTrendBucket> weekly = visitorService.trendByInsurer(TrendPeriod.WEEKLY, null);
        assertThat(weekly).hasSize(12);
        assertThat(weekly.get(0).periodStart().getDayOfWeek()).isEqualTo(java.time.DayOfWeek.MONDAY);
        assertThat(weekly.get(0).periodEnd()).isEqualTo(weekly.get(0).periodStart().plusDays(6));
    }

    @Test
    void trendByInsurerUnknownInsurerThrowsNotFound() {
        when(insurerRepository.findAll()).thenReturn(List.of());

        assertThatThrownBy(() -> visitorService.trendByInsurer(TrendPeriod.MONTHLY, UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void trendByInsurerInsurerUserIsScopedToOwnInsurer() {
        UUID orgId = UUID.randomUUID();
        UUID otherInsurerId = UUID.randomUUID();
        Insurer own = new Insurer();
        own.setId(insurerId);
        own.setName("Own Insurance");
        Insurer other = new Insurer();
        other.setId(otherInsurerId);
        other.setName("Other Insurance");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        new com.travel.insurance.common.util.AuthenticatedUser(UUID.randomUUID(), orgId, "INSURER_USER"),
                        null, List.of()));
        try {
            when(insurerRepository.findFirstByOrganizationId(orgId)).thenReturn(Optional.of(own));
            when(insurerRepository.findAll()).thenReturn(List.of(own, other));
            when(visitorRepository.findInsurerRegistrationsCreatedBetween(any(), any(), eq(insurerId)))
                    .thenReturn(List.of());

            List<InsurerVisitorTrendBucket> result =
                    visitorService.trendByInsurer(TrendPeriod.MONTHLY, otherInsurerId);

            assertThat(result).hasSize(12);
            assertThat(result).allSatisfy(bucket -> assertThat(bucket.insurers())
                    .extracting(InsurerVisitorCount::insurerId).containsExactly(insurerId));
            verify(visitorRepository, never())
                    .findInsurerRegistrationsCreatedBetween(any(), any(), eq(otherInsurerId));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void trendByInsurerInsurerUserWithoutInsurerGetsEmptyTrend() {
        UUID orgId = UUID.randomUUID();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        new com.travel.insurance.common.util.AuthenticatedUser(UUID.randomUUID(), orgId, "INSURER_USER"),
                        null, List.of()));
        try {
            when(insurerRepository.findFirstByOrganizationId(orgId)).thenReturn(Optional.empty());

            assertThat(visitorService.trendByInsurer(TrendPeriod.MONTHLY, null)).isEmpty();
            verifyNoInteractions(visitorRepository);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void trendByInsurerAdminMayFilterByAnyInsurer() {
        UUID otherInsurerId = UUID.randomUUID();
        Insurer other = new Insurer();
        other.setId(otherInsurerId);
        other.setName("Other Insurance");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        new com.travel.insurance.common.util.AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "ADMIN"),
                        null, List.of()));
        try {
            when(insurerRepository.findAll()).thenReturn(List.of(other));
            when(visitorRepository.findInsurerRegistrationsCreatedBetween(any(), any(), eq(otherInsurerId)))
                    .thenReturn(List.of());

            assertThat(visitorService.trendByInsurer(TrendPeriod.YEARLY, otherInsurerId)).hasSize(5);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private VisitorServiceImpl serviceWithDataStart(LocalDate dataStartDate) {
        return new VisitorServiceImpl(
                visitorRepository, visitorMapper, policyService, insurerRepository, eventPublisher,
                blindIndexService, certificateSerialNumberGenerator, trendProperties(dataStartDate));
    }

    @Test
    void trendByInsurerStartsAtTheBucketContainingTheDataStartDate() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        when(insurerRepository.findAll()).thenReturn(List.of());
        when(visitorRepository.findInsurerRegistrationsCreatedBetween(any(), any(), eq(null))).thenReturn(List.of());
        // Mid-month start two months back: the monthly window opens on that month's 1st (3 buckets)...
        LocalDate dataStart = today.minusMonths(2).withDayOfMonth(15);
        VisitorServiceImpl service = serviceWithDataStart(dataStart);

        List<InsurerVisitorTrendBucket> monthly = service.trendByInsurer(TrendPeriod.MONTHLY, null);
        assertThat(monthly).hasSize(3);
        assertThat(monthly.get(0).periodStart()).isEqualTo(dataStart.withDayOfMonth(1));
        assertThat(monthly.get(2).periodStart()).isEqualTo(today.withDayOfMonth(1));

        // ...and the weekly window opens on the Monday of the week containing it, ending with the current week.
        List<InsurerVisitorTrendBucket> weekly = service.trendByInsurer(TrendPeriod.WEEKLY, null);
        assertThat(weekly.get(0).periodStart())
                .isEqualTo(dataStart.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)));
        assertThat(weekly).hasSizeLessThanOrEqualTo(12);
    }

    @Test
    void trendByInsurerYearlyStartsAtTheDataStartYear() {
        when(insurerRepository.findAll()).thenReturn(List.of());
        when(visitorRepository.findInsurerRegistrationsCreatedBetween(any(), any(), eq(null))).thenReturn(List.of());
        int year = LocalDate.now(ZoneOffset.UTC).getYear();

        List<InsurerVisitorTrendBucket> yearly =
                serviceWithDataStart(LocalDate.of(year, 10, 5)).trendByInsurer(TrendPeriod.YEARLY, null);

        assertThat(yearly).hasSize(1);
        assertThat(yearly.get(0).periodStart()).isEqualTo(LocalDate.of(year, 1, 1));
    }

    @Test
    void trendByInsurerKeepsCurrentBucketWhenDataStartIsInTheFuture() {
        when(insurerRepository.findAll()).thenReturn(List.of());
        when(visitorRepository.findInsurerRegistrationsCreatedBetween(any(), any(), eq(null))).thenReturn(List.of());

        List<InsurerVisitorTrendBucket> monthly = serviceWithDataStart(LocalDate.now(ZoneOffset.UTC).plusYears(1))
                .trendByInsurer(TrendPeriod.MONTHLY, null);

        assertThat(monthly).hasSize(1);
        assertThat(monthly.get(0).periodStart()).isEqualTo(LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1));
    }
}

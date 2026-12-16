package com.travel.insurance.publicpurchase;

import java.util.Locale;
import com.travel.insurance.visitor.TravellerCategory;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import com.travel.insurance.cellulant.CellulantClientException;
import com.travel.insurance.cellulant.CellulantCheckoutService;
import com.travel.insurance.cellulant.dto.CellulantPaymentStatus;
import com.travel.insurance.cellulant.dto.CheckoutLinkRequest;
import com.travel.insurance.cellulant.dto.CheckoutLinkResponse;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.config.CellulantProperties;
import com.travel.insurance.config.PublicPurchaseProperties;
import com.travel.insurance.document.DocumentService;
import com.travel.insurance.document.DocumentType;
import com.travel.insurance.document.dto.DocumentResponse;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackAck;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackPayload;
import com.travel.insurance.publicpurchase.dto.EtaCheckRequest;
import com.travel.insurance.publicpurchase.dto.EtaCheckResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStatusResponse;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationRequest;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationResponse;
import com.travel.insurance.insurer.Insurer;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.insurer.dto.InsurerResponse;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.policy.PolicyStatus;
import com.travel.insurance.policy.dto.PolicyResponse;
import com.travel.insurance.visitor.Gender;
import com.travel.insurance.visitor.MaritalStatus;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.VisitorStatus;
import com.travel.insurance.visitor.dto.PublicPurchaseDetails;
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
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PublicPurchaseServiceImplTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0};

    @Mock
    private PurchaseApplicationRepository applicationRepository;
    @Mock
    private PurchasePaymentAttemptRepository attemptRepository;
    @Mock
    private VisitorService visitorService;
    @Mock
    private PolicyService policyService;
    @Mock
    private InsurerService insurerService;
    @Mock
    private DocumentService documentService;
    @Mock
    private CellulantCheckoutService cellulantCheckoutService;
    @Mock
    private EtaVerificationClient etaClient;
    @Mock
    private MrzVerifier mrzVerifier;
    @Mock
    private TransactionTemplate transactionTemplate;

    private final PublicPurchaseProperties properties = new PublicPurchaseProperties();
    private final CellulantProperties cellulantProperties = new CellulantProperties();
    private final UploadedFileValidator fileValidator = new UploadedFileValidator();

    private PublicPurchaseServiceImpl service;

    private final UUID policyId = UUID.randomUUID();
    private final UUID visitorId = UUID.randomUUID();
    private final UUID applicationId = UUID.randomUUID();
    private final LocalDate dateIn = LocalDate.now().plusDays(30);
    private final MockMultipartFile bioPage = new MockMultipartFile("b", "b.png", "image/png", PNG);
    private final MockMultipartFile face = new MockMultipartFile("f", "f.jpg", "image/jpeg", JPEG);

    @BeforeEach
    void setUp() {
        properties.setPolicyId(policyId);
        properties.setPaymentCurrency("USD");
        cellulantProperties.setVerifyCallbacks(true);
        service = new PublicPurchaseServiceImpl(properties, cellulantProperties, applicationRepository,
                attemptRepository, visitorService, policyService, insurerService, documentService, cellulantCheckoutService, etaClient,
                mrzVerifier, fileValidator, transactionTemplate);

        when(transactionTemplate.execute(any())).thenAnswer(
                invocation -> ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null));
        when(etaClient.verify(anyString(), anyString())).thenReturn(new EtaVerificationClient.EtaResult(true, "KE-ETA-1"));
        when(visitorService.findIdByPassportNumber(anyString())).thenReturn(Optional.empty());
        when(visitorService.createPendingForPublicPurchase(any(), any())).thenReturn(visitorResponse());
        when(documentService.storeVisitorFile(any(), any(), anyString(), anyString(), any()))
                .thenAnswer(invocation -> documentResponse());
        when(applicationRepository.save(any(PurchaseApplication.class))).thenAnswer(invocation -> {
            PurchaseApplication saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(applicationId);
            }
            return saved;
        });
        when(attemptRepository.save(any(PurchasePaymentAttempt.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(applicationRepository.existsByReference(anyString())).thenReturn(false);
    }

    private VisitorResponse visitorResponse() {
        return new VisitorResponse(visitorId, policyId, UUID.randomUUID(), "Jane Mary Doe", "A1234567",
                null, null, null, null, null, "jane@example.com", "+447700900123", null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null,
                Instant.now(), Instant.now(), null);
    }

    private DocumentResponse documentResponse() {
        return new DocumentResponse(UUID.randomUUID(), null, visitorId, null, "f.jpg", "image/jpeg", 1, 1L,
                "sha", List.of(), null, Instant.now());
    }

    private PurchaseApplicationRequest request() {
        return request("GBR", "A1234567", LocalDate.of(1990, 2, 14), Gender.FEMALE, false, null);
    }

    private PurchaseApplicationRequest request(String nationality, String passport, LocalDate dob, Gender gender,
                                               boolean verified, String mrz) {
        return new PurchaseApplicationRequest("Jane Mary Doe", passport, dateIn.plusYears(2), nationality, dob,
                gender, MaritalStatus.SINGLE, "jane@example.com", "+447700900123", "12 Example Street, London",
                dateIn, dateIn.plusDays(14), "TOURISM", "Asthma", "John Doe", "+447700900456", null, verified, mrz,
                "en", null, null);
    }

    private PurchaseApplication application(PurchaseApplicationStatus status) {
        PurchaseApplication application = new PurchaseApplication();
        application.setId(applicationId);
        application.setVisitorId(visitorId);
        application.setReference("VIS-123456");
        application.setAmount(new BigDecimal("44.00"));
        application.setCurrency("USD");
        application.setStatus(status);
        application.setExpiresAt(Instant.now().plus(1, ChronoUnit.HOURS));
        return application;
    }

    // ---- eTA check -------------------------------------------------------------------------------------

    @Test
    void etaCheckIsPaidForEacNationalitiesWithoutCallingTheClient() {
        EtaCheckResponse response = service.checkEta(new EtaCheckRequest("A1234567", "uga"));

        assertThat(response.status()).isEqualTo(EtaStatus.PAID);
        assertThat(response.etaReference()).isNull();
        verifyNoInteractions(etaClient);
    }

    @Test
    void etaCheckReportsPaidWithReferenceOrNotFound() {
        assertThat(service.checkEta(new EtaCheckRequest("a1234567", "GBR")))
                .isEqualTo(new EtaCheckResponse(EtaStatus.PAID, "KE-ETA-1"));
        verify(etaClient).verify("A1234567", "GBR");

        when(etaClient.verify(anyString(), anyString())).thenReturn(new EtaVerificationClient.EtaResult(false, null));
        assertThat(service.checkEta(new EtaCheckRequest("A1234567", "GBR")))
                .isEqualTo(new EtaCheckResponse(EtaStatus.NOT_FOUND, null));
    }

    @Test
    void etaCheckNeverReturnsPaidWhenTheSourceFails() {
        when(etaClient.verify(anyString(), anyString())).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> service.checkEta(new EtaCheckRequest("A1234567", "GBR")))
                .isInstanceOf(EtaServiceUnavailableException.class);
    }

    // ---- create application ---------------------------------------------------------------------------

    @Test
    void createApplicationStoresAPendingVisitorFilesAndAnApplication() {
        PurchaseApplicationResponse response = service.createApplication(
                request("gbr", " a1234567 ", LocalDate.of(1990, 2, 14), Gender.FEMALE, false, null), bioPage, face);

        assertThat(response.applicationId()).isEqualTo(applicationId);
        assertThat(response.reference()).matches("VIS-\\d{6}");
        assertThat(response.status()).isEqualTo(PurchaseApplicationStatus.PENDING_PAYMENT);
        assertThat(response.amount()).isEqualByComparingTo("44.00");
        assertThat(response.currency()).isEqualTo("USD");

        ArgumentCaptor<VisitorRequest> visitorRequest = ArgumentCaptor.forClass(VisitorRequest.class);
        ArgumentCaptor<PublicPurchaseDetails> details = ArgumentCaptor.forClass(PublicPurchaseDetails.class);
        verify(visitorService).createPendingForPublicPurchase(visitorRequest.capture(), details.capture());
        assertThat(visitorRequest.getValue().policyId()).isEqualTo(policyId);
        assertThat(visitorRequest.getValue().passportNumber()).isEqualTo("A1234567");
        assertThat(visitorRequest.getValue().nationality()).isEqualTo("GBR");
        assertThat(visitorRequest.getValue().etaReference()).isEqualTo("KE-ETA-1");
        assertThat(details.getValue().passportVerified()).isFalse();
        assertThat(details.getValue().passportMrz()).isNull();
        assertThat(details.getValue().locale()).isEqualTo("en");
        verify(documentService).storeVisitorFile(eq(visitorId), eq(DocumentType.FACE_PHOTO), eq("face-photo.jpg"),
                eq("image/jpeg"), any());
        verify(documentService).storeVisitorFile(eq(visitorId), eq(DocumentType.PASSPORT_BIO_PAGE),
                eq("passport-bio-page.png"), eq("image/png"), any());
        verify(visitorService).attachPublicPurchaseFiles(eq(visitorId), anyString(), anyString());

        ArgumentCaptor<PurchaseApplication> saved = ArgumentCaptor.forClass(PurchaseApplication.class);
        verify(applicationRepository).save(saved.capture());
        assertThat(saved.getValue().getVisitorId()).isEqualTo(visitorId);
        assertThat(saved.getValue().getExpiresAt()).isAfter(Instant.now().plus(23, ChronoUnit.HOURS));
    }

    @Test
    void premiumIsTwentyTwoForAMinorAndFortyFourFromTheEighteenthBirthdayOnArrival() {
        PurchaseApplicationResponse minor = service.createApplication(
                request("GBR", "A1234567", dateIn.minusYears(18).plusDays(1), Gender.MALE, false, null), bioPage, face);
        PurchaseApplicationResponse adult = service.createApplication(
                request("GBR", "A1234567", dateIn.minusYears(18), Gender.MALE, false, null), bioPage, face);

        assertThat(minor.amount()).isEqualByComparingTo("22.00");
        assertThat(adult.amount()).isEqualByComparingTo("44.00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"UGA", "TZA", "RWA", "BDI", "SSD", "COD"})
    void eastAfricanPartnerStateNationalsAreExemptAndCannotBuy(String nationality) {
        assertThatThrownBy(() -> service.createApplication(
                request(nationality, "A1234567", LocalDate.of(1990, 2, 14), Gender.FEMALE, false, null), bioPage, face))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exempt");
        verifyNoInteractions(visitorService, etaClient);
    }

    private PurchaseApplicationRequest exemptionRequest(String nationality, int stayDays, PassportType passportType,
                                                        TravellerCategory category) {
        PurchaseApplicationRequest b = request(nationality, "A1234567", LocalDate.of(1990, 2, 14), Gender.FEMALE,
                false, null);
        return new PurchaseApplicationRequest(b.fullName(), b.passportNumber(), b.dateIn().plusYears(3),
                b.nationality(), b.dateOfBirth(), b.gender(), b.maritalStatus(), b.email(), b.phoneNumber(),
                b.address(), b.dateIn(), b.dateIn().plusDays(stayDays), b.reasonForTravel(), b.underlyingConditions(),
                b.nextOfKinName(), b.nextOfKinPhone(), b.etaReference(), b.passportVerified(), b.passportMrz(),
                b.locale(), passportType, category);
    }

    @ParameterizedTest
    @CsvSource({"IRN,DIPLOMATIC", "IRN,SERVICE", "TUR,SPECIAL", "TUR,OFFICIAL", "BRA,OFFICIAL", "IND,SERVICE",
            "CHN,DIPLOMATIC"})
    void exemptPassportTypesCannotBuy(String nationality, PassportType type) {
        assertThatThrownBy(() -> service.createApplication(exemptionRequest(nationality, 10, type, null), bioPage, face))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("passport are exempt");
        verifyNoInteractions(visitorService, etaClient);
    }

    @ParameterizedTest
    @CsvSource({"IRN,OFFICIAL", "IRN,ORDINARY", "CHN,SPECIAL", "IND,ORDINARY", "GBR,DIPLOMATIC"})
    void otherPassportTypesStillBuyAndNeedAnEta(String nationality, PassportType type) {
        service.createApplication(exemptionRequest(nationality, 10, type, null), bioPage, face);

        verify(etaClient).verify("A1234567", nationality);
    }

    @ParameterizedTest
    @CsvSource({"GHA,90", "ZAF,14", "NGA,30", "SGP,1", "BRB,90", "TUN,45"})
    void shortStayExemptNationalitiesBuyWithoutAnEta(String nationality, int stayDays) {
        properties.getEta().setEnforce(true);
        service.createApplication(exemptionRequest(nationality, stayDays, null, null), bioPage, face);

        verifyNoInteractions(etaClient);
    }

    @ParameterizedTest
    @CsvSource({"GHA,91", "ZAF,180", "SOM,10"})
    void longerStaysAndSomaliaNeedAnEta(String nationality, int stayDays) {
        service.createApplication(exemptionRequest(nationality, stayDays, null, null), bioPage, face);

        verify(etaClient).verify("A1234567", nationality);
    }

    @ParameterizedTest
    @EnumSource(TravellerCategory.class)
    void declaredSpecialCategoriesBuyWithoutAnEtaAndAreRecorded(TravellerCategory category) {
        properties.getEta().setEnforce(true);
        service.createApplication(exemptionRequest("GBR", 60, null, category), bioPage, face);

        verifyNoInteractions(etaClient);
        ArgumentCaptor<PublicPurchaseDetails> details = ArgumentCaptor.forClass(PublicPurchaseDetails.class);
        verify(visitorService).createPendingForPublicPurchase(any(), details.capture());
        assertThat(details.getValue().travellerCategory()).isEqualTo(category);
    }

    @Test
    void aReEntryPassOnlyWaivesTheEtaForThreeMonths() {
        service.createApplication(exemptionRequest("GBR", 120, null, TravellerCategory.RE_ENTRY_PASS), bioPage, face);

        verify(etaClient).verify("A1234567", "GBR");
    }

    @Test
    void somaliaIsNotAnExemptNationalityInTheEtaCheck() {
        service.checkEta(new EtaCheckRequest("A1234567", "SOM"));

        verify(etaClient).verify("A1234567", "SOM");
    }

    @Test
    void theShortStayListIsComplete() {
        assertThat(InboundExemptions.ETA_EXEMPT_SHORT_STAY_NATIONALITIES).hasSize(71)
                .allSatisfy(code -> assertThat(Locale.getISOCountries(Locale.IsoCountryCode.PART1_ALPHA3)).contains(code));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GBR", "USA"})
    void otherNationalitiesStillNeedAnEta(String nationality) {
        service.createApplication(request(nationality, "A1234567", LocalDate.of(1990, 2, 14), Gender.FEMALE, false, null),
                bioPage, face);

        verify(etaClient).verify("A1234567", nationality);
        verify(visitorService).createPendingForPublicPurchase(any(), any());
    }

    @Test
    void rejectsKenyanPassports() {
        assertThatThrownBy(() -> service.createApplication(
                request("KEN", "A1234567", LocalDate.of(1990, 2, 14), Gender.FEMALE, false, null), bioPage, face))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Kenyan");
        verify(visitorService, never()).createPendingForPublicPurchase(any(), any());
    }

    @Test
    void savesNothingWhenThereIsNoPaidEtaAndEnforcementIsOn() {
        properties.getEta().setEnforce(true);
        when(etaClient.verify(anyString(), anyString())).thenReturn(new EtaVerificationClient.EtaResult(false, null));

        assertThatThrownBy(() -> service.createApplication(request(), bioPage, face))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("eTA");
        verify(visitorService, never()).createPendingForPublicPurchase(any(), any());
        verifyNoInteractions(documentService);
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void savesNothingWhenTheEtaSourceIsDownAndEnforcementIsOn() {
        properties.getEta().setEnforce(true);
        when(etaClient.verify(anyString(), anyString())).thenThrow(new EtaServiceUnavailableException("down"));

        assertThatThrownBy(() -> service.createApplication(request(), bioPage, face))
                .isInstanceOf(EtaServiceUnavailableException.class);
        verify(visitorService, never()).createPendingForPublicPurchase(any(), any());
    }

    @Test
    void aMissingOrUnavailableEtaDoesNotBlockWhenNotEnforced() {
        when(etaClient.verify(anyString(), anyString())).thenReturn(new EtaVerificationClient.EtaResult(false, null));
        service.createApplication(request(), bioPage, face);

        when(etaClient.verify(anyString(), anyString())).thenThrow(new EtaServiceUnavailableException("down"));
        service.createApplication(request(), bioPage, face);

        ArgumentCaptor<VisitorRequest> visitorRequest = ArgumentCaptor.forClass(VisitorRequest.class);
        verify(visitorService, org.mockito.Mockito.times(2))
                .createPendingForPublicPurchase(visitorRequest.capture(), any());
        assertThat(visitorRequest.getAllValues()).allSatisfy(r -> assertThat(r.etaReference()).isNull());
    }

    @Test
    void rejectsInvalidSubmissions() {
        PurchaseApplicationRequest base = request();
        assertThatThrownBy(() -> service.createApplication(request("GBR", "ab1", base.dateOfBirth(), Gender.FEMALE,
                false, null), bioPage, face)).hasMessageContaining("Passport number");
        assertThatThrownBy(() -> service.createApplication(request("GBR", "A1234567", LocalDate.of(1899, 12, 31),
                Gender.FEMALE, false, null), bioPage, face)).hasMessageContaining("Date of birth");
        assertThatThrownBy(() -> service.createApplication(request("GBR", "A1234567", base.dateOfBirth(),
                Gender.OTHER, false, null), bioPage, face)).hasMessageContaining("Gender");
        assertThatThrownBy(() -> service.createApplication(new PurchaseApplicationRequest(base.fullName(),
                base.passportNumber(), dateIn.plusMonths(6).minusDays(1), "GBR", base.dateOfBirth(), base.gender(),
                base.maritalStatus(), base.email(), base.phoneNumber(), base.address(), dateIn, dateIn.plusDays(5),
                "TOURISM", null, null, null, null, false, null, "en", null, null), bioPage, face))
                .hasMessageContaining("6 months");
        assertThatThrownBy(() -> service.createApplication(new PurchaseApplicationRequest(base.fullName(),
                base.passportNumber(), base.passportExpiryDate(), "GBR", base.dateOfBirth(), base.gender(),
                base.maritalStatus(), base.email(), base.phoneNumber(), base.address(), dateIn, dateIn,
                "TOURISM", null, null, null, null, false, null, "en", null, null), bioPage, face))
                .hasMessageContaining("Departure");
        assertThatThrownBy(() -> service.createApplication(new PurchaseApplicationRequest(base.fullName(),
                base.passportNumber(), base.passportExpiryDate(), "GBR", base.dateOfBirth(), base.gender(),
                base.maritalStatus(), base.email(), "0700000000", base.address(), dateIn, dateIn.plusDays(5),
                "TOURISM", null, null, null, null, false, null, "en", null, null), bioPage, face))
                .hasMessageContaining("international format");
        assertThatThrownBy(() -> service.createApplication(new PurchaseApplicationRequest(base.fullName(),
                base.passportNumber(), base.passportExpiryDate(), "GBR", base.dateOfBirth(), base.gender(),
                base.maritalStatus(), base.email(), base.phoneNumber(), base.address(), LocalDate.now().minusDays(1),
                LocalDate.now().plusDays(5), "TOURISM", null, null, null, null, false, null, "en", null, null), bioPage, face))
                .hasMessageContaining("Arrival");
        assertThatThrownBy(() -> service.createApplication(new PurchaseApplicationRequest(base.fullName(),
                base.passportNumber(), base.passportExpiryDate(), "GBR", base.dateOfBirth(), base.gender(),
                base.maritalStatus(), base.email(), base.phoneNumber(), base.address(), dateIn, dateIn.plusDays(5),
                "HOLIDAY", null, null, null, null, false, null, "en", null, null), bioPage, face))
                .hasMessageContaining("Reason for travel");
        verify(visitorService, never()).createPendingForPublicPurchase(any(), any());
    }

    @Test
    void verifiesTheMrzWhenThePassportIsMarkedVerified() {
        service.createApplication(request("GBR", "A1234567", LocalDate.of(1990, 2, 14), Gender.FEMALE, true,
                "LINE1\nLINE2"), bioPage, face);

        verify(mrzVerifier).verify("LINE1\nLINE2", "A1234567", "GBR", LocalDate.of(1990, 2, 14),
                dateIn.plusYears(2), Gender.FEMALE);
        ArgumentCaptor<PublicPurchaseDetails> details = ArgumentCaptor.forClass(PublicPurchaseDetails.class);
        verify(visitorService).createPendingForPublicPurchase(any(), details.capture());
        assertThat(details.getValue().passportVerified()).isTrue();
        assertThat(details.getValue().passportMrz()).isEqualTo("LINE1\nLINE2");
    }

    @Test
    void savesNothingWhenTheMrzDoesNotMatch() {
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Passport MRZ does not match the nationality"))
                .when(mrzVerifier).verify(any(), any(), any(), any(), any(), any());

        assertThatThrownBy(() -> service.createApplication(request("GBR", "A1234567", LocalDate.of(1990, 2, 14),
                Gender.FEMALE, true, "LINE1\nLINE2"), bioPage, face)).hasMessageContaining("MRZ");
        verify(visitorService, never()).createPendingForPublicPurchase(any(), any());
    }

    @Test
    void requiresAnMrzWhenMarkedVerified() {
        assertThatThrownBy(() -> service.createApplication(request("GBR", "A1234567", LocalDate.of(1990, 2, 14),
                Gender.FEMALE, true, null), bioPage, face)).hasMessageContaining("MRZ is required");
    }

    @Test
    void rejectsBadUploadsBeforeSavingAnything() {
        MockMultipartFile notAnImage = new MockMultipartFile("f", "f.jpg", "image/jpeg", "hello".getBytes());

        assertThatThrownBy(() -> service.createApplication(request(), bioPage, notAnImage))
                .isInstanceOf(com.travel.insurance.document.UnsupportedDocumentTypeException.class);
        assertThatThrownBy(() -> service.createApplication(request(), null, face))
                .isInstanceOf(IllegalArgumentException.class);
        verify(visitorService, never()).createPendingForPublicPurchase(any(), any());
    }

    private UUID roundRobinPolicy(long tokens) {
        UUID policy = UUID.randomUUID();
        UUID insurerId = UUID.randomUUID();
        Insurer insurer = new Insurer();
        insurer.setPolicyToken(tokens);
        when(policyService.getById(policy)).thenReturn(
                new PolicyResponse(policy, insurerId, PolicyStatus.ACTIVE, null, null));
        when(insurerService.getEntityById(insurerId)).thenReturn(insurer);
        return policy;
    }

    private UUID policyUsedForNextApplication() {
        service.createApplication(request(), bioPage, face);
        ArgumentCaptor<VisitorRequest> captor = ArgumentCaptor.forClass(VisitorRequest.class);
        verify(visitorService, org.mockito.Mockito.atLeastOnce()).createPendingForPublicPurchase(captor.capture(), any());
        return captor.getValue().policyId();
    }

    @Test
    void roundRobinStartsAtTheApplicationCountModuloThePolicyCount() {
        UUID first = roundRobinPolicy(5);
        UUID second = roundRobinPolicy(5);
        UUID third = roundRobinPolicy(5);
        properties.setPolicyIds(java.util.List.of(first, second, third));

        when(applicationRepository.count()).thenReturn(0L);
        assertThat(policyUsedForNextApplication()).isEqualTo(first);
        when(applicationRepository.count()).thenReturn(1L);
        assertThat(policyUsedForNextApplication()).isEqualTo(second);
        when(applicationRepository.count()).thenReturn(5L);
        assertThat(policyUsedForNextApplication()).isEqualTo(third);
        when(applicationRepository.count()).thenReturn(6L);
        assertThat(policyUsedForNextApplication()).isEqualTo(first);
    }

    @Test
    void roundRobinSkipsAnInsurerWithNoPolicyTokensLeft() {
        UUID exhausted = roundRobinPolicy(0);
        UUID available = roundRobinPolicy(3);
        properties.setPolicyIds(java.util.List.of(exhausted, available));
        when(applicationRepository.count()).thenReturn(0L);

        assertThat(policyUsedForNextApplication()).isEqualTo(available);
    }

    @Test
    void roundRobinFailsWhenEveryInsurerIsOutOfPolicyTokens() {
        properties.setPolicyIds(java.util.List.of(roundRobinPolicy(0), roundRobinPolicy(0)));
        when(applicationRepository.count()).thenReturn(0L);

        assertThatThrownBy(() -> service.createApplication(request(), bioPage, face))
                .isInstanceOf(IllegalStateException.class).hasMessage("No insurer has available policies left");
        verify(visitorService, never()).createPendingForPublicPurchase(any(), any());
    }

    @Test
    void policyIdsTakePrecedenceOverTheSinglePolicyId() {
        UUID only = roundRobinPolicy(5);
        UUID other = roundRobinPolicy(5);
        properties.setPolicyIds(java.util.List.of(only, other));
        when(applicationRepository.count()).thenReturn(0L);

        assertThat(policyUsedForNextApplication()).isNotEqualTo(policyId);
    }

    @Test
    void aSinglePolicyIsUsedWithoutLookingUpTheInsurer() {
        assertThat(policyUsedForNextApplication()).isEqualTo(policyId);
        verify(insurerService, never()).getEntityById(any());
    }

    private InsurerResponse insurerResponse(UUID id, UUID policy, Long tokens) {
        return new InsurerResponse(id, policy, "Insurer", null, null, null, null, tokens, null, null, null, null,
                null, null, null, null);
    }

    @Test
    void withNoConfiguredPoliciesPurchasesRotateOverEveryInsurersPolicy() {
        properties.setPolicyId(null);
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        UUID noPolicy = UUID.randomUUID();
        UUID[] ids = {new UUID(0, 1), new UUID(0, 2), new UUID(0, 3), new UUID(0, 4)};
        when(insurerService.listAll()).thenReturn(java.util.List.of(
                insurerResponse(ids[2], p3, 9L), insurerResponse(ids[0], p1, 9L),
                insurerResponse(ids[3], null, 9L), insurerResponse(ids[1], p2, 9L)));

        when(applicationRepository.count()).thenReturn(0L);
        assertThat(policyUsedForNextApplication()).isEqualTo(p1);
        when(applicationRepository.count()).thenReturn(1L);
        assertThat(policyUsedForNextApplication()).isEqualTo(p2);
        when(applicationRepository.count()).thenReturn(2L);
        assertThat(policyUsedForNextApplication()).isEqualTo(p3);
        when(applicationRepository.count()).thenReturn(3L);
        assertThat(policyUsedForNextApplication()).isEqualTo(p1);
    }

    @Test
    void withNoConfiguredPoliciesAnInsurerWithoutTokensIsSkipped() {
        properties.setPolicyId(null);
        UUID empty = UUID.randomUUID();
        UUID ok = UUID.randomUUID();
        when(insurerService.listAll()).thenReturn(java.util.List.of(
                insurerResponse(new UUID(0, 1), empty, 0L), insurerResponse(new UUID(0, 2), ok, 4L)));
        when(applicationRepository.count()).thenReturn(0L);

        assertThat(policyUsedForNextApplication()).isEqualTo(ok);
    }

    @Test
    void withNoConfiguredPoliciesAndNoInsurersThePurchaseIsNotConfigured() {
        properties.setPolicyId(null);
        when(insurerService.listAll()).thenReturn(java.util.List.of());

        assertThatThrownBy(() -> service.createApplication(request(), bioPage, face))
                .isInstanceOf(IllegalStateException.class).hasMessage("Public purchase is not configured");
    }

    @Test
    void failsWhenPublicPurchaseIsNotConfigured() {
        properties.setPolicyId(null);

        assertThatThrownBy(() -> service.createApplication(request(), bioPage, face))
                .isInstanceOf(IllegalStateException.class).hasMessage("Public purchase is not configured");
    }

    @Test
    void rejectsAPassportThatAlreadyHasAnActiveOrUnrelatedVisitor() {
        when(visitorService.findIdByPassportNumber("A1234567")).thenReturn(Optional.of(visitorId));
        when(applicationRepository.findFirstByVisitorIdOrderByCreatedDateDesc(visitorId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createApplication(request(), bioPage, face))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already registered");

        when(applicationRepository.findFirstByVisitorIdOrderByCreatedDateDesc(visitorId))
                .thenReturn(Optional.of(application(PurchaseApplicationStatus.PAID)));
        assertThatThrownBy(() -> service.createApplication(request(), bioPage, face))
                .isInstanceOf(IllegalStateException.class);
        verify(visitorService, never()).createPendingForPublicPurchase(any(), any());
    }

    @Test
    void resumesByReplacingAnUnpaidApplicationForTheSamePassport() {
        UUID oldVisitorId = UUID.randomUUID();
        PurchaseApplication old = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        old.setVisitorId(oldVisitorId);
        when(visitorService.findIdByPassportNumber("A1234567")).thenReturn(Optional.of(oldVisitorId));
        when(applicationRepository.findFirstByVisitorIdOrderByCreatedDateDesc(oldVisitorId))
                .thenReturn(Optional.of(old));

        service.createApplication(request(), bioPage, face);

        assertThat(old.getStatus()).isEqualTo(PurchaseApplicationStatus.EXPIRED);
        verify(visitorService).delete(oldVisitorId);
        verify(visitorService).createPendingForPublicPurchase(any(), any());
    }

    // ---- start payment / status -----------------------------------------------------------------------

    @Test
    void startPaymentBuildsACheckoutFromTheApplicationNotTheClient() {
        PurchaseApplication application = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(application));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(cellulantCheckoutService.createCheckoutLink(any()))
                .thenReturn(new CheckoutLinkResponse("tx", "https://pay.example/checkout"));

        var response = service.startPayment(applicationId);

        assertThat(response.checkoutUrl()).isEqualTo("https://pay.example/checkout");
        ArgumentCaptor<CheckoutLinkRequest> link = ArgumentCaptor.forClass(CheckoutLinkRequest.class);
        verify(cellulantCheckoutService).createCheckoutLink(link.capture());
        assertThat(link.getValue().amount()).isEqualByComparingTo("44.00");
        assertThat(link.getValue().currencyCode()).isEqualTo("USD");
        assertThat(link.getValue().accountNumber()).isEqualTo("VIS-123456");
        assertThat(link.getValue().customerEmail()).isEqualTo("jane@example.com");
        assertThat(link.getValue().msisdn()).isEqualTo("254700000000");
        assertThat(link.getValue().customerFirstName()).isEqualTo("Jane");
        assertThat(link.getValue().customerLastName()).isEqualTo("Doe");
        assertThat(link.getValue().successRedirectUrl()).isEqualTo(
                "https://api-dev.kenyacares.minet.co.ke/api/v1/public/purchase/payment-result/success");
        assertThat(link.getValue().failRedirectUrl()).isEqualTo(
                "https://api-dev.kenyacares.minet.co.ke/api/v1/public/purchase/payment-result/fail");
        ArgumentCaptor<PurchasePaymentAttempt> attempt = ArgumentCaptor.forClass(PurchasePaymentAttempt.class);
        verify(attemptRepository).save(attempt.capture());
        assertThat(attempt.getValue().getApplicationId()).isEqualTo(applicationId);
        assertThat(attempt.getValue().getMerchantTransactionId()).isEqualTo(link.getValue().merchantTransactionId());
        assertThat(attempt.getValue().getMerchantTransactionId()).matches("[A-Za-z0-9]+");
        assertThat(attempt.getValue().getStatus()).isEqualTo(PaymentAttemptStatus.PENDING);
    }

    @Test
    void startPaymentConvertsThePriceAtTheConfiguredRateIntoThePaymentCurrency() {
        properties.setPaymentCurrency("kes");
        properties.setExchangeRate(new BigDecimal("129.4321"));
        PurchaseApplication application = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(application));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(cellulantCheckoutService.createCheckoutLink(any()))
                .thenReturn(new CheckoutLinkResponse("tx", "https://pay.example/checkout"));

        var response = service.startPayment(applicationId);

        assertThat(response.chargedAmount()).isEqualByComparingTo("5695.01");
        ArgumentCaptor<CheckoutLinkRequest> link = ArgumentCaptor.forClass(CheckoutLinkRequest.class);
        verify(cellulantCheckoutService).createCheckoutLink(link.capture());
        assertThat(link.getValue().amount()).isEqualByComparingTo("5695.01");
        assertThat(link.getValue().currencyCode()).isEqualTo("KES");
        assertThat(response.chargedCurrency()).isEqualTo("KES");
        assertThat(response.exchangeRate()).isEqualByComparingTo("129.4321");
        ArgumentCaptor<PurchasePaymentAttempt> attempt = ArgumentCaptor.forClass(PurchasePaymentAttempt.class);
        verify(attemptRepository).save(attempt.capture());
        assertThat(attempt.getValue().getAmount()).isEqualByComparingTo("5695.01");
        assertThat(attempt.getValue().getCurrency()).isEqualTo("KES");
        assertThat(attempt.getValue().getExchangeRate()).isEqualByComparingTo("129.4321");
        // The application keeps its USD price.
        assertThat(application.getAmount()).isEqualByComparingTo("44.00");
        assertThat(application.getCurrency()).isEqualTo("USD");
    }

    @Test
    void startPaymentSendsTheVisitorsOwnPhoneWhenNoStandInIsConfigured() {
        properties.setPaymentPhone("");
        when(applicationRepository.findById(applicationId))
                .thenReturn(Optional.of(application(PurchaseApplicationStatus.PENDING_PAYMENT)));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(cellulantCheckoutService.createCheckoutLink(any()))
                .thenReturn(new CheckoutLinkResponse("tx", "https://pay.example/checkout"));

        service.startPayment(applicationId);

        ArgumentCaptor<CheckoutLinkRequest> link = ArgumentCaptor.forClass(CheckoutLinkRequest.class);
        verify(cellulantCheckoutService).createCheckoutLink(link.capture());
        assertThat(link.getValue().msisdn()).isEqualTo("+447700900123");
    }

    @Test
    void startPaymentDoesNotConvertWhenThePaymentCurrencyIsThePriceCurrency() {
        PurchaseApplication application = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(application));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(cellulantCheckoutService.createCheckoutLink(any()))
                .thenReturn(new CheckoutLinkResponse("tx", "https://pay.example/checkout"));

        var response = service.startPayment(applicationId);

        assertThat(response.exchangeRate()).isEqualByComparingTo("1");
        assertThat(response.chargedAmount()).isEqualByComparingTo("44.00");
    }

    @Test
    void startPaymentUsesTheDefaultFixedRateWhenNoneIsConfigured() {
        properties.setPaymentCurrency("KES");
        when(applicationRepository.findById(applicationId))
                .thenReturn(Optional.of(application(PurchaseApplicationStatus.PENDING_PAYMENT)));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());
        when(cellulantCheckoutService.createCheckoutLink(any()))
                .thenReturn(new CheckoutLinkResponse("tx", "https://pay.example/checkout"));

        var response = service.startPayment(applicationId);

        assertThat(response.exchangeRate()).isEqualByComparingTo("130.00");
        assertThat(response.chargedAmount()).isEqualByComparingTo("5720.00");
    }

    @Test
    void startPaymentFailsWithoutCreatingACheckoutWhenTheRateIsInvalid() {
        properties.setPaymentCurrency("KES");
        properties.setExchangeRate(BigDecimal.ZERO);
        when(applicationRepository.findById(applicationId))
                .thenReturn(Optional.of(application(PurchaseApplicationStatus.PENDING_PAYMENT)));
        when(visitorService.getById(visitorId)).thenReturn(visitorResponse());

        assertThatThrownBy(() -> service.startPayment(applicationId))
                .isInstanceOf(IllegalStateException.class).hasMessage("Public purchase exchange rate is not configured");
        verifyNoInteractions(cellulantCheckoutService);
        verify(attemptRepository, never()).save(any());
    }

    @Test
    void aConvertedPaymentIsCheckedAgainstTheChargedAmountNotThePrice() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        attempt.setAmount(new BigDecimal("5695.01"));
        attempt.setCurrency("KES");
        PurchaseApplication application = lockedApplication(PurchaseApplicationStatus.PENDING_PAYMENT);

        tinggReports(178, "5695.01", "KES");
        assertThat(service.handleCallback("{}", callback(178)).statusCode()).isEqualTo("183");
        assertThat(application.getStatus()).isEqualTo(PurchaseApplicationStatus.PAID);
    }

    @Test
    void aConvertedPaymentOfThePriceInTheWrongCurrencyIsRejected() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        attempt.setAmount(new BigDecimal("5695.01"));
        attempt.setCurrency("KES");
        PurchaseApplication application = lockedApplication(PurchaseApplicationStatus.PENDING_PAYMENT);
        tinggReports(178, "44.00", "USD");

        assertThat(service.handleCallback("{}", callback(178)).statusCode()).isEqualTo("180");
        assertThat(application.getStatus()).isEqualTo(PurchaseApplicationStatus.PENDING_PAYMENT);
    }

    @Test
    void startPaymentRejectsPaidExpiredAndLapsedApplications() {
        when(applicationRepository.findById(applicationId))
                .thenReturn(Optional.of(application(PurchaseApplicationStatus.PAID)));
        assertThatThrownBy(() -> service.startPayment(applicationId))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already been paid");

        when(applicationRepository.findById(applicationId))
                .thenReturn(Optional.of(application(PurchaseApplicationStatus.EXPIRED)));
        assertThatThrownBy(() -> service.startPayment(applicationId))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("expired");

        PurchaseApplication lapsed = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        lapsed.setExpiresAt(Instant.now().minusSeconds(5));
        when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(lapsed));
        assertThatThrownBy(() -> service.startPayment(applicationId)).hasMessageContaining("expired");
        verify(cellulantCheckoutService, never()).createCheckoutLink(any());
    }

    @Test
    void startPaymentAndStatusReturnNotFoundForAnUnknownApplication() {
        when(applicationRepository.findById(applicationId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.startPayment(applicationId)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getPaymentStatus(applicationId)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void paymentStatusReflectsTheApplicationAndLatestAttempt() {
        PurchaseApplication application = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(application));

        assertThat(service.getPaymentStatus(applicationId).status()).isEqualTo(PaymentAttemptStatus.PENDING);

        PurchasePaymentAttempt failed = new PurchasePaymentAttempt();
        failed.setStatus(PaymentAttemptStatus.FAILED);
        when(attemptRepository.findFirstByApplicationIdOrderByCreatedDateDesc(applicationId))
                .thenReturn(Optional.of(failed));
        assertThat(service.getPaymentStatus(applicationId).status()).isEqualTo(PaymentAttemptStatus.FAILED);

        application.setStatus(PurchaseApplicationStatus.PAID);
        application.setPaymentReference("TINGG-1");
        PaymentStatusResponse paid = service.getPaymentStatus(applicationId);
        assertThat(paid.status()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(paid.paymentReference()).isEqualTo("TINGG-1");
        assertThat(paid.reference()).isEqualTo("VIS-123456");
        assertThat(paid.amount()).isEqualByComparingTo("44.00");

        application.setStatus(PurchaseApplicationStatus.EXPIRED);
        PaymentStatusResponse expired = service.getPaymentStatus(applicationId);
        assertThat(expired.status()).isEqualTo(PaymentAttemptStatus.FAILED);
        assertThat(expired.paymentReference()).isNull();
    }

    // ---- callback --------------------------------------------------------------------------------------

    private PurchasePaymentAttempt attempt(PaymentAttemptStatus status) {
        PurchasePaymentAttempt attempt = new PurchasePaymentAttempt();
        attempt.setApplicationId(applicationId);
        attempt.setMerchantTransactionId("TX-1");
        attempt.setStatus(status);
        when(attemptRepository.findByMerchantTransactionId("TX-1")).thenReturn(Optional.of(attempt));
        return attempt;
    }

    private PurchaseApplication lockedApplication(PurchaseApplicationStatus status) {
        PurchaseApplication application = application(status);
        when(applicationRepository.findByIdForUpdate(applicationId)).thenReturn(Optional.of(application));
        return application;
    }

    private CellulantCallbackPayload callback(int statusCode) {
        return new CellulantCallbackPayload("CHK-9", "TX-1", statusCode, new BigDecimal("44"), "USD");
    }

    private void tinggReports(int statusCode, String amount, String currency) {
        when(cellulantCheckoutService.queryPaymentStatus("TX-1")).thenReturn(
                new CellulantPaymentStatus(statusCode, new BigDecimal(amount), currency, "CHK-9", "CPG-7"));
    }

    @Test
    void callbackForAnUnknownTransactionIsRejected() {
        when(attemptRepository.findByMerchantTransactionId("TX-1")).thenReturn(Optional.empty());

        CellulantCallbackAck ack = service.handleCallback("{}", callback(178));

        assertThat(ack.statusCode()).isEqualTo("180");
        verifyNoInteractions(visitorService);
    }

    @Test
    void aVerifiedFullPaymentActivatesTheVisitor() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        PurchaseApplication application = lockedApplication(PurchaseApplicationStatus.PENDING_PAYMENT);
        tinggReports(178, "44.00", "USD");

        CellulantCallbackAck ack = service.handleCallback("{raw}", callback(178));

        assertThat(ack.statusCode()).isEqualTo("183");
        assertThat(ack.receiptNumber()).isEqualTo("VIS-123456");
        assertThat(ack.checkoutRequestID()).isEqualTo("CHK-9");
        assertThat(attempt.getStatus()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(attempt.getProviderReference()).isEqualTo("CPG-7");
        assertThat(attempt.getRawCallback()).isEqualTo("{raw}");
        assertThat(application.getStatus()).isEqualTo(PurchaseApplicationStatus.PAID);
        assertThat(application.getPaidAt()).isNotNull();
        assertThat(application.getPaymentReference()).isEqualTo("CPG-7");
        verify(visitorService).recordPayment(visitorId, "CPG-7", new BigDecimal("44.00"));
        verify(visitorService).updateVisitorStatus(visitorId, new VisitorStatusUpdate(VisitorStatus.ACTIVE));
    }

    @Test
    void aRepeatedCallbackForAPaidAttemptIsAcknowledgedWithoutReactivating() {
        attempt(PaymentAttemptStatus.PAID);
        lockedApplication(PurchaseApplicationStatus.PAID);

        CellulantCallbackAck ack = service.handleCallback("{}", callback(178));

        assertThat(ack.statusCode()).isEqualTo("183");
        verifyNoInteractions(visitorService);
        verify(cellulantCheckoutService, never()).queryPaymentStatus(anyString());
    }

    @Test
    void theCallbackPayloadAloneIsNotTrustedWhenTingg_SaysTheRequestIsNotPaid() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        lockedApplication(PurchaseApplicationStatus.PENDING_PAYMENT);
        tinggReports(130, "44.00", "USD");

        CellulantCallbackAck ack = service.handleCallback("{}", callback(178));

        assertThat(ack.statusCode()).isEqualTo("183");
        assertThat(attempt.getStatus()).isEqualTo(PaymentAttemptStatus.PENDING);
        verifyNoInteractions(visitorService);
    }

    @Test
    void anAmountOrCurrencyMismatchIsRejectedAndDoesNotActivate() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        PurchaseApplication application = lockedApplication(PurchaseApplicationStatus.PENDING_PAYMENT);
        tinggReports(178, "10.00", "USD");

        assertThat(service.handleCallback("{}", callback(178)).statusCode()).isEqualTo("180");
        assertThat(attempt.getStatus()).isEqualTo(PaymentAttemptStatus.FAILED);

        tinggReports(178, "44.00", "KES");
        assertThat(service.handleCallback("{}", callback(178)).statusCode()).isEqualTo("180");
        assertThat(application.getStatus()).isEqualTo(PurchaseApplicationStatus.PENDING_PAYMENT);
        verifyNoInteractions(visitorService);
    }

    @Test
    void aCallbackThatCannotBeVerifiedIsRejectedSoTinggRetries() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        lockedApplication(PurchaseApplicationStatus.PENDING_PAYMENT);
        when(cellulantCheckoutService.queryPaymentStatus("TX-1")).thenThrow(new CellulantClientException("down"));

        CellulantCallbackAck ack = service.handleCallback("{}", callback(178));

        assertThat(ack.statusCode()).isEqualTo("180");
        assertThat(attempt.getStatus()).isEqualTo(PaymentAttemptStatus.PENDING);
        verifyNoInteractions(visitorService);
    }

    @Test
    void aFailedPaymentLeavesTheVisitorPendingSoTheyCanRetry() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        PurchaseApplication application = lockedApplication(PurchaseApplicationStatus.PENDING_PAYMENT);
        tinggReports(102, "44.00", "USD");

        CellulantCallbackAck ack = service.handleCallback("{}", callback(102));

        assertThat(ack.statusCode()).isEqualTo("183");
        assertThat(attempt.getStatus()).isEqualTo(PaymentAttemptStatus.FAILED);
        assertThat(application.getStatus()).isEqualTo(PurchaseApplicationStatus.PENDING_PAYMENT);
        verifyNoInteractions(visitorService);
    }

    @Test
    void aPaymentForAnExpiredApplicationIsRejected() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        lockedApplication(PurchaseApplicationStatus.EXPIRED);
        tinggReports(178, "44.00", "USD");

        assertThat(service.handleCallback("{}", callback(178)).statusCode()).isEqualTo("180");
        assertThat(attempt.getStatus()).isEqualTo(PaymentAttemptStatus.FAILED);
        verifyNoInteractions(visitorService);
    }

    @Test
    void anExtraPaymentForAnAlreadyPaidApplicationDoesNotReactivate() {
        PurchasePaymentAttempt attempt = attempt(PaymentAttemptStatus.PENDING);
        lockedApplication(PurchaseApplicationStatus.PAID);
        tinggReports(178, "44.00", "USD");

        assertThat(service.handleCallback("{}", callback(178)).statusCode()).isEqualTo("183");
        assertThat(attempt.getStatus()).isEqualTo(PaymentAttemptStatus.PAID);
        verifyNoInteractions(visitorService);
    }

    @Test
    void withVerificationOffThePayloadValuesAreUsed() {
        cellulantProperties.setVerifyCallbacks(false);
        attempt(PaymentAttemptStatus.PENDING);
        lockedApplication(PurchaseApplicationStatus.PENDING_PAYMENT);

        CellulantCallbackAck ack = service.handleCallback("{}", callback(183));

        assertThat(ack.statusCode()).isEqualTo("183");
        verify(cellulantCheckoutService, never()).queryPaymentStatus(anyString());
        verify(visitorService).updateVisitorStatus(visitorId, new VisitorStatusUpdate(VisitorStatus.ACTIVE));
        verify(visitorService).recordPayment(visitorId, "CHK-9", new BigDecimal("44.00"));
    }

    // ---- expiry ----------------------------------------------------------------------------------------

    @Test
    void expiryExpiresOverdueApplicationsAndReleasesTheirVisitors() {
        UUID other = UUID.randomUUID();
        PurchaseApplication overdue = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        PurchaseApplication alreadyPaid = application(PurchaseApplicationStatus.PAID);
        when(applicationRepository.findIdsByStatusExpiredBefore(eq(PurchaseApplicationStatus.PENDING_PAYMENT),
                any(Instant.class), any())).thenReturn(List.of(applicationId, other));
        when(applicationRepository.findByIdForUpdate(applicationId)).thenReturn(Optional.of(overdue));
        when(applicationRepository.findByIdForUpdate(other)).thenReturn(Optional.of(alreadyPaid));

        int expired = service.expireOverdueApplications();

        assertThat(expired).isEqualTo(1);
        assertThat(overdue.getStatus()).isEqualTo(PurchaseApplicationStatus.EXPIRED);
        assertThat(alreadyPaid.getStatus()).isEqualTo(PurchaseApplicationStatus.PAID);
        verify(visitorService).delete(visitorId);
    }

    @Test
    void expiryKeepsGoingWhenOneApplicationFails() {
        UUID other = UUID.randomUUID();
        PurchaseApplication first = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        PurchaseApplication second = application(PurchaseApplicationStatus.PENDING_PAYMENT);
        UUID secondVisitor = UUID.randomUUID();
        second.setVisitorId(secondVisitor);
        when(applicationRepository.findIdsByStatusExpiredBefore(any(), any(), any()))
                .thenReturn(List.of(applicationId, other));
        when(applicationRepository.findByIdForUpdate(applicationId)).thenReturn(Optional.of(first));
        when(applicationRepository.findByIdForUpdate(other)).thenReturn(Optional.of(second));
        org.mockito.Mockito.doThrow(new IllegalStateException("db")).when(visitorService).delete(visitorId);

        assertThat(service.expireOverdueApplications()).isEqualTo(1);
        verify(visitorService).delete(secondVisitor);
    }
}

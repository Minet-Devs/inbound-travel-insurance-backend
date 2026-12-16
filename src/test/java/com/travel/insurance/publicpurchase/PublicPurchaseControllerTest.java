package com.travel.insurance.publicpurchase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.travel.insurance.auth.JwtTokenProvider;
import com.travel.insurance.config.SecurityConfig;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackAck;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackPayload;
import com.travel.insurance.publicpurchase.dto.EtaCheckResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStartResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStatusResponse;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationRequest;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationResponse;
import com.travel.insurance.publicpurchase.scan.MrzResult;
import com.travel.insurance.publicpurchase.scan.PassportScanResponse;
import com.travel.insurance.publicpurchase.scan.PassportScanService;
import com.travel.insurance.publicpurchase.scan.PassportScanUnavailableException;
import com.travel.insurance.publicpurchase.scan.TooManyScansException;
import com.travel.insurance.visitor.Gender;
import com.travel.insurance.visitor.MaritalStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Uses the real {@link SecurityConfig}: the endpoints must work with no token and no CSRF header. */
@WebMvcTest(PublicPurchaseController.class)
@Import(SecurityConfig.class)
class PublicPurchaseControllerTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0};

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PublicPurchaseService purchaseService;

    @MockBean
    private PassportScanService passportScanService;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    private final UUID applicationId = UUID.randomUUID();

    private PurchaseApplicationRequest application() {
        return new PurchaseApplicationRequest("Jane Mary Doe", "A1234567", LocalDate.of(2030, 5, 1), "GBR",
                LocalDate.of(1990, 2, 14), Gender.FEMALE, MaritalStatus.SINGLE, "jane@example.com",
                "+447700900123", "12 Example Street, London", LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 24),
                "TOURISM", null, null, null, null, false, null, "en", null, null);
    }

    private MockMultipartFile applicationPart(PurchaseApplicationRequest request) throws Exception {
        ObjectMapper mapper = objectMapper.copy().registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return new MockMultipartFile("application", "", "application/json", mapper.writeValueAsBytes(request));
    }

    @Test
    void etaCheckIsPublic() throws Exception {
        when(purchaseService.checkEta(any())).thenReturn(new EtaCheckResponse(EtaStatus.PAID, "KE-ETA-1"));

        mockMvc.perform(post("/api/v1/public/purchase/eta-check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passportNumber\":\"A1234567\",\"nationality\":\"GBR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.etaReference").value("KE-ETA-1"));
    }

    @Test
    void etaCheckRejectsABlankBody() throws Exception {
        mockMvc.perform(post("/api/v1/public/purchase/eta-check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passportNumber\":\"\",\"nationality\":\"GBR\"}"))
                .andExpect(status().isBadRequest());
        verify(purchaseService, never()).checkEta(any());
    }

    @Test
    void etaUpstreamFailureIs503() throws Exception {
        when(purchaseService.checkEta(any())).thenThrow(new EtaServiceUnavailableException("down"));

        mockMvc.perform(post("/api/v1/public/purchase/eta-check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passportNumber\":\"A1234567\",\"nationality\":\"GBR\"}"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void createApplicationAcceptsTheThreeMultipartParts() throws Exception {
        when(purchaseService.createApplication(any(), any(), any())).thenReturn(new PurchaseApplicationResponse(
                applicationId, "VIS-482913", PurchaseApplicationStatus.PENDING_PAYMENT, new BigDecimal("44.00"), "USD"));

        mockMvc.perform(multipart("/api/v1/public/purchase/applications")
                        .file(applicationPart(application()))
                        .file(new MockMultipartFile("passportBioPage", "p.jpg", "image/jpeg", JPEG))
                        .file(new MockMultipartFile("facePhoto", "f.jpg", "image/jpeg", JPEG)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.applicationId").value(applicationId.toString()))
                .andExpect(jsonPath("$.reference").value("VIS-482913"))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.amount").value(44.00))
                .andExpect(jsonPath("$.currency").value("USD"));
    }

    @Test
    void createApplicationBindsThePassportTypeAndTravellerCategory() throws Exception {
        PurchaseApplicationRequest b = application();
        PurchaseApplicationRequest request = new PurchaseApplicationRequest(b.fullName(), b.passportNumber(),
                b.passportExpiryDate(), b.nationality(), b.dateOfBirth(), b.gender(), b.maritalStatus(), b.email(),
                b.phoneNumber(), b.address(), b.dateIn(), b.dateOut(), b.reasonForTravel(), null, null, null, null,
                false, null, "en", PassportType.DIPLOMATIC,
                com.travel.insurance.visitor.TravellerCategory.WORK_PERMIT);

        mockMvc.perform(multipart("/api/v1/public/purchase/applications")
                        .file(applicationPart(request))
                        .file(new MockMultipartFile("passportBioPage", "p.jpg", "image/jpeg", JPEG))
                        .file(new MockMultipartFile("facePhoto", "f.jpg", "image/jpeg", JPEG)))
                .andExpect(status().isCreated());

        verify(purchaseService).createApplication(eq(request), any(), any());
    }

    @Test
    void createApplicationRejectsAMissingFilePart() throws Exception {
        mockMvc.perform(multipart("/api/v1/public/purchase/applications")
                        .file(applicationPart(application()))
                        .file(new MockMultipartFile("passportBioPage", "p.jpg", "image/jpeg", JPEG)))
                .andExpect(status().isBadRequest());
        verify(purchaseService, never()).createApplication(any(), any(), any());
    }

    @Test
    void createApplicationRejectsAnInvalidApplicationBody() throws Exception {
        PurchaseApplicationRequest invalid = new PurchaseApplicationRequest("", "A1234567", LocalDate.of(2030, 5, 1),
                "GBR", LocalDate.of(1990, 2, 14), Gender.FEMALE, MaritalStatus.SINGLE, "not-an-email",
                "+447700900123", "12 Example Street", LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 24),
                "TOURISM", null, null, null, null, false, null, "en", null, null);

        mockMvc.perform(multipart("/api/v1/public/purchase/applications")
                        .file(applicationPart(invalid))
                        .file(new MockMultipartFile("passportBioPage", "p.jpg", "image/jpeg", JPEG))
                        .file(new MockMultipartFile("facePhoto", "f.jpg", "image/jpeg", JPEG)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void duplicatePassportIsAConflict() throws Exception {
        when(purchaseService.createApplication(any(), any(), any()))
                .thenThrow(new IllegalStateException("A visitor with this passport number is already registered"));

        mockMvc.perform(multipart("/api/v1/public/purchase/applications")
                        .file(applicationPart(application()))
                        .file(new MockMultipartFile("passportBioPage", "p.jpg", "image/jpeg", JPEG))
                        .file(new MockMultipartFile("facePhoto", "f.jpg", "image/jpeg", JPEG)))
                .andExpect(status().isConflict());
    }

    @Test
    void startPaymentReturnsTheCheckoutUrl() throws Exception {
        when(purchaseService.startPayment(applicationId))
                .thenReturn(new PaymentStartResponse("https://checkout.tingg.africa/x", new BigDecimal("5720.00"), "KES",
                        new BigDecimal("130.00")));

        mockMvc.perform(post("/api/v1/public/purchase/applications/{id}/payment", applicationId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checkoutUrl").value("https://checkout.tingg.africa/x"))
                .andExpect(jsonPath("$.chargedAmount").value(5720.00))
                .andExpect(jsonPath("$.chargedCurrency").value("KES"))
                .andExpect(jsonPath("$.exchangeRate").value(130.00));
    }

    @Test
    void paymentStatusIsPublicAndCarriesNoPersonalData() throws Exception {
        when(purchaseService.getPaymentStatus(applicationId)).thenReturn(new PaymentStatusResponse(
                PaymentAttemptStatus.PAID, "VIS-482913", new BigDecimal("44.00"), "USD", "TINGG-1"));

        mockMvc.perform(get("/api/v1/public/purchase/applications/{id}/payment-status", applicationId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.paymentReference").value("TINGG-1"))
                .andExpect(jsonPath("$.fullName").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist());
    }

    @Test
    void callbackIsPublicParsesTheBodyAndReturnsTinggsAckFormat() throws Exception {
        when(purchaseService.handleCallback(any(), any())).thenReturn(
                CellulantCallbackAck.processed("99", "TX-1", "VIS-482913"));
        String body = "{\"checkoutRequestID\":99,\"merchantTransactionID\":\"TX-1\",\"requestStatusCode\":178,"
                + "\"requestAmount\":44,\"requestCurrencyCode\":\"USD\",\"somethingNew\":true}";

        mockMvc.perform(post("/api/v1/public/purchase/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusCode").value("183"))
                .andExpect(jsonPath("$.merchantTransactionID").value("TX-1"))
                .andExpect(jsonPath("$.receiptNumber").value("VIS-482913"));

        org.mockito.ArgumentCaptor<CellulantCallbackPayload> payload =
                org.mockito.ArgumentCaptor.forClass(CellulantCallbackPayload.class);
        verify(purchaseService).handleCallback(eq(body), payload.capture());
        org.assertj.core.api.Assertions.assertThat(payload.getValue().requestStatusCode()).isEqualTo(178);
        org.assertj.core.api.Assertions.assertThat(payload.getValue().requestAmount()).isEqualByComparingTo("44");
    }

    @Test
    void callbackRejectsAnEmptyOrMalformedBody() throws Exception {
        mockMvc.perform(post("/api/v1/public/purchase/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON).content(""))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/public/purchase/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON).content("not json"))
                .andExpect(status().isBadRequest());
        verify(purchaseService, never()).handleCallback(any(), any());
    }

    private MockMultipartFile scanPart() {
        return new MockMultipartFile("passportBioPage", "p.jpg", "image/jpeg", JPEG);
    }

    @Test
    void passportScanReturnsTheParsedFieldsWithoutAuthentication() throws Exception {
        when(passportScanService.scan(any(), any())).thenReturn(new PassportScanResponse(true, true, "L898902C3",
                "UTO", "UTO", LocalDate.of(1974, 8, 12), LocalDate.of(2012, 4, 15), MrzResult.Sex.F, "ERIKSSON",
                "ANNA MARIA", "LINE1\nLINE2"));

        mockMvc.perform(multipart("/api/v1/public/purchase/passport-scan").file(scanPart()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.found").value(true))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.documentNumber").value("L898902C3"))
                .andExpect(jsonPath("$.dateOfBirth").value("1974-08-12"))
                .andExpect(jsonPath("$.expiryDate").value("2012-04-15"))
                .andExpect(jsonPath("$.sex").value("F"))
                .andExpect(jsonPath("$.surname").value("ERIKSSON"))
                .andExpect(jsonPath("$.givenNames").value("ANNA MARIA"))
                .andExpect(jsonPath("$.mrz").value("LINE1\nLINE2"));
    }

    @Test
    void passportScanReportsNotFoundAsOk() throws Exception {
        when(passportScanService.scan(any(), any())).thenReturn(PassportScanResponse.notFound());

        mockMvc.perform(multipart("/api/v1/public/purchase/passport-scan").file(scanPart()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.found").value(false));
    }

    @Test
    void passportScanRequiresTheFilePart() throws Exception {
        mockMvc.perform(multipart("/api/v1/public/purchase/passport-scan"))
                .andExpect(status().isBadRequest());
        verify(passportScanService, never()).scan(any(), any());
    }

    @Test
    void passportScanMapsRateLimitingTo429() throws Exception {
        when(passportScanService.scan(any(), any())).thenThrow(new TooManyScansException());

        mockMvc.perform(multipart("/api/v1/public/purchase/passport-scan").file(scanPart()))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void passportScanMapsAnUnavailableEngineTo503() throws Exception {
        when(passportScanService.scan(any(), any())).thenThrow(new PassportScanUnavailableException("down"));

        mockMvc.perform(multipart("/api/v1/public/purchase/passport-scan").file(scanPart()))
                .andExpect(status().isServiceUnavailable());
    }
}

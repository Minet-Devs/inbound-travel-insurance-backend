package com.travel.insurance.minet;

import com.travel.insurance.config.MinetProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class MinetClientTest {

    private static final String TOKEN_URL = "http://minet/token";
    private static final String VISITORS_URL = "http://minet/visitors";
    private static final String CLAIMS_URL = "http://minet/claims/inbound/create";
    private static final String PREAUTHS_URL = "http://minet/inbound-claims/inbound-preauths";
    private static final String SCHEME_ID = "3b83907b-0bf8-47cb-ab00-8055c050f7fe";

    private MockRestServiceServer server;
    private MinetClient client;

    private final MinetVisitorRequest request = new MinetVisitorRequest(
            "SP003369", "GARIMA", "THAPLIYAL", null, "FEMALE",
            LocalDate.of(1994, 7, 1), LocalDate.of(2026, 11, 6),
            "mbashiavictor@gmail.com", "+254791531926", "IND");

    @BeforeEach
    void setUp() {
        MinetProperties properties = new MinetProperties();
        properties.setTokenUrl(TOKEN_URL);
        properties.setVisitorsUrl(VISITORS_URL);
        properties.setClaimsUrl(CLAIMS_URL);
        properties.setPreauthsUrl(PREAUTHS_URL);
        properties.setInboundSchemeId(SCHEME_ID);
        properties.setBasicAuthorization("basic-secret");
        properties.setClientId("dev-application");
        properties.setUsername("user@minet");
        properties.setPassword("pw");
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new MinetClient(properties, builder);
    }

    @Test
    void fetchesTokenWithBasicAuthThenPostsVisitorWithBearer() {
        server.expect(requestTo(TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic basic-secret"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string(
                        "username=user%40minet&password=pw&grant_type=password&client_id=dev-application"))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(VISITORS_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok123"))
                .andExpect(jsonPath("$.memberNumber").value("SP003369"))
                .andExpect(jsonPath("$.dateOfBirth").value("1994-07-01"))
                .andExpect(jsonPath("$.dateJoined").value("2026-11-06"))
                .andExpect(jsonPath("$.residenceCountry").value("IND"))
                .andRespond(withSuccess());

        client.sendVisitor(request);

        server.verify();
    }

    @Test
    void failsWhenTokenResponseHasNoAccessToken() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.sendVisitor(request))
                .isInstanceOf(MinetClientException.class)
                .hasMessageContaining("access_token");
    }

    @Test
    void failsWhenVisitorPostReturnsError() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(VISITORS_URL)).andRespond(withServerError());

        assertThatThrownBy(() -> client.sendVisitor(request))
                .isInstanceOf(MinetClientException.class)
                .hasMessageContaining("500");
    }

    private final MinetClaimRequest claimRequest = new MinetClaimRequest(
            "AGA KHAN HOSPITAL NAIROBI", "MSP-1001", "Medical Expenses", "7777", "2026-11-06", "Outpatient",
            "NOINJ", "No Injury", "2026-11-06", new java.math.BigDecimal("100000"),
            new java.math.BigDecimal("769.88"), new java.math.BigDecimal("0.008"),
            "2eadeb78-4028-465a-b3c4-33e51215a09e",
            java.util.List.of(
                    new MinetClaimRequest.Invoice("INV030212983", "2026-11-06", new java.math.BigDecimal("60000"), "KES",
                            "Grouped Service", "Grouped Department"),
                    new MinetClaimRequest.Invoice("INV030212984", "2026-11-07", new java.math.BigDecimal("40000"), "KES",
                            "Grouped Service", "Grouped Department")),
            "9c0f4b9e-51a4-4b55-9a35-1d1e0f6f2a10");

    @Test
    void postsClaimWithSchemePublicIdQueryAndBearerToken() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(CLAIMS_URL + "?schemePublicId=" + SCHEME_ID))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok123"))
                .andExpect(jsonPath("$.providerName").value("AGA KHAN HOSPITAL NAIROBI"))
                .andExpect(jsonPath("$.providerId").value("MSP-1001"))
                .andExpect(jsonPath("$.inboundPreauthReference").value("9c0f4b9e-51a4-4b55-9a35-1d1e0f6f2a10"))
                .andExpect(jsonPath("$.passportNumber").value("7777"))
                .andExpect(jsonPath("$.claimDate").value("2026-11-06"))
                .andExpect(jsonPath("$.amountClaimed").value(100000))
                .andExpect(jsonPath("$.claimAmountUsd").value(769.88))
                .andExpect(jsonPath("$.exchangeRate").value(0.008))
                .andExpect(jsonPath("$.service").doesNotExist())
                .andExpect(jsonPath("$.invoices[0].service").value("Grouped Service"))
                .andExpect(jsonPath("$.invoices[1].department").value("Grouped Department"))
                .andExpect(jsonPath("$.inboundClaimReference").value("2eadeb78-4028-465a-b3c4-33e51215a09e"))
                .andExpect(jsonPath("$.invoices.length()").value(2))
                .andExpect(jsonPath("$.invoices[0].invoiceNumber").value("INV030212983"))
                .andExpect(jsonPath("$.invoices[1].invoiceAmount").value(40000))
                .andExpect(jsonPath("$.invoices[1].currency").value("KES"))
                .andRespond(withSuccess("{\"success\":true,\"claimId\":\"c1\",\"claimNumber\":\"CLM-1\"}", MediaType.APPLICATION_JSON));

        client.sendClaim(claimRequest);

        server.verify();
    }

    @Test
    void failsWhenClaimPostReturnsError() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(CLAIMS_URL + "?schemePublicId=" + SCHEME_ID)).andRespond(withServerError());

        assertThatThrownBy(() -> client.sendClaim(claimRequest))
                .isInstanceOf(MinetClientException.class)
                .hasMessageContaining("Minet claim sync failed")
                .hasMessageContaining("500");
    }

    @Test
    void failsWhenClaimResponseBodyHasSuccessFalseEvenWith200() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(CLAIMS_URL + "?schemePublicId=" + SCHEME_ID))
                .andRespond(withSuccess("{\"rowNumber\":0,\"passportNumber\":\"7777\",\"success\":false,"
                        + "\"claimId\":null,\"message\":\"Unexpected error: null\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.sendClaim(claimRequest))
                .isInstanceOf(MinetClientException.class)
                .hasMessageContaining("Unexpected error: null");
    }

    @Test
    void failsWhenClaimResponseBodyIsEmpty() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(CLAIMS_URL + "?schemePublicId=" + SCHEME_ID)).andRespond(withSuccess());

        assertThatThrownBy(() -> client.sendClaim(claimRequest))
                .isInstanceOf(MinetClientException.class);
    }

    @Test
    void postsPreauthToMinetIntegrationsWithBearerToken() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(PREAUTHS_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok123"))
                .andExpect(jsonPath("$.eventId").value("pa-1:3"))
                .andExpect(jsonPath("$.inboundPreauthId").value("pa-1"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.member.passportNumber").value("7777"))
                .andExpect(jsonPath("$.provider.minetServiceProviderId").value("MSP-1001"))
                .andExpect(jsonPath("$.schemePublicId").value(SCHEME_ID))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                        .withStatus(org.springframework.http.HttpStatus.ACCEPTED));

        client.sendPreauth(preauthExport());

        server.verify();
    }

    @Test
    void preauthRefusedByMinetCarriesItsStatus() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(PREAUTHS_URL))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                        .withStatus(org.springframework.http.HttpStatus.BAD_REQUEST));

        MinetClientException e = org.junit.jupiter.api.Assertions.assertThrows(MinetClientException.class,
                () -> client.sendPreauth(preauthExport()));
        org.junit.jupiter.api.Assertions.assertEquals(400, e.getStatusCode());
    }

    @Test
    void claimRefusalCarriesMinetsReason() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(CLAIMS_URL + "?schemePublicId=" + SCHEME_ID))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                        .withStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"userMessage\":\"invoice number 'INV1' is already used in another claim\","
                                + "\"developerMessage\":\"x\"}"));

        MinetClientException e = org.junit.jupiter.api.Assertions.assertThrows(MinetClientException.class,
                () -> client.sendClaim(claimRequest));
        org.junit.jupiter.api.Assertions.assertEquals("Minet claim sync failed with status 400 BAD_REQUEST: "
                + "invoice number 'INV1' is already used in another claim", e.getMessage());
        org.junit.jupiter.api.Assertions.assertEquals(400, e.getStatusCode());
    }

    @Test
    void tokenFailureCarriesOAuthErrorDescription() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                        .withStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"invalid_grant\",\"error_description\":\"Bad credentials\"}"));

        MinetClientException e = org.junit.jupiter.api.Assertions.assertThrows(MinetClientException.class,
                () -> client.sendPreauth(preauthExport()));
        org.junit.jupiter.api.Assertions.assertEquals(
                "Minet access-token request failed with status 400 BAD_REQUEST: Bad credentials", e.getMessage());
    }

    @Test
    void plainTextErrorIsKeptAndLongOnesAreCut() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"tok123\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(PREAUTHS_URL))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                        .withStatus(org.springframework.http.HttpStatus.BAD_GATEWAY)
                        .contentType(MediaType.TEXT_PLAIN)
                        .body("upstream\n  down " + "x".repeat(600)));

        MinetClientException e = org.junit.jupiter.api.Assertions.assertThrows(MinetClientException.class,
                () -> client.sendPreauth(preauthExport()));
        org.junit.jupiter.api.Assertions.assertTrue(e.getMessage()
                .startsWith("Minet pre-authorization sync failed with status 502 BAD_GATEWAY: upstream down x"));
        org.junit.jupiter.api.Assertions.assertTrue(e.getMessage().endsWith("..."));
        org.junit.jupiter.api.Assertions.assertEquals(502, e.getStatusCode());
    }

    @Test
    void emptyErrorBodyKeepsTheStatusOnly() {
        server.expect(requestTo(TOKEN_URL))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                        .withStatus(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR));

        MinetClientException e = org.junit.jupiter.api.Assertions.assertThrows(MinetClientException.class,
                () -> client.sendPreauth(preauthExport()));
        org.junit.jupiter.api.Assertions.assertEquals(
                "Minet access-token request failed with status 500 INTERNAL_SERVER_ERROR", e.getMessage());
    }

    private static MinetPreauthExport preauthExport() {
        return new MinetPreauthExport("pa-1:3", "pa-1", "APPROVED", "OUTPATIENT",
                new java.math.BigDecimal("5000"), new java.math.BigDecimal("5000"), null, null,
                "2026-12-01", null, "Consultation", "ok", "Jane Doe", "2026-12-01T08:00:00Z",
                "Front Desk", "2026-12-01T07:00:00Z", "2026-12-01T08:00:00Z",
                new MinetPreauthExport.Member("7777", "John Visitor"),
                new MinetPreauthExport.Provider("MSP-1001", "AGA KHAN HOSPITAL NAIROBI"),
                "Medical Expenses", "Inbound Insurer", "NOINJ", "No Injury", SCHEME_ID);
    }
}

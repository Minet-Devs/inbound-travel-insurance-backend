package com.travel.insurance.cellulant;

import com.travel.insurance.cellulant.dto.CellulantPaymentStatus;
import com.travel.insurance.config.CellulantProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CellulantStatusClientTest {

    private static final String API = "http://tingg/custom";

    private MockRestServiceServer server;
    private CellulantStatusClient client;

    @BeforeEach
    void setUp() {
        CellulantProperties properties = new CellulantProperties();
        properties.setApiUrl(API);
        properties.setClientId("client");
        properties.setClientSecret("secret");
        properties.setServiceCode("SVC");
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new CellulantStatusClient(properties, builder);
    }

    @Test
    void fetchesATokenThenQueriesTheStatus() {
        server.expect(requestTo(API + "/oauth/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.grant_type").value("client_credentials"))
                .andExpect(jsonPath("$.client_id").value("client"))
                .andExpect(jsonPath("$.client_secret").value("secret"))
                .andRespond(withSuccess("{\"access_token\":\"tok\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/requests/query-status"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok"))
                .andExpect(jsonPath("$.merchantTransactionID").value("TX-1"))
                .andExpect(jsonPath("$.serviceCode").value("SVC"))
                .andRespond(withSuccess("""
                        {"status":{"statusCode":200},"results":{"checkoutRequestID":"99","requestStatusCode":178,
                        "requestAmount":44,"requestCurrencyCode":"USD","payments":[{"cpgTransactionID":"CPG-1"}]}}
                        """, MediaType.APPLICATION_JSON));

        CellulantPaymentStatus status = client.queryStatus("TX-1");

        assertThat(status.isPaid()).isTrue();
        assertThat(status.requestAmount()).isEqualByComparingTo("44");
        assertThat(status.requestCurrencyCode()).isEqualTo("USD");
        assertThat(status.checkoutRequestId()).isEqualTo("99");
        assertThat(status.paymentReference()).isEqualTo("CPG-1");
        server.verify();
    }

    @Test
    void failsWhenTheTokenRequestFails() {
        server.expect(requestTo(API + "/oauth/token")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> client.queryStatus("TX-1")).isInstanceOf(CellulantClientException.class);
    }

    @Test
    void failsWhenTheResponseHasNoResults() {
        server.expect(requestTo(API + "/oauth/token"))
                .andRespond(withSuccess("{\"access_token\":\"tok\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(API + "/requests/query-status"))
                .andRespond(withSuccess("{\"status\":{\"statusCode\":1001}}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.queryStatus("TX-1")).isInstanceOf(CellulantClientException.class);
    }
}

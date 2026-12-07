package com.travel.insurance.cellulant;

import com.fasterxml.jackson.databind.JsonNode;
import com.travel.insurance.cellulant.dto.CellulantPaymentStatus;
import com.travel.insurance.config.CellulantProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.Map;

/** Calls Tingg's Custom Checkout API: an OAuth token (valid ~2 minutes, fetched per call) and the status query. */
@Component
@RequiredArgsConstructor
public class CellulantStatusClient {

    private final CellulantProperties properties;
    private final RestClient.Builder restClientBuilder;

    public CellulantPaymentStatus queryStatus(String merchantTransactionId) {
        JsonNode response = restClientBuilder.build().post()
                .uri(properties.getApiUrl() + "/requests/query-status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fetchAccessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("merchantTransactionID", merchantTransactionId,
                        "serviceCode", properties.getServiceCode()))
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    throw new CellulantClientException("Cellulant status query failed with status " + res.getStatusCode());
                })
                .body(JsonNode.class);
        JsonNode results = response == null ? null : response.path("results");
        if (results == null || results.isMissingNode() || results.isNull()) {
            throw new CellulantClientException("Cellulant status response did not contain results");
        }
        return new CellulantPaymentStatus(
                results.hasNonNull("requestStatusCode") ? results.get("requestStatusCode").asInt() : null,
                results.hasNonNull("requestAmount") ? new BigDecimal(results.get("requestAmount").asText()) : null,
                results.hasNonNull("requestCurrencyCode") ? results.get("requestCurrencyCode").asText() : null,
                results.hasNonNull("checkoutRequestID") ? results.get("checkoutRequestID").asText() : null,
                firstPaymentReference(results));
    }

    private static String firstPaymentReference(JsonNode results) {
        JsonNode payments = results.path("payments");
        if (payments.isArray() && !payments.isEmpty()) {
            JsonNode first = payments.get(0);
            for (String field : new String[]{"cpgTransactionID", "payerTransactionID"}) {
                if (first.hasNonNull(field)) {
                    return first.get(field).asText();
                }
            }
        }
        return null;
    }

    private String fetchAccessToken() {
        JsonNode response = restClientBuilder.build().post()
                .uri(properties.getApiUrl() + "/oauth/token")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("grant_type", "client_credentials",
                        "client_id", properties.getClientId(),
                        "client_secret", properties.getClientSecret()))
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    throw new CellulantClientException("Cellulant access-token request failed with status " + res.getStatusCode());
                })
                .body(JsonNode.class);
        if (response == null || !response.hasNonNull("access_token")) {
            throw new CellulantClientException("Cellulant access-token response did not contain an access_token");
        }
        return response.get("access_token").asText();
    }
}

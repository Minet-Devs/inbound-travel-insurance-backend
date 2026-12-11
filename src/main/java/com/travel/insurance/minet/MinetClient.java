package com.travel.insurance.minet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.config.MinetProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
public class MinetClient {

    /** Longest piece of Minet's error answer kept in the exception message. */
    static final int MAX_DETAIL_LENGTH = 500;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final MinetProperties properties;
    private final RestClient.Builder restClientBuilder;

    public void sendVisitor(MinetVisitorRequest request) {
        sendVisitor(request, fetchAccessToken());
    }

    /** Fetches an access token for a caller that sends several visitors with {@link #sendVisitor(MinetVisitorRequest, String)}. */
    public String fetchToken() {
        return fetchAccessToken();
    }

    public void sendVisitor(MinetVisitorRequest request, String accessToken) {
        restClientBuilder.build().post()
                .uri(properties.getVisitorsUrl())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    throw failure("Minet visitor sync", res);
                })
                .toBodilessEntity();
    }

    public void sendClaim(MinetClaimRequest request) {
        URI uri = UriComponentsBuilder.fromUriString(properties.getClaimsUrl())
                .queryParam("schemePublicId", properties.getInboundSchemeId())
                .build().toUri();
        MinetClaimResponse response = restClientBuilder.build().post()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fetchAccessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    throw failure("Minet claim sync", res);
                })
                .body(MinetClaimResponse.class);
        if (response == null || !Boolean.TRUE.equals(response.success())) {
            throw new MinetClientException("Minet claim sync failed: "
                    + (response != null && response.message() != null ? response.message() : "no success response"));
        }
    }

    /**
     * Sends the current state of one of our pre-authorizations to Minet (its integrations service), which copies
     * it into Minet. Minet answers 202 once it has recorded it.
     */
    public void sendPreauth(MinetPreauthExport export) {
        restClientBuilder.build().post()
                .uri(properties.getPreauthsUrl())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fetchAccessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(export)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    throw failure("Minet pre-authorization sync", res);
                })
                .toBodilessEntity();
    }

    private String fetchAccessToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("username", properties.getUsername());
        form.add("password", properties.getPassword());
        form.add("grant_type", "password");
        form.add("client_id", properties.getClientId());

        MinetTokenResponse response = restClientBuilder.build().post()
                .uri(properties.getTokenUrl())
                .header(HttpHeaders.AUTHORIZATION, "Basic " + properties.getBasicAuthorization())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    throw failure("Minet access-token request", res);
                })
                .body(MinetTokenResponse.class);
        if (response == null || response.accessToken() == null) {
            throw new MinetClientException("Minet access-token response did not contain an access_token");
        }
        return response.accessToken();
    }

    /**
     * Error for a non-2xx answer, carrying Minet's own reason when it gave one, e.g.
     * {@code Minet claim sync failed with status 400 BAD_REQUEST: invoice number 'X' is already used in another claim}.
     */
    static MinetClientException failure(String what, ClientHttpResponse res) throws IOException {
        String message = what + " failed with status " + res.getStatusCode();
        String detail = detail(res);
        return new MinetClientException(detail != null ? message + ": " + detail : message,
                res.getStatusCode().value());
    }

    /** Minet's reason: {@code userMessage}, {@code error_description} or {@code message} of a JSON body, else the body. */
    static String detail(ClientHttpResponse res) {
        String body;
        try {
            body = new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (body.isEmpty()) {
            return null;
        }
        String detail = body;
        try {
            JsonNode node = JSON.readTree(body);
            for (String field : new String[]{"userMessage", "error_description", "message", "error"}) {
                JsonNode value = node.get(field);
                if (value != null && value.isTextual() && !value.asText().isBlank()) {
                    detail = value.asText().strip();
                    break;
                }
            }
        } catch (IOException | RuntimeException e) {
            // not JSON: keep the raw body
        }
        detail = detail.replaceAll("\\s+", " ");
        return detail.length() > MAX_DETAIL_LENGTH ? detail.substring(0, MAX_DETAIL_LENGTH) + "..." : detail;
    }
}

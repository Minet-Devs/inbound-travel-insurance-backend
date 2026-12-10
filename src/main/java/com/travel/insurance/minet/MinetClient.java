package com.travel.insurance.minet;

import com.travel.insurance.config.MinetProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

@Component
@RequiredArgsConstructor
public class MinetClient {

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
                    throw new MinetClientException("Minet visitor sync failed with status " + res.getStatusCode());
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
                    throw new MinetClientException("Minet claim sync failed with status " + res.getStatusCode());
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
                    throw new MinetClientException("Minet pre-authorization sync failed with status "
                            + res.getStatusCode(), res.getStatusCode().value());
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
                    throw new MinetClientException("Minet access-token request failed with status " + res.getStatusCode());
                })
                .body(MinetTokenResponse.class);
        if (response == null || response.accessToken() == null) {
            throw new MinetClientException("Minet access-token response did not contain an access_token");
        }
        return response.accessToken();
    }
}

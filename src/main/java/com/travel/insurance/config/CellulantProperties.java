package com.travel.insurance.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "app.cellulant")
public class CellulantProperties {

    /** Tingg Express hosted-checkout redirect URL (sandbox or production). */
    private String checkoutUrl;
    private String serviceCode;
    private String accessKey;
    private String secretKey;
    private String ivKey;
    /** ISO 3166-1 alpha-2 country code sent in the payload and as the {@code countryCode} query parameter. */
    private String countryCode;
    /** Where Tingg posts the payment notification; required by Tingg (checkout fails with an invalid callback_url without it). */
    private String webhookUrl;
    /** Base URL of Tingg's Custom Checkout API (OAuth token and payment status query). */
    private String apiUrl;
    private String clientId;
    private String clientSecret;
    /** When true (default) a payment notification is only trusted after the status is re-queried from Tingg. */
    private boolean verifyCallbacks = true;
}

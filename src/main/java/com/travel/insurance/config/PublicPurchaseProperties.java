package com.travel.insurance.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Settings for the public visitor self-purchase flow; bound from {@code app.public-purchase.*}. */
@Getter
@Setter
@ConfigurationProperties(prefix = "app.public-purchase")
public class PublicPurchaseProperties {

    /**
     * Optional restriction. By default public purchases rotate round robin over every insurer in the system (each
     * insurer's policy), skipping insurers with no policy tokens left. Set this to rotate over only these policies;
     * {@code policyId} is the single-policy form.
     */
    private List<UUID> policyIds = new ArrayList<>();

    private UUID policyId;

    /**
     * Public base URL of this backend. Tingg redirects the visitor to the result pages served under it
     * ({@code /api/v1/public/purchase/payment-result/success|fail}); must be a public https URL.
     */
    private String publicBaseUrl = "https://api-dev.kenyacares.minet.co.ke";

    /** Where the "Continue" button on the result pages leads (the visitor web app). */
    private String appUrl = "https://app.inboundtravelhealthinsurance.ke/login";

    private BigDecimal adultPremium = new BigDecimal("44.00");
    private BigDecimal minorPremium = new BigDecimal("22.00");
    private String currency = "USD";

    /**
     * Currency the visitor is actually charged in. Prices are held in {@code currency}; when this differs, the
     * amount is converted at the fixed {@code exchangeRate} each time a payment is started. Tingg accepts only the currencies
     * enabled for the merchant's country (KES for Kenya).
     */
    private String paymentCurrency = "KES";

    /**
     * TEMPORARY: the phone number sent to Tingg instead of the visitor's own. Tingg's card form refused
     * non-Kenyan numbers for the Kenya merchant account. Set it empty to send the visitor's number again.
     */
    private String paymentPhone = "254700000000";

    /**
     * Fixed rate used when {@code paymentCurrency} differs from {@code currency}: units of the payment currency per
     * one unit of the price currency (KES per USD). There is no exchange-rate API; update it when the rate moves.
     */
    private BigDecimal exchangeRate = new BigDecimal("130.00");

    /** How long an unpaid application is kept before it is expired and its quota released. */
    private Duration applicationExpiry = Duration.ofHours(24);

    private final Eta eta = new Eta();

    /** The configured policies in rotation order: {@code policyIds}, else {@code policyId}, else none. */
    public List<UUID> configuredPolicyIds() {
        if (policyIds != null && !policyIds.isEmpty()) {
            return List.copyOf(policyIds);
        }
        return policyId != null ? List.of(policyId) : List.of();
    }

    private final Ocr ocr = new Ocr();

    @Getter
    @Setter
    public static class Eta {

        /** When true a missing eTA blocks the purchase; false (default) records the result but never blocks. */
        private boolean enforce = false;

        /** When true (default) the stub reports a paid eTA for every passport, for demos until a real source exists. */
        private boolean simulate = true;

        /** Passport numbers the development stub reports as holding a paid eTA. Empty by default (fails closed). */
        private List<String> stubPaidPassports = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Ocr {

        /** The Tesseract executable; installed in the runtime image (see Dockerfile). */
        private String tesseractPath = "tesseract";

        /** Longest a single Tesseract run may take. */
        private Duration timeout = Duration.ofSeconds(20);

        /** Passport scans allowed per client IP per minute. */
        private int maxScansPerMinute = 10;

        /** Tesseract processes allowed to run at once; further scans wait briefly, then get a 503. */
        private int maxConcurrent = 2;
    }
}

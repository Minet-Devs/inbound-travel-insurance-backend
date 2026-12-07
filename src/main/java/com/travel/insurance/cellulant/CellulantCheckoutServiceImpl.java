package com.travel.insurance.cellulant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.cellulant.dto.CellulantPaymentStatus;
import com.travel.insurance.cellulant.dto.CheckoutLinkRequest;
import com.travel.insurance.cellulant.dto.CheckoutLinkResponse;
import com.travel.insurance.config.CellulantProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CellulantCheckoutServiceImpl implements CellulantCheckoutService {

    private final CellulantProperties properties;
    private final CellulantPayloadEncryptor encryptor;
    private final ObjectMapper objectMapper;
    private final CellulantStatusClient statusClient;

    @Override
    public CheckoutLinkResponse createCheckoutLink(CheckoutLinkRequest request) {
        requireConfigured();
        String merchantTransactionId = StringUtils.hasText(request.merchantTransactionId())
                ? request.merchantTransactionId() : newMerchantTransactionId();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("merchantTransactionID", merchantTransactionId);
        payload.put("requestAmount", request.amount().toPlainString());
        payload.put("currencyCode", request.currencyCode());
        payload.put("accountNumber", request.accountNumber());
        payload.put("serviceCode", properties.getServiceCode());
        payload.put("countryCode", properties.getCountryCode());
        payload.put("MSISDN", normalizeMsisdn(request.msisdn()));
        payload.put("customerFirstName", request.customerFirstName());
        payload.put("customerLastName", request.customerLastName());
        payload.put("customerEmail", request.customerEmail());
        payload.put("successRedirectUrl", request.successRedirectUrl());
        payload.put("failRedirectUrl", request.failRedirectUrl());
        payload.put("paymentWebhookUrl", properties.getWebhookUrl());
        if (StringUtils.hasText(request.description())) {
            payload.put("requestDescription", request.description());
        }

        String paymentUrl = UriComponentsBuilder.fromUriString(properties.getCheckoutUrl())
                .queryParam("accessKey", properties.getAccessKey())
                .queryParam("params", encryptor.encrypt(toJson(payload)))
                .queryParam("countryCode", properties.getCountryCode())
                .build().toUriString();
        return new CheckoutLinkResponse(merchantTransactionId, paymentUrl);
    }

    @Override
    public CellulantPaymentStatus queryPaymentStatus(String merchantTransactionId) {
        if (!StringUtils.hasText(properties.getApiUrl()) || !StringUtils.hasText(properties.getClientId())
                || !StringUtils.hasText(properties.getClientSecret()) || !StringUtils.hasText(properties.getServiceCode())) {
            throw new CellulantClientException("Cellulant status API is not configured");
        }
        return statusClient.queryStatus(merchantTransactionId);
    }

    private void requireConfigured() {
        if (!StringUtils.hasText(properties.getCheckoutUrl()) || !StringUtils.hasText(properties.getServiceCode())
                || !StringUtils.hasText(properties.getAccessKey()) || !StringUtils.hasText(properties.getSecretKey())
                || !StringUtils.hasText(properties.getIvKey()) || !StringUtils.hasText(properties.getCountryCode())
                || !StringUtils.hasText(properties.getWebhookUrl())) {
            throw new IllegalStateException("Cellulant checkout is not configured");
        }
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to serialise the Cellulant checkout payload", e);
        }
    }

    /** Tingg rejects an order id containing special characters (a hyphenated UUID fails), so only letters and digits. */
    public static String newMerchantTransactionId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * Tingg expects the number as digits only, in international form without a leading "+" (254712345678). Spaces,
     * dashes and "+" are removed, a "00" international prefix is dropped, and a Kenyan local number (0712345678) gets
     * the 254 prefix when the merchant country is Kenya.
     */
    String normalizeMsisdn(String msisdn) {
        String digits = msisdn == null ? "" : msisdn.replaceAll("\\D", "");
        if (digits.startsWith("00")) {
            digits = digits.substring(2);
        } else if (digits.startsWith("0") && "KE".equalsIgnoreCase(properties.getCountryCode())) {
            digits = "254" + digits.substring(1);
        }
        return digits;
    }
}

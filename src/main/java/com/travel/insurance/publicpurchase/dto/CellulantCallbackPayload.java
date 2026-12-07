package com.travel.insurance.publicpurchase.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;

/** Tingg's payment notification; only the fields the purchase flow reads. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CellulantCallbackPayload(
        String checkoutRequestID,
        @JsonAlias({"merchantRequestID"}) String merchantTransactionID,
        Integer requestStatusCode,
        BigDecimal requestAmount,
        String requestCurrencyCode) {
}

package com.travel.insurance.cellulant.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record CheckoutLinkRequest(
        @NotNull @DecimalMin("0.01") BigDecimal amount,
        @NotBlank String currencyCode,
        @NotBlank String accountNumber,
        @NotBlank String msisdn,
        @NotBlank String customerFirstName,
        @NotBlank String customerLastName,
        @NotBlank @Email String customerEmail,
        @NotBlank String successRedirectUrl,
        @NotBlank String failRedirectUrl,
        String description,
        /** Optional; a random UUID is generated when omitted. Must be unique per request. */
        String merchantTransactionId) {
}

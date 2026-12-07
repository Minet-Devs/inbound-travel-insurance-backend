package com.travel.insurance.publicpurchase.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.travel.insurance.publicpurchase.PaymentAttemptStatus;

import java.math.BigDecimal;

/** Deliberately carries no personal data: the application id is in the browser URL. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PaymentStatusResponse(
        PaymentAttemptStatus status,
        String reference,
        BigDecimal amount,
        String currency,
        String paymentReference) {
}

package com.travel.insurance.cellulant.dto;

import java.math.BigDecimal;

/** The subset of Tingg's payment status that the purchase flow needs. */
public record CellulantPaymentStatus(
        Integer requestStatusCode,
        BigDecimal requestAmount,
        String requestCurrencyCode,
        String checkoutRequestId,
        String paymentReference) {

    /** 178 = fully paid, 183 = paid and accepted by the merchant. */
    public boolean isPaid() {
        return requestStatusCode != null && (requestStatusCode == 178 || requestStatusCode == 183);
    }
}

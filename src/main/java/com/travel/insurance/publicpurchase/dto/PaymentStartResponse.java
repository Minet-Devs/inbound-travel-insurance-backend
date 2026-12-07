package com.travel.insurance.publicpurchase.dto;

import java.math.BigDecimal;

/**
 * The checkout link plus what will actually be charged: the application price converted to the payment currency
 * at the live {@code exchangeRate} (1 when the two currencies are the same).
 */
public record PaymentStartResponse(String checkoutUrl, BigDecimal chargedAmount, String chargedCurrency,
                                   BigDecimal exchangeRate) {
}

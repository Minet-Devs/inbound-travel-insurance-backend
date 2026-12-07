package com.travel.insurance.publicpurchase.dto;

import com.travel.insurance.publicpurchase.PurchaseApplicationStatus;

import java.math.BigDecimal;
import java.util.UUID;

public record PurchaseApplicationResponse(
        UUID applicationId,
        String reference,
        PurchaseApplicationStatus status,
        BigDecimal amount,
        String currency) {
}

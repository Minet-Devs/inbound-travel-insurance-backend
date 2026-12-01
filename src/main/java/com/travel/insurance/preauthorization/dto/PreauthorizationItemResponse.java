package com.travel.insurance.preauthorization.dto;

import com.travel.insurance.preauthorization.PreauthorizationItemDecision;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record PreauthorizationItemResponse(
        UUID id,
        String description,
        BigDecimal quantity,
        BigDecimal unitPrice,
        BigDecimal amount,
        LocalDate serviceDate,
        UUID enhancementId,
        Integer roundNumber,
        PreauthorizationItemDecision decision,
        BigDecimal approvedAmount,
        String decisionComment
) {

    public PreauthorizationItemResponse(UUID id, String description, BigDecimal quantity, BigDecimal unitPrice,
                                        BigDecimal amount, LocalDate serviceDate) {
        this(id, description, quantity, unitPrice, amount, serviceDate, null, null, null, null, null);
    }
}

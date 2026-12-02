package com.travel.insurance.preauthorization.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One submission round; {@code decidedAt == null} means the round is awaiting a decision. */
public record PreauthorizationEnhancementResponse(
        UUID id,
        int roundNumber,
        UUID medicalServiceId,
        String medicalServiceName,
        BigDecimal requestedAmount,
        BigDecimal approvedAmount,
        String decisionReason,
        UUID decidedBy,
        Instant decidedAt,
        Instant createdDate,
        UUID createdBy,
        List<PreauthorizationItemResponse> items,
        /** True for an inpatient discharge request round. */
        boolean discharge,
        /** The provider's note on the round (e.g. discharge summary). */
        String note
) {
}

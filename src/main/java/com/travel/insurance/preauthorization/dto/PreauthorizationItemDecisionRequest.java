package com.travel.insurance.preauthorization.dto;

import com.travel.insurance.preauthorization.PreauthorizationItemDecision;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Decision on one service line. {@code approvedAmount} applies to APPROVED lines only and defaults to the
 * line's full amount; it may not exceed it. DECLINED lines are approved at zero.
 */
public record PreauthorizationItemDecisionRequest(
        @NotNull UUID itemId,
        @NotNull PreauthorizationItemDecision decision,
        @PositiveOrZero BigDecimal approvedAmount,
        @Size(max = 1000) String comment
) {
}

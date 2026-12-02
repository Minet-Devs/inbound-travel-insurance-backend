package com.travel.insurance.preauthorization.dto;

import com.travel.insurance.preauthorization.PreauthorizationStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * Decision on the pending round of a pre-authorization.
 *
 * <ul>
 *   <li>{@code items} — one decision per service line of the pending round. When the round has lines,
 *       every line must be decided and {@code approvedAmount} is ignored (the round's approved amount is
 *       the sum of the approved lines).</li>
 *   <li>{@code approvedAmount} — only for a round without service lines: the amount approved in this
 *       round (defaults to the round's requested amount).</li>
 * </ul>
 * The pre-authorization's approved amount accumulates across rounds.
 */
public record PreauthorizationDecisionRequest(
        @NotNull PreauthorizationStatus status,
        @Positive BigDecimal approvedAmount,
        @Size(max = 1000) String reason,
        @Valid List<PreauthorizationItemDecisionRequest> items
) {

    public PreauthorizationDecisionRequest(PreauthorizationStatus status, BigDecimal approvedAmount, String reason) {
        this(status, approvedAmount, reason, null);
    }
}

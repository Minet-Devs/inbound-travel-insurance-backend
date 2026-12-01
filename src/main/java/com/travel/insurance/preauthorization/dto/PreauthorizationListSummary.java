package com.travel.insurance.preauthorization.dto;

import com.travel.insurance.preauthorization.PreauthorizationStatus;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Status-tab counts for the pre-authorization list, over the list's filters minus {@code status}.
 * {@code countsByStatus} has an entry for every status, zero included.
 */
public record PreauthorizationListSummary(
        long total,
        Map<PreauthorizationStatus, Long> countsByStatus,
        BigDecimal totalRequestedAmount,
        BigDecimal totalApprovedAmount
) {
}

package com.travel.insurance.visitorbenefit.dto;

import com.travel.insurance.visitor.VisitorStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record VisitorBenefitResponse(
        UUID id,
        UUID visitorId,
        UUID benefitId,
        String benefitName,
        BigDecimal limitAmount,
        BigDecimal utilizedAmount,
        BigDecimal balance,
        VisitorStatus status,
        Instant createdDate,
        Instant updatedDate,
        LocalDate expiryDate
) {
}

package com.travel.insurance.preauthorization.dto;

import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.domain.VisitType;
import com.travel.insurance.preauthorization.PreauthorizationStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PreauthorizationResponse(
        UUID id,
        UUID policyId,
        UUID insurerId,
        UUID visitorId,
        String visitorName,
        String passportNumber,
        UUID icd11CodeId,
        String icd11Code,
        String icd11Title,
        UUID benefitId,
        String benefitName,
        UUID serviceProviderId,
        String serviceProviderName,
        UUID medicalServiceId,
        String medicalServiceName,
        BigDecimal requestedAmount,
        BigDecimal approvedAmount,
        String serviceDescription,
        String decisionReason,
        PreauthorizationStatus status,
        Instant createdDate,
        Instant updatedDate,
        UUID decidedBy,
        Instant decidedAt,
        List<PreauthorizationItemResponse> preauthorizationItems,
        Boolean convertedToClaim,
        VisitType visitType,
        LocalDate treatmentDate,
        LocalDate dischargeDate,
        BigDecimal exchangeRate,
        BigDecimal approvedAmountInDollars,
        /** Submission rounds, oldest first; {@code preauthorizationItems} is all rounds' lines flattened. */
        List<PreauthorizationEnhancementResponse> enhancements,
        /** DIRECT when raised by the facility in the Minet provider portal, otherwise PROXY. */
        String submissionChannel,
        /** MINET when created in Minet and imported (read-only here for non-admins), else INBOUND. */
        RecordSource source
) {
}

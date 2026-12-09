package com.travel.insurance.preauthorization;

import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.VisitType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A pre-authorization created in Minet, already matched to our visitor, benefit and service provider.
 * Minet decides these; the policy's status is not re-checked here.
 *
 * @param minetStatus Minet's status name as sent; kept verbatim and mapped with {@link MinetPreauthStatus}
 */
public record MinetPreauthImport(
        String minetPreauthId,
        String minetPreauthNumber,
        MinetCaptureType type,
        String minetStatus,
        UUID visitorId,
        UUID benefitId,
        UUID serviceProviderId,
        UUID icd11CodeId,
        String serviceDescription,
        VisitType visitType,
        LocalDate treatmentDate,
        LocalDate dischargeDate,
        BigDecimal requestedAmount,
        BigDecimal approvedAmount,
        List<Item> items) {

    public record Item(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal amount,
                       LocalDate serviceDate) {
    }
}

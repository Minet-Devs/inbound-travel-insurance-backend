package com.travel.insurance.claim;

import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.VisitType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A claim created in Minet, already matched to our visitor, benefit and service provider. Minet is the
 * source of truth for these claims: eligibility and benefits were checked there, so the policy's status
 * is not re-checked here.
 *
 * @param preauthorizationId our pre-authorization the claim was made against, when Minet sent one
 * @param minetStatus        Minet's status name as sent (e.g. {@code Pending}); kept verbatim
 * @param claimedAmount      used when Minet sends no invoices; otherwise the invoices' total wins
 */
public record MinetClaimImport(
        String minetClaimId,
        String minetClaimNumber,
        MinetCaptureType type,
        String minetStatus,
        UUID visitorId,
        UUID benefitId,
        UUID serviceProviderId,
        UUID preauthorizationId,
        Set<UUID> diagnosisIds,
        String description,
        VisitType visitType,
        String currency,
        BigDecimal claimedAmount,
        BigDecimal approvedAmount,
        List<Invoice> invoices) {

    public record Invoice(String invoiceNumber, LocalDate issueDate, BigDecimal totalAmount, List<Item> items) {
    }

    public record Item(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal amount,
                       LocalDate serviceDate) {
    }
}

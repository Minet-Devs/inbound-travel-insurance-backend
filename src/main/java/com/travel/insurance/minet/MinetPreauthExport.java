package com.travel.insurance.minet;

import java.math.BigDecimal;

/**
 * Full current state of one pre-authorization raised here, as Minet's integrations service takes it
 * ({@code POST /inbound-claims/inbound-preauths}). {@code eventId} is unique per change, so a resend of the same
 * change is recognised; dates are {@code yyyy-MM-dd}, times ISO-8601 instants.
 */
public record MinetPreauthExport(
        String eventId,
        String inboundPreauthId,
        String status,
        String visitType,
        BigDecimal requestedAmount,
        BigDecimal approvedAmount,
        BigDecimal exchangeRate,
        BigDecimal approvedAmountInDollars,
        String treatmentDate,
        String dischargeDate,
        String serviceDescription,
        String decisionReason,
        String decidedBy,
        String decidedAt,
        String requestedBy,
        String requestedAt,
        String changedAt,
        Member member,
        Provider provider,
        String benefitName,
        String insurerName,
        String diagnosisCode,
        String diagnosisDescription,
        String schemePublicId) {

    /** The visitor; Minet holds the passport number as the member number. */
    public record Member(String passportNumber, String fullName) {
    }

    public record Provider(String minetServiceProviderId, String name) {
    }
}

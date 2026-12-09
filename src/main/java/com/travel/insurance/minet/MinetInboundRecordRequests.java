package com.travel.insurance.minet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Bodies Minet sends when it creates a claim or pre-authorization for a member on an INBOUND scheme. */
public final class MinetInboundRecordRequests {

    private MinetInboundRecordRequests() {
    }

    /** The member; matched by passport number. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Member(@NotBlank String passportNumber, String membershipNumber, String name) {
    }

    /**
     * The facility; matched by {@code minetServiceProviderId}. When several of our providers (branches) share
     * that id, {@code branchName} (else {@code name}) picks the one with the same name.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Provider(@NotBlank String minetServiceProviderId, String name, String branchName) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Diagnosis(String code, String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LineItem(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal amount,
                           LocalDate serviceDate) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Invoice(String invoiceNumber, LocalDate issueDate, BigDecimal totalAmount,
                          @Valid List<LineItem> items) {
    }

    /**
     * A claim checked out (direct claim) or saved (proxy) in Minet.
     *
     * @param type                    {@code DC} or {@code PROXY}
     * @param inboundPreauthReference our pre-authorization id, when the claim was made against one we hold
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Claim(
            String eventId,
            @NotBlank String minetClaimId,
            String claimNumber,
            @NotBlank String type,
            String status,
            @NotNull @Valid Member member,
            @NotNull @Valid Provider provider,
            String benefitName,
            String visitType,
            @Valid List<Diagnosis> diagnoses,
            String description,
            String currency,
            BigDecimal claimedAmount,
            BigDecimal approvedAmount,
            String inboundPreauthReference,
            @Valid List<Invoice> invoices) {
    }

    /** @param type {@code DC} or {@code PROXY} */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Preauth(
            String eventId,
            @NotBlank String minetPreauthId,
            String preauthNumber,
            @NotBlank String type,
            String status,
            @NotNull @Valid Member member,
            @NotNull @Valid Provider provider,
            String benefitName,
            String visitType,
            @Valid List<Diagnosis> diagnoses,
            String description,
            LocalDate treatmentDate,
            LocalDate dischargeDate,
            BigDecimal requestedAmount,
            BigDecimal approvedAmount,
            @Valid List<LineItem> items) {
    }

    /** @param inboundReference our id for the record; Minet keeps it as its inbound reference */
    public record ImportResponse(UUID inboundReference, boolean created) {
    }

    /**
     * Status change of a pre-authorization we hold. {@code inboundPreauthReference} (our id) finds it; the
     * rest is optional. {@code status} is Minet's own status name.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PreauthStatusUpdate(
            String eventId,
            String inboundPreauthReference,
            String preauthId,
            String preauthNumber,
            String previousStatus,
            String status,
            BigDecimal approvedAmount,
            Instant changedAt,
            List<String> comments) {
    }

    public record PreauthStatusUpdateResponse(UUID preauthorizationId, boolean applied) {
    }
}

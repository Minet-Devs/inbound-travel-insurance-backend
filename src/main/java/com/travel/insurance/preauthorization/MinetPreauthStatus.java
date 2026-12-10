package com.travel.insurance.preauthorization;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Maps Minet's pre-authorization status names to ours. Minet has ~40 statuses; most are steps of its own
 * workflow and all mean "still waiting for a decision" here. Matching ignores case, underscores and spaces.
 *
 * <p>Statuses that say nothing about the decision (the pre-auth was attached to a claim, an invoice or
 * letter was produced, the member was notified, ...) map to empty: the status is left as it is and only
 * Minet's own status name is recorded.
 */
public final class MinetPreauthStatus {

    private static final Map<String, PreauthorizationStatus> MAPPING = Map.ofEntries(
            // decided: approved
            Map.entry("APPROVED", PreauthorizationStatus.APPROVED),
            Map.entry("AGMAPPROVED", PreauthorizationStatus.APPROVED),
            Map.entry("CHANGEBENEFITAPPROVED", PreauthorizationStatus.APPROVED),
            Map.entry("EXTENDED", PreauthorizationStatus.APPROVED),
            Map.entry("PARTIALLYAPPROVED", PreauthorizationStatus.PARTIALLY_APPROVED),
            // decided: not approved
            Map.entry("REJECTED", PreauthorizationStatus.REJECTED),
            Map.entry("AGMREJECTED", PreauthorizationStatus.REJECTED),
            Map.entry("CANCELLED", PreauthorizationStatus.REJECTED),
            Map.entry("REVERSED", PreauthorizationStatus.REJECTED),
            Map.entry("DELETED", PreauthorizationStatus.REJECTED),
            // the provider has to send more
            Map.entry("REQUIREMOREINFORMATION", PreauthorizationStatus.INCOMPLETE),
            Map.entry("PENDINGDOCUMENTSUPLOAD", PreauthorizationStatus.INCOMPLETE),
            // waiting for a decision
            Map.entry("CREATED", PreauthorizationStatus.PENDING),
            Map.entry("NEW", PreauthorizationStatus.PENDING),
            Map.entry("DRAFT", PreauthorizationStatus.PENDING),
            Map.entry("OPEN", PreauthorizationStatus.PENDING),
            Map.entry("PENDING", PreauthorizationStatus.PENDING),
            Map.entry("PENDINGAPPROVAL", PreauthorizationStatus.PENDING),
            Map.entry("PENDINGPREAUTHAPPROVAL", PreauthorizationStatus.PENDING),
            Map.entry("SUBMITTED", PreauthorizationStatus.PENDING),
            Map.entry("RESUBMITTED", PreauthorizationStatus.PENDING),
            Map.entry("APPEALED", PreauthorizationStatus.PENDING),
            Map.entry("ESCALATED", PreauthorizationStatus.PENDING),
            Map.entry("AWAITINGAGMAPPROVAL", PreauthorizationStatus.PENDING),
            Map.entry("DOCUMENTSUPLOADED", PreauthorizationStatus.PENDING),
            Map.entry("COMMENTED", PreauthorizationStatus.PENDING));

    private MinetPreauthStatus() {
    }

    /** Our status for a Minet status name; empty when it does not change the decision (or is unknown). */
    public static Optional<PreauthorizationStatus> fromMinet(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(MAPPING.get(value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "")));
    }
}

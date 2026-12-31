package com.travel.insurance.preauthorization.dto;

import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.domain.SubmissionChannel;
import com.travel.insurance.preauthorization.PreauthorizationStatus;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Optional filters for {@code GET /api/v1/preauthorizations}, {@code /summary} and {@code /export},
 * bound from query parameters. List fields accept repeated or comma-separated values.
 *
 * <ul>
 *   <li>{@code insurerId} — legacy single-insurer filter, combined with {@code insurerIds}.</li>
 *   <li>{@code q} — passport number (exact), ICD-11 code or title (contains), or a pre-auth id.
 *       Visitor names are encrypted at rest and cannot be searched.</li>
 *   <li>{@code passportNumber} — exact passport number of the visitor; no such visitor means no results.</li>
 *   <li>{@code submissionChannel} — DIRECT (raised by the facility in the Minet provider portal) or PROXY.</li>
 *   <li>{@code source} — INBOUND (created in this system) or MINET (imported from Minet).</li>
 *   <li>{@code dateFrom}/{@code dateTo} — inclusive, on the created date (UTC).</li>
 * </ul>
 * Org-scoped users are always pinned to their own insurer / service provider on top of these.
 */
public record PreauthorizationSearchCriteria(
        PreauthorizationStatus status,
        String q,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
        UUID insurerId,
        List<UUID> insurerIds,
        List<UUID> serviceProviderIds,
        String passportNumber,
        SubmissionChannel submissionChannel,
        RecordSource source
) {

    public static PreauthorizationSearchCriteria none() {
        return new PreauthorizationSearchCriteria(null, null, null, null, null, null, null, null, null, null);
    }

    public static PreauthorizationSearchCriteria byInsurer(UUID insurerId) {
        return new PreauthorizationSearchCriteria(null, null, null, null, insurerId, null, null, null, null, null);
    }

    public PreauthorizationSearchCriteria withoutStatus() {
        return new PreauthorizationSearchCriteria(null, q, dateFrom, dateTo, insurerId, insurerIds,
                serviceProviderIds, passportNumber, submissionChannel, source);
    }

    public boolean hasSearch() {
        return q != null && !q.isBlank();
    }
}

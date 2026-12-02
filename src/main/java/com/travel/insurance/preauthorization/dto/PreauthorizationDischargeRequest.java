package com.travel.insurance.preauthorization.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Inpatient discharge request: the discharge date, an optional note (e.g. discharge summary) and any final
 * services not yet requested. Becomes a discharge round the approver reviews; supporting documents are
 * uploaded separately to the pre-authorization's documents endpoint.
 */
public record PreauthorizationDischargeRequest(
        @NotNull LocalDate dischargeDate,
        @Size(max = 1000) String note,
        UUID medicalServiceId,
        @Valid List<PreauthorizationItemRequest> preauthorizationItems
) {
}

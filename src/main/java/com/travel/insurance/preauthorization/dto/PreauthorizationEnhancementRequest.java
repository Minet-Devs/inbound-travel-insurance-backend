package com.travel.insurance.preauthorization.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;
import java.util.UUID;

/**
 * A new enhancement round for an INCOMPLETE pre-authorization: the additional services requested. The
 * round's requested amount is the sum of the line amounts.
 */
public record PreauthorizationEnhancementRequest(
        UUID medicalServiceId,
        @NotEmpty @Valid List<PreauthorizationItemRequest> preauthorizationItems
) {
}

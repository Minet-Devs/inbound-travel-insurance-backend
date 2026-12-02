package com.travel.insurance.visitor.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record FetchedByInsurerUpdateRequest(
        @NotEmpty List<@NotBlank String> passportNumbers
) {
}

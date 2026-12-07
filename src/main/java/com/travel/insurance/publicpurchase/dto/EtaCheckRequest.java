package com.travel.insurance.publicpurchase.dto;

import jakarta.validation.constraints.NotBlank;

public record EtaCheckRequest(@NotBlank String passportNumber, @NotBlank String nationality) {
}

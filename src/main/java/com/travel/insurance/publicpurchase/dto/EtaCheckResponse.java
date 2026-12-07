package com.travel.insurance.publicpurchase.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.travel.insurance.publicpurchase.EtaStatus;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record EtaCheckResponse(EtaStatus status, String etaReference) {
}

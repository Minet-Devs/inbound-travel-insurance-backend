package com.travel.insurance.visitorbulk.dto;

public record BulkJobErrorResponse(int rowNumber, String passportNumber, String message) {
}

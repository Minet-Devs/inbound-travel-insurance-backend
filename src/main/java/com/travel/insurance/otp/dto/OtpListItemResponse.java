package com.travel.insurance.otp.dto;

import java.time.Instant;

public record OtpListItemResponse(
        String passportNumber,
        String visitorName,
        String serviceProviderName,
        String otp,
        Instant createdTime,
        Instant expiryTime) {
}

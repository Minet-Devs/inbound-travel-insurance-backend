package com.travel.insurance.visitor.dto;

import com.travel.insurance.visitor.Gender;
import com.travel.insurance.visitor.MaritalStatus;
import com.travel.insurance.visitor.TravellerCategory;
import com.travel.insurance.visitor.VisitorStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record VisitorResponse(
        UUID id,
        UUID policyId,
        UUID insurerId,
        String fullName,
        String passportNumber,
        LocalDate dateOfBirth,
        Integer age,
        Gender gender,
        String nationality,
        String address,
        String email,
        String phoneNumber,
        LocalDate dateIn,
        LocalDate dateOut,
        LocalDate policyExpiryDate,
        MaritalStatus maritalStatus,
        String reasonForTravel,
        String facePhotoUrl,
        String underlyingConditions,
        VisitorStatus visitorStatus,
        String nextOfKinName,
        String nextOfKinPhone,
        String paymentReference,
        BigDecimal premiumAmountPaid,
        String etaReference,
        Instant entryTimestamp,
        Instant exitTimestamp,
        String portOfEntry,
        String certificateSerialNumber,
        Instant createdDate,
        Instant updatedDate,
        TravellerCategory travellerCategory
) {
}

package com.travel.insurance.publicpurchase.dto;

import com.travel.insurance.publicpurchase.PassportType;
import com.travel.insurance.visitor.Gender;
import com.travel.insurance.visitor.TravellerCategory;
import com.travel.insurance.visitor.MaritalStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record PurchaseApplicationRequest(
        @NotBlank @Size(max = 200) String fullName,
        @NotBlank String passportNumber,
        @NotNull LocalDate passportExpiryDate,
        @NotBlank String nationality,
        @NotNull @Past LocalDate dateOfBirth,
        @NotNull Gender gender,
        @NotNull MaritalStatus maritalStatus,
        @NotBlank @Email String email,
        @NotBlank String phoneNumber,
        @NotBlank @Size(max = 500) String address,
        @NotNull LocalDate dateIn,
        @NotNull LocalDate dateOut,
        @NotBlank String reasonForTravel,
        String underlyingConditions,
        String nextOfKinName,
        String nextOfKinPhone,
        String etaReference,
        Boolean passportVerified,
        String passportMrz,
        @Pattern(regexp = "^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$") String locale,
        PassportType passportType,
        TravellerCategory travellerCategory
) {
}

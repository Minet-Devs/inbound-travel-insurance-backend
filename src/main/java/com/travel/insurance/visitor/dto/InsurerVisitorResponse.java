package com.travel.insurance.visitor.dto;

import com.travel.insurance.visitor.Gender;

import java.time.LocalDate;

/** Visitor summary served to an insurer fetching its visitors. */
public record InsurerVisitorResponse(
        String fullName,
        String passportNumber,
        LocalDate dateOfBirth,
        Gender gender,
        String nationality,
        Integer age,
        LocalDate dateIn,
        LocalDate dateOut,
        String certificateSerialNumber,
        boolean fetchedByInsurer) {
}

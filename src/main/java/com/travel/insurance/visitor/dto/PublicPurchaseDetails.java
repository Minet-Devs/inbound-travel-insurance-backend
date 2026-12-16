package com.travel.insurance.visitor.dto;

import com.travel.insurance.visitor.TravellerCategory;

import java.time.LocalDate;

/** Extra identity details captured by the public purchase flow, stored with the visitor. */
public record PublicPurchaseDetails(
        LocalDate passportExpiryDate,
        boolean passportVerified,
        String passportMrz,
        String locale,
        TravellerCategory travellerCategory
) {
}

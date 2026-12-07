package com.travel.insurance.publicpurchase.scan;

import java.time.LocalDate;

/**
 * What the passport scan found, for pre-filling the purchase form. {@code mrz} holds the MRZ lines joined by a
 * newline, ready to send back as {@code passportMrz} with {@code passportVerified=true} when {@code valid} is true.
 * Every field is null when {@code found} is false.
 */
public record PassportScanResponse(
        boolean found,
        boolean valid,
        String documentNumber,
        String nationality,
        String issuingState,
        LocalDate dateOfBirth,
        LocalDate expiryDate,
        MrzResult.Sex sex,
        String surname,
        String givenNames,
        String mrz) {

    public static PassportScanResponse notFound() {
        return new PassportScanResponse(false, false, null, null, null, null, null, null, null, null, null);
    }

    static PassportScanResponse from(MrzResult r) {
        return new PassportScanResponse(true, r.valid(), r.documentNumber(), r.nationality(), r.issuingState(),
                r.dateOfBirth(), r.expiryDate(), r.sex(), r.surname(), r.givenNames(), String.join("\n", r.lines()));
    }
}

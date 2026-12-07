package com.travel.insurance.publicpurchase.scan;

import java.time.LocalDate;
import java.util.List;

/** A TD3 MRZ read from OCR text. {@code valid} means every check digit on line 2 agreed. */
public record MrzResult(
        /** Both MRZ lines as read, after OCR fix-ups (line 1 is absent when it could not be read). */
        List<String> lines,
        String documentNumber,
        /** ISO 3166-1 alpha-3 (ICAO-only codes such as "D" mapped). */
        String nationality,
        String issuingState,
        LocalDate dateOfBirth,
        LocalDate expiryDate,
        Sex sex,
        /** Empty when line 1 could not be read. */
        String surname,
        String givenNames,
        boolean valid) {

    public enum Sex { M, F, X }
}

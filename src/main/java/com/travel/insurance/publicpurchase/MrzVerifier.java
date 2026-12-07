package com.travel.insurance.publicpurchase;

import com.travel.insurance.publicpurchase.scan.MrzParser;
import com.travel.insurance.visitor.Gender;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Locale;

/**
 * Parses a passport's two-line TD3 machine-readable zone (ICAO 9303), checks the document-number, birth-date and expiry check digits (the personal-number and composite digits are ignored, as in {@link MrzParser}), and compares the
 * result with the details the visitor submitted. Only the first nine characters of a longer passport number are
 * carried in the document-number field, so those are what is compared.
 */
@Component
public class MrzVerifier {

    private static final int LINE_LENGTH = 44;
    private static final int[] WEIGHTS = {7, 3, 1};

    /** @throws IllegalArgumentException when the MRZ is malformed, fails a check digit or disagrees with the submission */
    public void verify(String mrz, String passportNumber, String nationality, LocalDate dateOfBirth,
                       LocalDate expiryDate, Gender gender) {
        String[] lines = mrz == null ? new String[0] : mrz.trim().toUpperCase(Locale.ROOT).split("\\s*\\R\\s*");
        // The scanner may only find the second line, so one line is accepted; names are not compared anyway.
        boolean shapeOk = (lines.length == 1 || lines.length == 2)
                && java.util.Arrays.stream(lines).allMatch(l -> l.length() == LINE_LENGTH);
        if (!shapeOk) {
            throw new IllegalArgumentException("Passport MRZ must be one or two lines of 44 characters");
        }
        String line = lines[lines.length - 1];
        String documentNumber = line.substring(0, 9);
        requireCheckDigit(documentNumber, line.charAt(9), "document number");
        requireCheckDigit(line.substring(13, 19), line.charAt(19), "date of birth");
        requireCheckDigit(line.substring(21, 27), line.charAt(27), "expiry date");

        String expectedNumber = passportNumber.length() > 9 ? passportNumber.substring(0, 9) : passportNumber;
        if (!documentNumber.replace("<", "").equals(expectedNumber)) {
            throw new IllegalArgumentException("Passport MRZ does not match the passport number");
        }
        if (!MrzParser.countryCode(line.substring(10, 13)).equals(nationality)) {
            throw new IllegalArgumentException("Passport MRZ does not match the nationality");
        }
        if (!parseBirthDate(line.substring(13, 19)).equals(dateOfBirth)) {
            throw new IllegalArgumentException("Passport MRZ does not match the date of birth");
        }
        if (!parseDate(line.substring(21, 27), 2000).equals(expiryDate)) {
            throw new IllegalArgumentException("Passport MRZ does not match the expiry date");
        }
        char sex = line.charAt(20);
        if (sex != '<' && !((sex == 'F' && gender == Gender.FEMALE) || (sex == 'M' && gender == Gender.MALE))) {
            throw new IllegalArgumentException("Passport MRZ does not match the sex");
        }
    }

    private static void requireCheckDigit(String data, char check, String field) {
        if (!Character.isDigit(check) || checkDigit(data) != check - '0') {
            throw new IllegalArgumentException("Passport MRZ check digit is invalid for the " + field);
        }
    }

    static int checkDigit(String data) {
        int sum = 0;
        for (int i = 0; i < data.length(); i++) {
            char c = data.charAt(i);
            int value;
            if (c >= '0' && c <= '9') {
                value = c - '0';
            } else if (c >= 'A' && c <= 'Z') {
                value = c - 'A' + 10;
            } else if (c == '<') {
                value = 0;
            } else {
                throw new IllegalArgumentException("Passport MRZ contains an invalid character");
            }
            sum += value * WEIGHTS[i % 3];
        }
        return sum % 10;
    }

    /** A two-digit year after the current one is read as the last century. */
    private static LocalDate parseBirthDate(String yymmdd) {
        int year = Integer.parseInt(yymmdd.substring(0, 2));
        int currentYear = LocalDate.now().getYear() % 100;
        return parseDate(yymmdd, year > currentYear ? 1900 : 2000);
    }

    private static LocalDate parseDate(String yymmdd, int century) {
        try {
            return LocalDate.of(century + Integer.parseInt(yymmdd.substring(0, 2)),
                    Integer.parseInt(yymmdd.substring(2, 4)), Integer.parseInt(yymmdd.substring(4, 6)));
        } catch (java.time.DateTimeException | NumberFormatException e) {
            throw new IllegalArgumentException("Passport MRZ contains an invalid date");
        }
    }
}

package com.travel.insurance.publicpurchase;

import com.travel.insurance.visitor.Gender;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MrzVerifierTest {

    private static final LocalDate DOB = LocalDate.of(1990, 2, 14);
    private static final LocalDate EXPIRY = LocalDate.of(2030, 5, 1);

    private final MrzVerifier verifier = new MrzVerifier();

    /** Builds a valid TD3 MRZ for the given document number / nationality / sex, with correct check digits. */
    private static String mrz(String documentNumber, String nationality, char sex) {
        String doc = (documentNumber + "<<<<<<<<<").substring(0, 9);
        String dob = "900214";
        String expiry = "300501";
        String personal = "<<<<<<<<<<<<<<";
        String body = doc + MrzVerifier.checkDigit(doc) + nationality + dob + MrzVerifier.checkDigit(dob) + sex
                + expiry + MrzVerifier.checkDigit(expiry) + personal + MrzVerifier.checkDigit(personal);
        String composite = body.substring(0, 10) + body.substring(13, 20) + body.substring(21, 43);
        String line1 = ("P<" + nationality + "DOE<<JANE<MARY" + "<".repeat(44)).substring(0, 44);
        return line1 + "\n" + body + MrzVerifier.checkDigit(composite);
    }

    @Test
    void checkDigitMatchesIcaoExample() {
        assertThat(MrzVerifier.checkDigit("L898902C3")).isEqualTo(6);
        assertThat(MrzVerifier.checkDigit("740812")).isEqualTo(2);
    }

    @Test
    void acceptsAnMrzThatAgreesWithTheSubmittedDetails() {
        assertThatCode(() -> verifier.verify(mrz("A1234567", "GBR", 'F'), "A1234567", "GBR", DOB, EXPIRY,
                Gender.FEMALE)).doesNotThrowAnyException();
    }

    @Test
    void acceptsAnUnspecifiedSex() {
        assertThatCode(() -> verifier.verify(mrz("A1234567", "GBR", '<'), "A1234567", "GBR", DOB, EXPIRY,
                Gender.MALE)).doesNotThrowAnyException();
    }

    @Test
    void rejectsAWrongCheckDigit() {
        String valid = mrz("A1234567", "GBR", 'F');
        // Corrupt the date-of-birth check digit (position 19 of the second line, which starts at index 45).
        int index = 45 + 19;
        char original = valid.charAt(index);
        String broken = valid.substring(0, index) + (original == '9' ? '8' : '9') + valid.substring(index + 1);
        assertThatThrownBy(() -> verifier.verify(broken, "A1234567", "GBR", DOB, EXPIRY, Gender.FEMALE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("check digit");
    }

    @Test
    void rejectsDetailsThatDisagreeWithTheMrz() {
        String mrz = mrz("A1234567", "GBR", 'F');
        assertThatThrownBy(() -> verifier.verify(mrz, "B7654321", "GBR", DOB, EXPIRY, Gender.FEMALE))
                .hasMessageContaining("passport number");
        assertThatThrownBy(() -> verifier.verify(mrz, "A1234567", "UGA", DOB, EXPIRY, Gender.FEMALE))
                .hasMessageContaining("nationality");
        assertThatThrownBy(() -> verifier.verify(mrz, "A1234567", "GBR", DOB.plusDays(1), EXPIRY, Gender.FEMALE))
                .hasMessageContaining("date of birth");
        assertThatThrownBy(() -> verifier.verify(mrz, "A1234567", "GBR", DOB, EXPIRY.plusDays(1), Gender.FEMALE))
                .hasMessageContaining("expiry date");
        assertThatThrownBy(() -> verifier.verify(mrz, "A1234567", "GBR", DOB, EXPIRY, Gender.MALE))
                .hasMessageContaining("sex");
    }

    @Test
    void rejectsAMalformedMrz() {
        assertThatThrownBy(() -> verifier.verify("not an mrz", "A1234567", "GBR", DOB, EXPIRY, Gender.FEMALE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> verifier.verify(null, "A1234567", "GBR", DOB, EXPIRY, Gender.FEMALE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void comparesOnlyTheFirstNineCharactersOfALongerPassportNumber() {
        assertThatCode(() -> verifier.verify(mrz("A12345678", "GBR", 'F'), "A12345678901", "GBR", DOB, EXPIRY,
                Gender.FEMALE)).doesNotThrowAnyException();
    }

    @Test
    void acceptsTheSecondLineAlone() {
        String secondLine = mrz("A1234567", "GBR", 'F').split("\n")[1];
        assertThatCode(() -> verifier.verify(secondLine, "A1234567", "GBR", DOB, EXPIRY, Gender.FEMALE))
                .doesNotThrowAnyException();
    }

    @Test
    void ignoresTheCompositeCheckDigit() {
        String valid = mrz("A1234567", "GBR", 'F');
        String wrongComposite = valid.substring(0, valid.length() - 1) + (valid.endsWith("9") ? "8" : "9");
        assertThatCode(() -> verifier.verify(wrongComposite, "A1234567", "GBR", DOB, EXPIRY, Gender.FEMALE))
                .doesNotThrowAnyException();
    }

    @Test
    void mapsIcaoNationalityCodesToIso() {
        assertThatCode(() -> verifier.verify(mrz("A1234567", "D<<", 'F'), "A1234567", "DEU", DOB, EXPIRY,
                Gender.FEMALE)).doesNotThrowAnyException();
    }

    @Test
    void acceptsWhatTheScannerProduces() {
        var scanned = com.travel.insurance.publicpurchase.scan.MrzParser.parse(mrz("A1234567", "GBR", 'F')).orElseThrow();
        assertThatCode(() -> verifier.verify(String.join("\n", scanned.lines()), "A1234567", "GBR", DOB, EXPIRY,
                Gender.FEMALE)).doesNotThrowAnyException();
    }
}

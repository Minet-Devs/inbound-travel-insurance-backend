package com.travel.insurance.publicpurchase.scan;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class MrzParserTest {

    private static final String ICAO_L1 = "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<";
    private static final String ICAO_L2 = "L898902C36UTO7408122F1204159ZE184226B<<<<<10";

    // MRZs of specimen passports: shorter lines and unusual fillers are common in real documents.
    private static final String TWN_L1 = "P<TWNLIN<<MEI<HUA<<<<<<<<<<<<<<<<<<<<<<<<<<<<";
    private static final String TWN_L2 = "8888003717TWN8801018F2712251A234567893<<<<10";
    private static final String GGY_L1 = "P<GBRGUERNSEY<SPECIMEN<<ANGELA<ZOE<<<<<<<<<<";
    private static final String GGY_L2 = "6005008276GBR8812049F2201199<<<<<<<<<<<<<<08";
    // The specimen's own line 1 omits the country code ("P<TAPIA<JUAN<..."), so a well-formed one is used here.
    private static final String ESP_L1 = "P<ESPTAPIA<<JUAN<DASEC<<<<<<<<<<<<<<<<<<<<<";
    private static final String ESP_L2 = "KV24247253ESP7809062M3202193A3064941000<<<30";

    @Test
    void checkDigitMatchesIcaoExample() {
        assertThat(MrzParser.checkDigit("L898902C3")).isEqualTo(6);
        assertThat(MrzParser.checkDigit("740812")).isEqualTo(2);
        assertThat(MrzParser.checkDigit("120415")).isEqualTo(9);
    }

    @Test
    void parsesTheIcaoSpecimen() {
        MrzResult r = MrzParser.parse(ICAO_L1 + "\n" + ICAO_L2).orElseThrow();

        assertThat(r.valid()).isTrue();
        assertThat(r.documentNumber()).isEqualTo("L898902C3");
        assertThat(r.nationality()).isEqualTo("UTO");
        assertThat(r.issuingState()).isEqualTo("UTO");
        assertThat(r.dateOfBirth()).isEqualTo(LocalDate.of(1974, 8, 12));
        assertThat(r.expiryDate()).isEqualTo(LocalDate.of(2012, 4, 15));
        assertThat(r.sex()).isEqualTo(MrzResult.Sex.F);
        assertThat(r.surname()).isEqualTo("ERIKSSON");
        assertThat(r.givenNames()).isEqualTo("ANNA MARIA");
        assertThat(r.lines()).containsExactly(ICAO_L1, ICAO_L2);
    }

    @Test
    void parsesSpecimenPassports() {
        MrzResult twn = MrzParser.parse(TWN_L1 + "\n" + TWN_L2).orElseThrow();
        assertThat(twn.valid()).isTrue();
        assertThat(twn.documentNumber()).isEqualTo("888800371");
        assertThat(twn.nationality()).isEqualTo("TWN");
        assertThat(twn.dateOfBirth()).isEqualTo(LocalDate.of(1988, 1, 1));
        assertThat(twn.expiryDate()).isEqualTo(LocalDate.of(2027, 12, 25));
        assertThat(twn.surname()).isEqualTo("LIN");
        assertThat(twn.givenNames()).isEqualTo("MEI HUA");

        MrzResult ggy = MrzParser.parse(GGY_L1 + "\n" + GGY_L2).orElseThrow();
        assertThat(ggy.valid()).isTrue();
        assertThat(ggy.documentNumber()).isEqualTo("600500827");
        assertThat(ggy.nationality()).isEqualTo("GBR");
        assertThat(ggy.dateOfBirth()).isEqualTo(LocalDate.of(1988, 12, 4));
        assertThat(ggy.expiryDate()).isEqualTo(LocalDate.of(2022, 1, 19));
        assertThat(ggy.givenNames()).isEqualTo("ANGELA ZOE");

        MrzResult esp = MrzParser.parse(ESP_L1 + "\n" + ESP_L2).orElseThrow();
        assertThat(esp.valid()).isTrue();
        assertThat(esp.documentNumber()).isEqualTo("KV2424725");
        assertThat(esp.nationality()).isEqualTo("ESP");
        assertThat(esp.sex()).isEqualTo(MrzResult.Sex.M);
        assertThat(esp.dateOfBirth()).isEqualTo(LocalDate.of(1978, 9, 6));
        assertThat(esp.expiryDate()).isEqualTo(LocalDate.of(2032, 2, 19));
        assertThat(esp.surname()).isEqualTo("TAPIA");
    }

    @Test
    void treatsAnMrzMadeOfPlaceholdersAsNotFound() {
        // A specimen whose line 2 is all "X" has no digits to read.
        String l1 = "L<GBRFOURNIER<<EVANGELINEMARIE<<<<<<<<<<<<<<<<";
        String l2 = "XXXXXXXXXXGBR910918XFXXXXXXX<<<<<<<<<<<<<<XX";
        assertThat(MrzParser.parse(l1 + "\n" + l2)).isEmpty();
    }

    @Test
    void fixesCommonOcrConfusions() {
        // Letters read as digits in the dates, digits read as letters in the country, "<" read as "«".
        String noisy = ICAO_L1.replace('<', '«') + "\n"
                + "L898902C36UT07408I22F12O4159ZE184226B<<<<<10";
        MrzResult r = MrzParser.parse(noisy).orElseThrow();

        assertThat(r.valid()).isTrue();
        assertThat(r.nationality()).isEqualTo("UTO");
        assertThat(r.dateOfBirth()).isEqualTo(LocalDate.of(1974, 8, 12));
        assertThat(r.expiryDate()).isEqualTo(LocalDate.of(2012, 4, 15));
    }

    @Test
    void resolvesAmbiguousCharactersInThePassportNumberViaItsCheckDigit() {
        // The number "L898902C3" misread with 0 for O would still pass here; use a letter/digit swap in the number.
        String l2 = "L8989O2C36UTO7408122F1204159ZE184226B<<<<<10";
        MrzResult r = MrzParser.parse(ICAO_L1 + "\n" + l2).orElseThrow();

        assertThat(r.valid()).isTrue();
        assertThat(r.documentNumber()).isEqualTo("L898902C3");
    }

    @Test
    void parsesWhenOnlyTheSecondLineIsPresent() {
        MrzResult r = MrzParser.parse(ICAO_L2).orElseThrow();

        assertThat(r.valid()).isTrue();
        assertThat(r.documentNumber()).isEqualTo("L898902C3");
        assertThat(r.surname()).isEmpty();
        assertThat(r.lines()).containsExactly(ICAO_L2);
    }

    @Test
    void parsesTwoLinesMergedIntoOne() {
        MrzResult r = MrzParser.parse(ICAO_L1 + ICAO_L2).orElseThrow();

        assertThat(r.valid()).isTrue();
        assertThat(r.surname()).isEqualTo("ERIKSSON");
    }

    @Test
    void toleratesSurroundingNoise() {
        MrzResult r = MrzParser.parse("some text\n  \n" + ICAO_L1 + " \n" + ICAO_L2 + "\nfooter").orElseThrow();

        assertThat(r.valid()).isTrue();
    }

    @Test
    void mapsIcaoOnlyCountryCodesToIso() {
        assertThat(MrzParser.countryCode("D<<")).isEqualTo("DEU");
        assertThat(MrzParser.countryCode("GBD")).isEqualTo("GBR");
        assertThat(MrzParser.countryCode("RKS")).isEqualTo("XKX");
        assertThat(MrzParser.countryCode("KEN")).isEqualTo("KEN");
    }

    @Test
    void returnsEmptyForTextThatIsNotAnMrz() {
        assertThat(MrzParser.parse("")).isEmpty();
        assertThat(MrzParser.parse("REPUBLIC OF NOWHERE\nPASSPORT")).isEmpty();
    }
}

package com.travel.insurance.preauthorization;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class MinetPreauthStatusTest {

    @ParameterizedTest
    @CsvSource({
            "Approved, APPROVED",
            "AGM_Approved, APPROVED",
            "Partially_Approved, PARTIALLY_APPROVED",
            "partially approved, PARTIALLY_APPROVED",
            "Rejected, REJECTED",
            "Cancelled, REJECTED",
            "Require_More_Information, INCOMPLETE",
            "Pending_Documents_Upload, INCOMPLETE",
            "Pending, PENDING",
            "SUBMITTED, PENDING",
            "Awaiting_AGM_Approval, PENDING"
    })
    void mapsMinetStatuses(String minet, PreauthorizationStatus expected) {
        assertThat(MinetPreauthStatus.fromMinet(minet)).contains(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Attached", "Invoice_Created", "LetterSent", "Notified", "Something_New", " "})
    void statusesThatSayNothingAboutTheDecisionMapToEmpty(String minet) {
        assertThat(MinetPreauthStatus.fromMinet(minet)).isEmpty();
    }
}

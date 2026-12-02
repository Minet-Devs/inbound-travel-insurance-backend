package com.travel.insurance.preauthorization;

import com.travel.insurance.common.domain.VisitType;
import org.junit.jupiter.api.Test;

import static com.travel.insurance.preauthorization.PreauthorizationStatus.APPROVED;
import static com.travel.insurance.preauthorization.PreauthorizationStatus.DISCHARGE_APPROVED;
import static com.travel.insurance.preauthorization.PreauthorizationStatus.DISCHARGE_REQUESTED;
import static com.travel.insurance.preauthorization.PreauthorizationStatus.INCOMPLETE;
import static com.travel.insurance.preauthorization.PreauthorizationStatus.PARTIALLY_APPROVED;
import static com.travel.insurance.preauthorization.PreauthorizationStatus.PENDING;
import static com.travel.insurance.preauthorization.PreauthorizationStatus.REJECTED;
import static org.assertj.core.api.Assertions.assertThat;

class PreauthorizationStatusTest {

    @Test
    void outpatientConvertsOnceApprovedInFullOrInPart() {
        assertThat(APPROVED.isConvertibleToClaim(VisitType.OUTPATIENT)).isTrue();
        assertThat(PARTIALLY_APPROVED.isConvertibleToClaim(VisitType.OUTPATIENT)).isTrue();
        assertThat(PARTIALLY_APPROVED.isConvertibleToClaim(null)).isTrue();
        assertThat(INCOMPLETE.isConvertibleToClaim(VisitType.OUTPATIENT)).isFalse();
    }

    @Test
    void inpatientConvertsOnlyAfterDischargeIsApproved() {
        assertThat(APPROVED.isConvertibleToClaim(VisitType.INPATIENT)).isFalse();
        assertThat(PARTIALLY_APPROVED.isConvertibleToClaim(VisitType.INPATIENT)).isFalse();
        assertThat(DISCHARGE_REQUESTED.isConvertibleToClaim(VisitType.INPATIENT)).isFalse();
        assertThat(DISCHARGE_APPROVED.isConvertibleToClaim(VisitType.INPATIENT)).isTrue();
    }

    @Test
    void admittedInpatientAcceptsServicesAndDocuments() {
        assertThat(PARTIALLY_APPROVED.acceptsEnhancement(VisitType.INPATIENT)).isTrue();
        assertThat(APPROVED.acceptsEnhancement(VisitType.INPATIENT)).isTrue();
        assertThat(PARTIALLY_APPROVED.acceptsEnhancement(VisitType.OUTPATIENT)).isFalse();
        assertThat(INCOMPLETE.acceptsEnhancement(VisitType.OUTPATIENT)).isTrue();
        assertThat(DISCHARGE_REQUESTED.acceptsEnhancement(VisitType.INPATIENT)).isFalse();

        assertThat(PARTIALLY_APPROVED.acceptsDocuments(VisitType.INPATIENT)).isTrue();
        assertThat(DISCHARGE_REQUESTED.acceptsDocuments(VisitType.INPATIENT)).isTrue();
        assertThat(PENDING.acceptsDocuments(VisitType.OUTPATIENT)).isTrue();
        assertThat(APPROVED.acceptsDocuments(VisitType.OUTPATIENT)).isFalse();
        assertThat(DISCHARGE_APPROVED.acceptsDocuments(VisitType.INPATIENT)).isFalse();
        assertThat(REJECTED.acceptsDocuments(VisitType.INPATIENT)).isFalse();
    }

    @Test
    void approverDecidesPendingRequestsAndDischargeRequests() {
        assertThat(PENDING.isAwaitingDecision()).isTrue();
        assertThat(DISCHARGE_REQUESTED.isAwaitingDecision()).isTrue();
        assertThat(PARTIALLY_APPROVED.isAwaitingDecision()).isFalse();
    }
}

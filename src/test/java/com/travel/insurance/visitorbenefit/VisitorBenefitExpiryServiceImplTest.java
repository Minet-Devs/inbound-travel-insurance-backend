package com.travel.insurance.visitorbenefit;

import com.travel.insurance.visitor.VisitorStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VisitorBenefitExpiryServiceImplTest {

    @Mock
    private VisitorBenefitRepository visitorBenefitRepository;

    @InjectMocks
    private VisitorBenefitExpiryServiceImpl service;

    private final UUID visitorId = UUID.randomUUID();
    private final UUID benefitId = UUID.randomUUID();

    private void givenBenefit(VisitorStatus status, LocalDate expiryDate) {
        VisitorBenefit visitorBenefit = new VisitorBenefit();
        visitorBenefit.setStatus(status);
        visitorBenefit.setExpiryDate(expiryDate);
        when(visitorBenefitRepository.findByVisitorIdAndBenefitId(visitorId, benefitId))
                .thenReturn(Optional.of(visitorBenefit));
    }

    @Test
    void rejectsBenefitWithExpiredStatus() {
        givenBenefit(VisitorStatus.EXPIRED, LocalDate.now().minusDays(1));

        assertThatThrownBy(() -> service.assertNotExpired(visitorId, benefitId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Benefit expired");
    }

    @Test
    void rejectsCancelledBenefitEvenWhenNotYetExpired() {
        givenBenefit(VisitorStatus.CANCELLED, LocalDate.now().plusDays(30));

        assertThatThrownBy(() -> service.assertNotExpired(visitorId, benefitId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Benefit cancelled");
    }

    @Test
    void rejectsBenefitWhoseExpiryDateIsTodayEvenBeforeTheJobRuns() {
        givenBenefit(VisitorStatus.ACTIVE, LocalDate.now());

        assertThatThrownBy(() -> service.assertNotExpired(visitorId, benefitId))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void allowsBenefitThatExpiresInTheFuture() {
        givenBenefit(VisitorStatus.ACTIVE, LocalDate.now().plusDays(1));

        assertThatCode(() -> service.assertNotExpired(visitorId, benefitId)).doesNotThrowAnyException();
    }

    @Test
    void allowsWhenVisitorHoldsNoSuchBenefitOrIdsAreMissing() {
        when(visitorBenefitRepository.findByVisitorIdAndBenefitId(visitorId, benefitId))
                .thenReturn(Optional.empty());

        assertThatCode(() -> service.assertNotExpired(visitorId, benefitId)).doesNotThrowAnyException();
        assertThatCode(() -> service.assertNotExpired(null, benefitId)).doesNotThrowAnyException();
    }
}

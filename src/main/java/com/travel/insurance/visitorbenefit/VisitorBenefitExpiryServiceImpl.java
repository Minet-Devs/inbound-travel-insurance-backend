package com.travel.insurance.visitorbenefit;

import com.travel.insurance.visitor.VisitorStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class VisitorBenefitExpiryServiceImpl implements VisitorBenefitExpiryService {

    private final VisitorBenefitRepository visitorBenefitRepository;

    @Override
    public void assertNotExpired(UUID visitorId, UUID benefitId) {
        if (visitorId == null || benefitId == null) {
            return;
        }
        visitorBenefitRepository.findByVisitorIdAndBenefitId(visitorId, benefitId).ifPresent(visitorBenefit -> {
            if (visitorBenefit.getStatus() == VisitorStatus.CANCELLED) {
                throw new IllegalStateException(
                        "Benefit cancelled for visitor " + visitorId + ": " + benefitId);
            }
            // the date check covers the gap before the daily expiry job has flipped the status
            boolean expired = visitorBenefit.getStatus() == VisitorStatus.EXPIRED
                    || !visitorBenefit.getExpiryDate().isAfter(LocalDate.now());
            if (expired) {
                throw new IllegalStateException("Benefit expired on " + visitorBenefit.getExpiryDate()
                        + " for visitor " + visitorId + ": " + benefitId);
            }
        });
    }
}

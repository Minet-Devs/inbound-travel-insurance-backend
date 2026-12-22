package com.travel.insurance.visitorbenefit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * Daily sweep that flips visitor benefits to {@code EXPIRED} once their {@code expiryDate}
 * (visitor {@code dateIn} + 90 days) has been reached. Idempotent, so running on several
 * instances is harmless.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(prefix = "app.visitor-benefit.expiry-job", name = "enabled",
        havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class VisitorBenefitExpiryJob {

    private final VisitorBenefitService visitorBenefitService;

    @Scheduled(cron = "${app.visitor-benefit.expiry-job.cron:0 5 0 * * *}")
    public void run() {
        try {
            int expired = visitorBenefitService.expireDueBenefits(LocalDate.now());
            if (expired > 0) {
                log.info("Expired {} visitor benefit(s)", expired);
            }
        } catch (Exception ex) {
            log.error("Visitor benefit expiry run failed: {}", ex.getMessage(), ex);
        }
    }
}

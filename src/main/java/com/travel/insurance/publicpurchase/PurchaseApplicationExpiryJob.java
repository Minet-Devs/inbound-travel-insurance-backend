package com.travel.insurance.publicpurchase;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Expires unpaid purchase applications once their deadline passes: the pending visitor is soft-deleted, which
 * gives the insurer's policy token back and frees the passport number for a fresh purchase.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(prefix = "app.public-purchase.expiry-job", name = "enabled", havingValue = "true",
        matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class PurchaseApplicationExpiryJob {

    private final PublicPurchaseService purchaseService;

    @Scheduled(fixedDelayString = "${app.public-purchase.expiry-job-interval:PT15M}",
            initialDelayString = "${app.public-purchase.expiry-job-interval:PT15M}")
    public void run() {
        int expired = purchaseService.expireOverdueApplications();
        if (expired > 0) {
            log.info("Expired {} unpaid purchase application(s)", expired);
        }
    }
}

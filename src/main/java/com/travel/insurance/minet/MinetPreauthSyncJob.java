package com.travel.insurance.minet;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/** Sends due pre-authorization changes to Minet every few seconds. */
@Slf4j
@Component
@EnableScheduling
@RequiredArgsConstructor
public class MinetPreauthSyncJob {

    private final MinetPreauthSyncService syncService;

    @Value("${app.minet.preauth-sync.batch-size:50}")
    private int batchSize = 50;

    @Scheduled(initialDelayString = "${app.minet.preauth-sync.initial-delay-ms:30000}",
            fixedDelayString = "${app.minet.preauth-sync.delay-ms:15000}")
    public void sendDue() {
        if (!syncService.enabled()) {
            return;
        }
        List<MinetPreauthSync> due = syncService.due(Math.max(batchSize, 1));
        for (MinetPreauthSync sync : due) {
            syncService.send(sync);
        }
        if (!due.isEmpty()) {
            log.info("Minet pre-authorization sync worked {} changes", due.size());
        }
    }
}

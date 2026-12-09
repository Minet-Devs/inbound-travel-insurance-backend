package com.travel.insurance.minet;

import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.preauthorization.Preauthorization;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Records that a pre-authorization raised here changed, in the same transaction as the change, so the sender job
 * copies it to Minet. Called only for changes made in this system; Minet's own status updates are not sent back.
 */
@Component
@RequiredArgsConstructor
public class MinetPreauthOutbox {

    private final MinetPreauthSyncRepository repository;

    @Transactional
    public void markChanged(Preauthorization preauthorization) {
        if (preauthorization == null || preauthorization.getId() == null
                || preauthorization.getSource() == RecordSource.MINET) {
            return;
        }
        Instant now = Instant.now();
        if (repository.recordChange(preauthorization.getId(), now) == 0) {
            repository.save(MinetPreauthSync.newFor(preauthorization.getId(), now));
        }
    }
}

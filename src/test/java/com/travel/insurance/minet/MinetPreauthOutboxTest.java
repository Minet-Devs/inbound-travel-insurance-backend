package com.travel.insurance.minet;

import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.preauthorization.Preauthorization;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MinetPreauthOutboxTest {

    private final MinetPreauthSyncRepository repository = mock(MinetPreauthSyncRepository.class);
    private final MinetPreauthOutbox outbox = new MinetPreauthOutbox(repository);
    private final UUID preauthId = UUID.randomUUID();

    @Test
    void firstChangeCreatesTheOutboxRow() {
        when(repository.recordChange(eq(preauthId), any(Instant.class))).thenReturn(0);

        outbox.markChanged(preauthorization(RecordSource.INBOUND));

        ArgumentCaptor<MinetPreauthSync> captor = ArgumentCaptor.forClass(MinetPreauthSync.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getPreauthId()).isEqualTo(preauthId);
        assertThat(captor.getValue().getChangeVersion()).isEqualTo(1);
        assertThat(captor.getValue().getSentVersion()).isZero();
        assertThat(captor.getValue().getNextAttemptAt()).isNotNull();
    }

    @Test
    void laterChangeRaisesTheVersion() {
        when(repository.recordChange(eq(preauthId), any(Instant.class))).thenReturn(1);

        outbox.markChanged(preauthorization(RecordSource.INBOUND));

        verify(repository, never()).save(any());
    }

    @Test
    void preauthCreatedInMinetIsNotRecorded() {
        outbox.markChanged(preauthorization(RecordSource.MINET));

        verifyNoInteractions(repository);
    }

    private Preauthorization preauthorization(RecordSource source) {
        Preauthorization preauthorization = new Preauthorization();
        preauthorization.setId(preauthId);
        preauthorization.setSource(source);
        return preauthorization;
    }
}

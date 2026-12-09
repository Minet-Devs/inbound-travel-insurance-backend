package com.travel.insurance.minet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Outbox row of one pre-authorization raised here: it is due for sending to Minet while
 * {@code changeVersion > sentVersion}. Each send carries the pre-authorization's full current state.
 */
@Entity
@Table(name = "minet_preauth_sync")
@Getter
@Setter
@NoArgsConstructor
public class MinetPreauthSync {

    @Id
    @Column(name = "preauth_id")
    private UUID preauthId;

    @Column(name = "change_version", nullable = false)
    private long changeVersion = 1;

    @Column(name = "sent_version", nullable = false)
    private long sentVersion = 0;

    @Column(nullable = false)
    private int attempts = 0;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "last_sent_at")
    private Instant lastSentAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static MinetPreauthSync newFor(UUID preauthId, Instant now) {
        MinetPreauthSync sync = new MinetPreauthSync();
        sync.setPreauthId(preauthId);
        sync.setNextAttemptAt(now);
        sync.setCreatedAt(now);
        sync.setUpdatedAt(now);
        return sync;
    }
}

package com.travel.insurance.minet;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface MinetPreauthSyncRepository extends JpaRepository<MinetPreauthSync, UUID> {

    /**
     * Records one more change; 0 when the pre-authorization has no outbox row yet. Runs inside the pre-authorization
     * service's transaction, so it must not clear the persistence context.
     */
    @Transactional
    @Modifying
    @Query("update MinetPreauthSync s set s.changeVersion = s.changeVersion + 1, s.nextAttemptAt = :now, "
            + "s.attempts = 0, s.lastError = null, s.updatedAt = :now where s.preauthId = :preauthId")
    int recordChange(@Param("preauthId") UUID preauthId, @Param("now") Instant now);

    @Query("select s from MinetPreauthSync s where s.changeVersion > s.sentVersion and s.nextAttemptAt <= :now "
            + "order by s.nextAttemptAt asc")
    List<MinetPreauthSync> findDue(@Param("now") Instant now, Pageable pageable);

    /** Marks {@code version} as sent; a change recorded meanwhile keeps the row due. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MinetPreauthSync s set s.sentVersion = :version, s.attempts = 0, s.lastError = null, "
            + "s.lastSentAt = :now, s.updatedAt = :now where s.preauthId = :preauthId and s.sentVersion < :version")
    int markSent(@Param("preauthId") UUID preauthId, @Param("version") long version, @Param("now") Instant now);

    /** Postpones the next send after a failure; leaves the row alone if a new change came in meanwhile. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MinetPreauthSync s set s.attempts = s.attempts + 1, s.nextAttemptAt = :nextAttemptAt, "
            + "s.lastError = :error, s.updatedAt = :now where s.preauthId = :preauthId "
            + "and s.changeVersion = :version")
    int markFailed(@Param("preauthId") UUID preauthId, @Param("version") long version,
                   @Param("nextAttemptAt") Instant nextAttemptAt, @Param("error") String error,
                   @Param("now") Instant now);

    /** Nothing to send for this pre-authorization (deleted, or created in Minet): settles every recorded change. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MinetPreauthSync s set s.sentVersion = s.changeVersion, s.lastError = :reason, "
            + "s.updatedAt = :now where s.preauthId = :preauthId")
    int settle(@Param("preauthId") UUID preauthId, @Param("reason") String reason, @Param("now") Instant now);
}

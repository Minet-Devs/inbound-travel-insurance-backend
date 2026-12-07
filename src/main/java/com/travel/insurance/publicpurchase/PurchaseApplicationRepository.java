package com.travel.insurance.publicpurchase;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PurchaseApplicationRepository extends JpaRepository<PurchaseApplication, UUID> {

    boolean existsByReference(String reference);

    Optional<PurchaseApplication> findFirstByVisitorIdOrderByCreatedDateDesc(UUID visitorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PurchaseApplication a where a.id = :id")
    Optional<PurchaseApplication> findByIdForUpdate(@Param("id") UUID id);

    @Query("select a.id from PurchaseApplication a where a.status = :status and a.expiresAt < :cutoff "
            + "order by a.expiresAt")
    List<UUID> findIdsByStatusExpiredBefore(@Param("status") PurchaseApplicationStatus status,
                                            @Param("cutoff") Instant cutoff, Pageable pageable);
}

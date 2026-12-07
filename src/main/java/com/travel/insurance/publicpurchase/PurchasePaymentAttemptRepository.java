package com.travel.insurance.publicpurchase;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PurchasePaymentAttemptRepository extends JpaRepository<PurchasePaymentAttempt, UUID> {

    Optional<PurchasePaymentAttempt> findByMerchantTransactionId(String merchantTransactionId);

    Optional<PurchasePaymentAttempt> findFirstByApplicationIdOrderByCreatedDateDesc(UUID applicationId);
}

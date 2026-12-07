package com.travel.insurance.publicpurchase;

import com.travel.insurance.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;

import java.util.UUID;

/** One Cellulant checkout started for an application; a visitor can retry after a failed or abandoned one. */
@Entity
@Table(name = "purchase_payment_attempts")
@SQLDelete(sql = "update purchase_payment_attempts set deleted = true, deleted_date = now() where id = ?")
@SQLRestriction("deleted = false")
@Getter
@Setter
@NoArgsConstructor
public class PurchasePaymentAttempt extends BaseEntity {

    @Column(nullable = false)
    private UUID applicationId;

    /** Sent to Tingg as {@code merchantTransactionID}; unique per attempt. */
    @Column(nullable = false, length = 64)
    private String merchantTransactionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentAttemptStatus status = PaymentAttemptStatus.PENDING;

    @Column(columnDefinition = "text")
    private String checkoutUrl;

    private String providerReference;

    @Column(columnDefinition = "text")
    private String rawCallback;
}

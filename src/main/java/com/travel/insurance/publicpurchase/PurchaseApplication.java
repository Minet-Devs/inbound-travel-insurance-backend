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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One public purchase: the pending visitor, the premium due and the overall payment outcome. */
@Entity
@Table(name = "purchase_applications")
@SQLDelete(sql = "update purchase_applications set deleted = true, deleted_date = now() where id = ?")
@SQLRestriction("deleted = false")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseApplication extends BaseEntity {

    /** Cross-feature reference to the visitor; ID only, no FK. */
    @Column(nullable = false)
    private UUID visitorId;

    @Column(nullable = false, length = 20)
    private String reference;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PurchaseApplicationStatus status = PurchaseApplicationStatus.PENDING_PAYMENT;

    @Column(nullable = false)
    private Instant expiresAt;

    private Instant paidAt;

    private String paymentReference;
}

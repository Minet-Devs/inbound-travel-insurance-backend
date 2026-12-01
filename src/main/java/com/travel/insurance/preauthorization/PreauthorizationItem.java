package com.travel.insurance.preauthorization;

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
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "preauthorization_items")
@SQLDelete(sql = "update preauthorization_items set deleted = true, deleted_date = now() where id = ?")
@SQLRestriction("deleted = false")
@Getter
@Setter
@NoArgsConstructor
public class PreauthorizationItem extends BaseEntity {

    @Column(name = "enhancement_id", nullable = false)
    private UUID enhancementId;

    @Column(nullable = false, length = 1000)
    private String description;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal quantity;

    @Column(name = "unit_price", nullable = false, precision = 15, scale = 2)
    private BigDecimal unitPrice;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    @Column(name = "service_date")
    private LocalDate serviceDate;

    /** Null while the item's round is undecided. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private PreauthorizationItemDecision decision;

    /** Approved part of {@code amount}; zero when declined, null while undecided. */
    @Column(name = "approved_amount", precision = 15, scale = 2)
    private BigDecimal approvedAmount;

    @Column(name = "decision_comment", length = 1000)
    private String decisionComment;
}
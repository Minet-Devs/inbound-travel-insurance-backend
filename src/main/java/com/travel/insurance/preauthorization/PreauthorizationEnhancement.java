package com.travel.insurance.preauthorization;

import com.travel.insurance.common.crypto.EncryptedStringConverter;
import com.travel.insurance.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One submission round of a pre-authorization: round 1 is the original request, each later round an
 * enhancement (more services) submitted while the pre-auth was INCOMPLETE. A round is decided once;
 * {@code decidedAt == null} means it is still awaiting a decision.
 */
@Entity
@Table(name = "preauthorization_enhancements")
@SQLDelete(sql = "update preauthorization_enhancements set deleted = true, deleted_date = now() where id = ?")
@SQLRestriction("deleted = false")
@Getter
@Setter
@NoArgsConstructor
public class PreauthorizationEnhancement extends BaseEntity {

    @Column(name = "preauthorization_id", nullable = false)
    private UUID preauthorizationId;

    @Column(name = "round_number", nullable = false)
    private int roundNumber = 1;

    @Column(name = "medical_service_id")
    private UUID medicalServiceId;

    @Column(name = "requested_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal requestedAmount;

    /** Sum of this round's approved line amounts; null until the round is decided. */
    @Column(name = "approved_amount", precision = 15, scale = 2)
    private BigDecimal approvedAmount;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "decision_reason", columnDefinition = "text")
    private String decisionReason;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    /** True for an inpatient's discharge request round (its lines are the final services, if any). */
    @Column(name = "is_discharge", nullable = false)
    private boolean discharge;

    /** The provider's note on this round (e.g. the discharge summary). */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "note", columnDefinition = "text")
    private String note;

    public boolean isDecided() {
        return decidedAt != null;
    }
}

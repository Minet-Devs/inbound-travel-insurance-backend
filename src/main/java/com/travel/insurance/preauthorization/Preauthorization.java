package com.travel.insurance.preauthorization;

import com.travel.insurance.common.crypto.EncryptedStringConverter;
import com.travel.insurance.common.domain.BaseEntity;
import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.domain.VisitType;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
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
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "preauthorizations")
@SQLDelete(sql = "update preauthorizations set deleted = true, deleted_date = now() where id = ?")
@SQLRestriction("deleted = false")
@Getter
@Setter
@NoArgsConstructor
public class Preauthorization extends BaseEntity {

    @Column(nullable = false)
    private UUID policyId;

    @Column(nullable = false)
    private UUID insurerId;

    @Column(nullable = false)
    private UUID visitorId;

    @Column(name = "icd11_code_id")
    private UUID icd11CodeId;

    @Column(nullable = false)
    private UUID benefitId;

    @Column(nullable = false)
    private UUID serviceProviderId;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal requestedAmount;

    @Column(precision = 15, scale = 2)
    private BigDecimal approvedAmount;

    private LocalDate treatmentDate;

    private LocalDate dischargeDate;

    /** KES to USD rate snapshotted at creation; null when the rate service was unavailable. */
    @Column(precision = 12, scale = 6)
    private BigDecimal exchangeRate;

    /** approvedAmount * exchangeRate; null until approved or when no exchange rate was captured. */
    @Column(precision = 15, scale = 2)
    private BigDecimal approvedAmountInDollars;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String serviceDescription;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String decisionReason;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private VisitType visitType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PreauthorizationStatus status = PreauthorizationStatus.PENDING;

    /** Explicit decision audit; null falls back to updatedBy/updatedDate once decided. */
    private UUID decidedBy;

    private Instant decidedAt;

    @Column()
    private Boolean convertedToClaim = false;

    /** Where the pre-authorization was created; MINET ones were imported from Minet. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RecordSource source = RecordSource.INBOUND;

    /** Minet's pre-authorization id, for ones imported from Minet; makes re-sends idempotent. */
    @Column(length = 64)
    private String minetPreauthId;

    @Column(length = 100)
    private String minetPreauthNumber;

    /** How Minet captured an imported pre-authorization (direct or proxy). */
    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private MinetCaptureType minetPreauthType;

    /** Minet's own status name from the latest import or webhook, kept as sent. */
    @Column(length = 64)
    private String minetStatus;

    /** {@code eventId} of the latest processed Minet status event, used to ignore retries. */
    @Column(length = 100)
    private String minetLastEventId;

    /** When Minet last changed the status; older events are ignored. */
    private Instant statusChangedAt;

    /** Comments from the latest Minet status update, one per line. */
    @Column(columnDefinition = "text")
    private String statusComments;
}

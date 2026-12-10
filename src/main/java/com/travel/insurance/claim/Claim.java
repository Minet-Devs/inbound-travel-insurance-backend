package com.travel.insurance.claim;

import com.travel.insurance.common.crypto.EncryptedStringConverter;
import com.travel.insurance.common.domain.BaseEntity;
import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.domain.VisitType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "claims")
@SQLDelete(sql = "update claims set deleted = true, deleted_date = now() where id = ?")
@SQLRestriction("deleted = false")
@Getter
@Setter
@NoArgsConstructor
public class Claim extends BaseEntity {

    @Column(nullable = false)
    private UUID policyId;

    @Column(nullable = false)
    private UUID benefitId;

    private UUID serviceProviderId;

    private UUID preauthorizationId;

    private UUID visitorId;

    private UUID insurerId;

    @Column(precision = 15, scale = 2)
    private BigDecimal claimedAmount;

    @Column(nullable = false, length = 3)
    private String currency = "KES";

    @Column(nullable = false, length = 3)
    private String baseCurrency = "USD";

    @Column(precision = 15, scale = 2)
    private BigDecimal claimedAmountBase;

    @Column(precision = 12, scale = 6)
    private BigDecimal exchangeRate;

    private LocalDateTime fxRateDate;

    @Column(precision = 15, scale = 2)
    private BigDecimal approvedAmount;

    @Column(precision = 15, scale = 2)
    private BigDecimal approvedAmountBase;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String description;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String prescription;

    @ElementCollection
    @CollectionTable(name = "claim_diagnoses", joinColumns = @JoinColumn(name = "claim_id"))
    @Column(name = "diagnosis_id")
    private Set<UUID> diagnosisIds = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "claim_procedures", joinColumns = @JoinColumn(name = "claim_id"))
    @Column(name = "procedure_id")
    private Set<UUID> procedureIds = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "claim_invoices", joinColumns = @JoinColumn(name = "claim_id"))
    @Column(name = "invoice_id")
    private Set<UUID> invoiceIds = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "claim_documents", joinColumns = @JoinColumn(name = "claim_id"))
    @Column(name = "document_id")
    private Set<UUID> documentIds = new HashSet<>();

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String decisionReason;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private VisitType visitType = VisitType.OUTPATIENT;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClaimStatus status = ClaimStatus.SUBMITTED;

    /** True once the claim has been sent to Minet (set by the pre-auth conversion listener or the resend API). */
    @Column(nullable = false)
    private boolean sentToMinet = false;

    /** When Minet last changed the claim's status (webhook {@code changedAt}); optional. */
    private Instant statusChangedAt;

    /** Comments from the latest Minet status update, one per line; optional. */
    @Column(columnDefinition = "text")
    private String statusComments;

    /** {@code eventId} of the latest processed Minet webhook event, used to ignore retries; optional. */
    @Column(length = 100)
    private String minetLastEventId;

    /** Where the claim was created; MINET claims were imported from Minet. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RecordSource source = RecordSource.INBOUND;

    /** Minet's claim id, for claims imported from Minet; makes re-sends idempotent. */
    @Column(length = 64)
    private String minetClaimId;

    @Column(length = 100)
    private String minetClaimNumber;

    /** How Minet captured an imported claim (direct claim or proxy). */
    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private MinetCaptureType minetClaimType;

    /** Minet's own status name from the latest import or webhook, kept as sent. */
    @Column(length = 64)
    private String minetStatus;
}

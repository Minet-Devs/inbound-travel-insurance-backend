package com.travel.insurance.visitor;

import com.travel.insurance.common.crypto.EncryptedLocalDateConverter;
import com.travel.insurance.common.crypto.EncryptedStringConverter;
import com.travel.insurance.common.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.UUID;

@Entity
@Table(name = "visitors")
@SQLDelete(sql = "update visitors set deleted = true, deleted_date = now() where id = ?")
@SQLRestriction("deleted = false")
@Getter
@Setter
@NoArgsConstructor
public class Visitor extends BaseEntity {

    @Column(nullable = false)
    private UUID policyId;

    @Column(nullable = false)
    private UUID insurerId;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    private String fullName;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    private String passportNumber;

    @Column(name = "passport_number_hash", nullable = false, length = 64, unique = true)
    private String passportNumberHash;

    @Convert(converter = EncryptedLocalDateConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    private LocalDate dateOfBirth;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Gender gender;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    private String nationality;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    private String address;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    private String email;

    @Column(name = "email_hash", length = 64)
    private String emailHash;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    private String phoneNumber;

    @Column(nullable = false)
    private LocalDate dateIn;

    @Column(nullable = false)
    private LocalDate dateOut;

    @Transient
    public LocalDate getPolicyExpiryDate() {
        return dateIn != null ? dateIn.plusDays(365) : null;
    }

    /**
     * Age in whole years as at {@link #dateIn}, the start of cover — used to
     * resolve the age-tiered premium rate rather than the visitor's current age.
     */
    @Transient
    public int getAgeAtTravel() {
        return Period.between(dateOfBirth, dateIn).getYears();
    }

    /** Persisted copy of {@link #getAgeAtTravel()}, kept in sync on every write. */
    @Column
    private Integer age;

    @PrePersist
    @PreUpdate
    void syncAge() {
        age = dateOfBirth != null && dateIn != null ? getAgeAtTravel() : null;
    }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MaritalStatus maritalStatus;

    @Column(nullable = false)
    private String reasonForTravel;

    @Column(nullable = false)
    private String facePhotoUrl;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String underlyingConditions;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private VisitorStatus visitorStatus = VisitorStatus.ACTIVE;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String nextOfKinName;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String nextOfKinPhone;

    private String paymentReference;

    /** Premium actually paid by the visitor; optional, recorded to 2 decimal places. */
    @Column(precision = 12, scale = 2)
    private BigDecimal premiumAmountPaid;

    private String etaReference;

    @Convert(converter = EncryptedLocalDateConverter.class)
    @Column(columnDefinition = "text")
    private LocalDate passportExpiryDate;

    /** True when the passport's machine-readable zone was parsed and agreed with the submitted details. */
    @Column(nullable = false)
    private boolean passportVerified = false;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "text")
    private String passportMrz;

    private String passportBioPageUrl;

    private String locale;

    /** Special category declared during self-registration; null for everyone else. */
    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    private TravellerCategory travellerCategory;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private VisitorSource source = VisitorSource.ADMIN;

    private Instant entryTimestamp;

    private Instant exitTimestamp;

    private String portOfEntry;

    private String certificateSerialNumber;

    /** Set when the activation email (certificate + welcome pack) has gone out. */
    private Instant activationEmailSentAt;

    /** True once the visitor has been synced to Minet (set by the auto-sync listener and the manual sync API). */
    @Column(nullable = false)
    private boolean sentToMinet = false;
}

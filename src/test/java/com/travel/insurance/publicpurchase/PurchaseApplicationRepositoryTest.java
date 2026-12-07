package com.travel.insurance.publicpurchase;

import com.travel.insurance.common.crypto.EncryptedLocalDateConverter;
import com.travel.insurance.common.crypto.EncryptedStringConverter;
import com.travel.insurance.common.crypto.EnvEncryptionKeyProvider;
import com.travel.insurance.common.crypto.FieldEncryptionService;
import com.travel.insurance.config.JpaAuditingConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@Import({JpaAuditingConfig.class, EnvEncryptionKeyProvider.class, FieldEncryptionService.class,
        EncryptedStringConverter.class, EncryptedLocalDateConverter.class})
@ActiveProfiles("test")
class PurchaseApplicationRepositoryTest {

    @Autowired
    private PurchaseApplicationRepository applicationRepository;

    @Autowired
    private PurchasePaymentAttemptRepository attemptRepository;

    private PurchaseApplication application(String reference, PurchaseApplicationStatus status, Instant expiresAt) {
        PurchaseApplication application = new PurchaseApplication();
        application.setVisitorId(UUID.randomUUID());
        application.setReference(reference);
        application.setAmount(new BigDecimal("44.00"));
        application.setCurrency("USD");
        application.setStatus(status);
        application.setExpiresAt(expiresAt);
        return applicationRepository.saveAndFlush(application);
    }

    @Test
    void findsOnlyPendingApplicationsPastTheirDeadlineOldestFirst() {
        Instant now = Instant.now();
        PurchaseApplication older = application("VIS-000001", PurchaseApplicationStatus.PENDING_PAYMENT,
                now.minus(3, ChronoUnit.HOURS));
        PurchaseApplication newer = application("VIS-000002", PurchaseApplicationStatus.PENDING_PAYMENT,
                now.minus(1, ChronoUnit.HOURS));
        application("VIS-000003", PurchaseApplicationStatus.PENDING_PAYMENT, now.plus(1, ChronoUnit.HOURS));
        application("VIS-000004", PurchaseApplicationStatus.PAID, now.minus(5, ChronoUnit.HOURS));

        List<UUID> ids = applicationRepository.findIdsByStatusExpiredBefore(
                PurchaseApplicationStatus.PENDING_PAYMENT, now, PageRequest.of(0, 10));

        assertThat(ids).containsExactly(older.getId(), newer.getId());
        assertThat(applicationRepository.findIdsByStatusExpiredBefore(
                PurchaseApplicationStatus.PENDING_PAYMENT, now, PageRequest.of(0, 1))).hasSize(1);
    }

    @Test
    void looksApplicationsUpByReferenceVisitorAndForUpdate() {
        PurchaseApplication application = application("VIS-123456", PurchaseApplicationStatus.PENDING_PAYMENT,
                Instant.now().plus(1, ChronoUnit.HOURS));

        assertThat(applicationRepository.existsByReference("VIS-123456")).isTrue();
        assertThat(applicationRepository.existsByReference("VIS-999999")).isFalse();
        assertThat(applicationRepository.findFirstByVisitorIdOrderByCreatedDateDesc(application.getVisitorId()))
                .contains(application);
        assertThat(applicationRepository.findByIdForUpdate(application.getId())).contains(application);
    }

    @Test
    void findsAttemptsByMerchantTransactionIdAndLatestPerApplication() {
        UUID applicationId = UUID.randomUUID();
        PurchasePaymentAttempt attempt = new PurchasePaymentAttempt();
        attempt.setApplicationId(applicationId);
        attempt.setMerchantTransactionId("TX-ABC");
        attemptRepository.saveAndFlush(attempt);

        assertThat(attemptRepository.findByMerchantTransactionId("TX-ABC")).isPresent();
        assertThat(attemptRepository.findByMerchantTransactionId("TX-NONE")).isEmpty();
        assertThat(attemptRepository.findFirstByApplicationIdOrderByCreatedDateDesc(applicationId)).isPresent();
    }
}

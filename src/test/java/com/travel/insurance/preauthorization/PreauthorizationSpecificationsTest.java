package com.travel.insurance.preauthorization;

import com.travel.insurance.common.crypto.BlindIndexService;
import com.travel.insurance.common.crypto.EncryptedLocalDateConverter;
import com.travel.insurance.common.crypto.EncryptedStringConverter;
import com.travel.insurance.common.crypto.EnvEncryptionKeyProvider;
import com.travel.insurance.common.crypto.FieldEncryptionService;
import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.config.JpaAuditingConfig;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs {@link PreauthorizationSpecifications} and {@link PreauthorizationRepositoryCustomImpl} against a
 * real (H2) database.
 */
@DataJpaTest
@Import({JpaAuditingConfig.class, EnvEncryptionKeyProvider.class, FieldEncryptionService.class,
        BlindIndexService.class, EncryptedStringConverter.class, EncryptedLocalDateConverter.class})
@ActiveProfiles("test")
class PreauthorizationSpecificationsTest {

    @Autowired
    private PreauthorizationRepository preauthorizationRepository;

    @Autowired
    private EntityManager entityManager;

    private final UUID insurerA = UUID.randomUUID();
    private final UUID insurerB = UUID.randomUUID();
    private final UUID providerA = UUID.randomUUID();
    private final UUID providerB = UUID.randomUUID();
    private final UUID visitor = UUID.randomUUID();
    private final UUID diagnosis = UUID.randomUUID();

    private Preauthorization pendingA;
    private Preauthorization incompleteA;
    private Preauthorization approvedB;

    @BeforeEach
    void seed() {
        pendingA = persist(insurerA, providerA, visitor, null, PreauthorizationStatus.PENDING, "100.00", null);
        incompleteA = persist(insurerA, providerB, UUID.randomUUID(), diagnosis, PreauthorizationStatus.INCOMPLETE,
                "300.00", "200.00");
        approvedB = persist(insurerB, providerB, UUID.randomUUID(), null, PreauthorizationStatus.APPROVED,
                "500.00", "450.00");
        entityManager.flush();
        entityManager.clear();
    }

    private Preauthorization persist(UUID insurerId, UUID serviceProviderId, UUID visitorId, UUID icd11CodeId,
                                     PreauthorizationStatus status, String requested, String approved) {
        Preauthorization preauthorization = new Preauthorization();
        preauthorization.setPolicyId(UUID.randomUUID());
        preauthorization.setInsurerId(insurerId);
        preauthorization.setServiceProviderId(serviceProviderId);
        preauthorization.setVisitorId(visitorId);
        preauthorization.setIcd11CodeId(icd11CodeId);
        preauthorization.setBenefitId(UUID.randomUUID());
        preauthorization.setStatus(status);
        preauthorization.setRequestedAmount(new BigDecimal(requested));
        preauthorization.setApprovedAmount(approved != null ? new BigDecimal(approved) : null);
        entityManager.persist(preauthorization);
        return preauthorization;
    }

    private List<UUID> ids(Specification<Preauthorization> spec) {
        return preauthorizationRepository.findAll(spec).stream().map(Preauthorization::getId).toList();
    }

    @Test
    void filtersByStatusInsurerAndProvider() {
        assertThat(ids(PreauthorizationSpecifications.attributeEquals("status", PreauthorizationStatus.INCOMPLETE)))
                .containsExactly(incompleteA.getId());
        assertThat(ids(PreauthorizationSpecifications.attributeIn("insurerId", Set.of(insurerA))))
                .containsExactlyInAnyOrder(pendingA.getId(), incompleteA.getId());
        assertThat(ids(PreauthorizationSpecifications.attributeIn("serviceProviderId", Set.of(providerB))
                .and(PreauthorizationSpecifications.attributeEquals("insurerId", insurerA))))
                .containsExactly(incompleteA.getId());
    }

    @Test
    void filtersBySource() {
        preauthorizationRepository.findById(approvedB.getId()).orElseThrow().setSource(RecordSource.MINET);
        entityManager.flush();

        assertThat(ids(PreauthorizationSpecifications.attributeEquals("source", RecordSource.INBOUND)))
                .containsExactlyInAnyOrder(pendingA.getId(), incompleteA.getId());
    }

    @Test
    void filtersByCreatedDateRange() {
        Instant now = Instant.now();
        assertThat(ids(PreauthorizationSpecifications.createdBetween(now.minus(1, ChronoUnit.DAYS), null)))
                .hasSize(3);
        assertThat(ids(PreauthorizationSpecifications.createdBetween(null, now.minus(1, ChronoUnit.DAYS))))
                .isEmpty();
    }

    @Test
    void searchMatchesIdVisitorOrDiagnosisAndNothingWithoutIds() {
        assertThat(ids(PreauthorizationSpecifications.search(List.of(approvedB.getId()), List.of(), List.of())))
                .containsExactly(approvedB.getId());
        assertThat(ids(PreauthorizationSpecifications.search(List.of(), List.of(visitor), List.of(diagnosis))))
                .containsExactlyInAnyOrder(pendingA.getId(), incompleteA.getId());
        assertThat(ids(PreauthorizationSpecifications.search(List.of(), List.of(), List.of()))).isEmpty();
    }

    @Test
    void countsByStatusAndSumsAmountsOverSpecification() {
        Specification<Preauthorization> insurerAOnly =
                PreauthorizationSpecifications.attributeEquals("insurerId", insurerA);

        assertThat(preauthorizationRepository.countByStatus(insurerAOnly)).containsOnly(
                java.util.Map.entry(PreauthorizationStatus.PENDING, 1L),
                java.util.Map.entry(PreauthorizationStatus.INCOMPLETE, 1L));
        assertThat(preauthorizationRepository.sum(insurerAOnly, "requestedAmount")).isEqualByComparingTo("400.00");
        assertThat(preauthorizationRepository.sum(insurerAOnly, "approvedAmount")).isEqualByComparingTo("200.00");
        assertThat(preauthorizationRepository.sum(
                PreauthorizationSpecifications.attributeEquals("status", PreauthorizationStatus.EXPIRED),
                "approvedAmount")).isEqualByComparingTo(BigDecimal.ZERO);
    }
}

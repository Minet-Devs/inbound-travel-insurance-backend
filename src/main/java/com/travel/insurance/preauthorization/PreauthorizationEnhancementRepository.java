package com.travel.insurance.preauthorization;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PreauthorizationEnhancementRepository extends JpaRepository<PreauthorizationEnhancement, UUID> {

    /** All rounds of a pre-authorization, oldest first. */
    List<PreauthorizationEnhancement> findAllByPreauthorizationIdOrderByRoundNumberAsc(UUID preauthorizationId);

    /** The latest round, i.e. the one a decision or an edit applies to. */
    Optional<PreauthorizationEnhancement> findFirstByPreauthorizationIdOrderByRoundNumberDesc(UUID preauthorizationId);

    boolean existsByPreauthorizationId(UUID preauthorizationId);
}

package com.travel.insurance.visitorbenefit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.travel.insurance.visitor.VisitorStatus;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VisitorBenefitRepository extends JpaRepository<VisitorBenefit, UUID> {

    Page<VisitorBenefit> findAllByVisitorId(UUID visitorId, Pageable pageable);

    List<VisitorBenefit> findAllByVisitorId(UUID visitorId);

    List<VisitorBenefit> findAllByExpiryDateLessThanEqualAndStatusNotIn(
            LocalDate expiryDate, Collection<VisitorStatus> statuses);

    Optional<VisitorBenefit> findByVisitorIdAndBenefitId(UUID visitorId, UUID benefitId);

    boolean existsByVisitorIdAndBenefitId(UUID visitorId, UUID benefitId);

    boolean existsByVisitorIdAndBenefitIdAndIdNot(UUID visitorId, UUID benefitId, UUID id);
}

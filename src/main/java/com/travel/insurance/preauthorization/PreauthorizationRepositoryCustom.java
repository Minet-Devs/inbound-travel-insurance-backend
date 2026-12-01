package com.travel.insurance.preauthorization;

import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.Map;

interface PreauthorizationRepositoryCustom {

    /** Row count per status over {@code spec}; statuses without rows are absent. */
    Map<PreauthorizationStatus, Long> countByStatus(Specification<Preauthorization> spec);

    /** Sum of {@code attribute} (a BigDecimal column) over {@code spec}; zero when nothing matches. */
    BigDecimal sum(Specification<Preauthorization> spec, String attribute);
}

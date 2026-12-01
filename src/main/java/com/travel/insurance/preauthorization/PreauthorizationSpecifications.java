package com.travel.insurance.preauthorization;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Building blocks for the filtered pre-authorization list. */
final class PreauthorizationSpecifications {

    private PreauthorizationSpecifications() {
    }

    static Specification<Preauthorization> attributeEquals(String attribute, Object value) {
        return (root, query, cb) -> cb.equal(root.get(attribute), value);
    }

    static Specification<Preauthorization> matchNothing() {
        return (root, query, cb) -> cb.disjunction();
    }

    static Specification<Preauthorization> attributeIn(String attribute, Collection<?> values) {
        return (root, query, cb) -> root.get(attribute).in(values);
    }

    /** {@code from} inclusive, {@code toExclusive} exclusive; either may be null. */
    static Specification<Preauthorization> createdBetween(Instant from, Instant toExclusive) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdDate"), from));
            }
            if (toExclusive != null) {
                predicates.add(cb.lessThan(root.get("createdDate"), toExclusive));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * Free-text search, resolved by the caller into ids: matches a pre-auth that is one of {@code ids},
     * belongs to one of {@code visitorIds} or carries one of {@code diagnosisIds}. No ids means no match.
     */
    static Specification<Preauthorization> search(Collection<UUID> ids, Collection<UUID> visitorIds,
                                                  Collection<UUID> diagnosisIds) {
        return (root, query, cb) -> {
            List<Predicate> any = new ArrayList<>();
            if (!ids.isEmpty()) {
                any.add(root.get("id").in(ids));
            }
            if (!visitorIds.isEmpty()) {
                any.add(root.get("visitorId").in(visitorIds));
            }
            if (!diagnosisIds.isEmpty()) {
                any.add(root.get("icd11CodeId").in(diagnosisIds));
            }
            return any.isEmpty() ? cb.disjunction() : cb.or(any.toArray(new Predicate[0]));
        };
    }
}

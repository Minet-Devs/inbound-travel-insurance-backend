package com.travel.insurance.preauthorization;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

class PreauthorizationRepositoryCustomImpl implements PreauthorizationRepositoryCustom {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public Map<PreauthorizationStatus, Long> countByStatus(Specification<Preauthorization> spec) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<Preauthorization> root = query.from(Preauthorization.class);
        query.multiselect(root.get("status"), cb.count(root));
        applyWhere(spec, root, query, cb);
        query.groupBy(root.get("status"));
        Map<PreauthorizationStatus, Long> counts = new EnumMap<>(PreauthorizationStatus.class);
        for (Tuple row : entityManager.createQuery(query).getResultList()) {
            counts.put(row.get(0, PreauthorizationStatus.class), row.get(1, Long.class));
        }
        return counts;
    }

    @Override
    public BigDecimal sum(Specification<Preauthorization> spec, String attribute) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<BigDecimal> query = cb.createQuery(BigDecimal.class);
        Root<Preauthorization> root = query.from(Preauthorization.class);
        query.select(cb.sum(root.<BigDecimal>get(attribute)));
        applyWhere(spec, root, query, cb);
        BigDecimal sum = entityManager.createQuery(query).getSingleResult();
        return sum != null ? sum : BigDecimal.ZERO;
    }

    private static void applyWhere(Specification<Preauthorization> spec, Root<Preauthorization> root,
                                   CriteriaQuery<?> query, CriteriaBuilder cb) {
        Predicate predicate = spec.toPredicate(root, query, cb);
        if (predicate != null) {
            query.where(predicate);
        }
    }
}

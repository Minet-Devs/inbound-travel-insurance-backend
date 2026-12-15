package com.travel.insurance.common.domain;

import org.springframework.data.jpa.domain.Specification;

/**
 * Filter on how a claim or pre-authorization was raised: DIRECT by the facility in the Minet provider portal
 * (stored as {@link MinetCaptureType#DC}), PROXY otherwise (also records that predate the tracking).
 */
public enum SubmissionChannel {
    DIRECT,
    PROXY;

    /** Matches records whose capture-type {@code attribute} agrees with this channel. */
    public <T> Specification<T> on(String attribute) {
        return (root, query, cb) -> this == DIRECT
                ? cb.equal(root.get(attribute), MinetCaptureType.DC)
                : cb.or(cb.isNull(root.get(attribute)), cb.notEqual(root.get(attribute), MinetCaptureType.DC));
    }
}

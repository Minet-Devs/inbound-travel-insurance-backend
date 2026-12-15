package com.travel.insurance.common.domain;

import java.util.Locale;
import java.util.Optional;

/** How Minet captured an imported claim or pre-authorization. */
public enum MinetCaptureType {
    /** Direct claim: captured by the facility in Minet's provider portal. */
    DC,
    /** Proxy: keyed in by Minet staff on the facility's behalf. */
    PROXY;

    /** DIRECT for a facility-captured record (DC), PROXY otherwise; records from before this was tracked are PROXY. */
    public static String channel(MinetCaptureType type) {
        return type == DC ? "DIRECT" : "PROXY";
    }

    /** Parses {@code DC} / {@code PROXY}, ignoring case and surrounding spaces. Empty for anything else. */
    public static Optional<MinetCaptureType> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String key = value.trim().toUpperCase(Locale.ROOT);
        for (MinetCaptureType type : values()) {
            if (type.name().equals(key)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}

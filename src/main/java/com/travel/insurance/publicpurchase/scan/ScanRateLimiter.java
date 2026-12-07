package com.travel.insurance.publicpurchase.scan;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.travel.insurance.config.PublicPurchaseProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/** Fixed-window per-client counter. The scan endpoint is public and each call costs a Tesseract run. */
@Component
public class ScanRateLimiter {

    private final int maxPerMinute;
    private final Cache<String, AtomicInteger> counters = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1))
            .maximumSize(100_000)
            .build();

    public ScanRateLimiter(PublicPurchaseProperties properties) {
        this.maxPerMinute = properties.getOcr().getMaxScansPerMinute();
    }

    /** @throws TooManyScansException once {@code key} has made more than the allowed scans this minute */
    public void check(String key) {
        if (counters.get(key, k -> new AtomicInteger()).incrementAndGet() > maxPerMinute) {
            throw new TooManyScansException();
        }
    }
}

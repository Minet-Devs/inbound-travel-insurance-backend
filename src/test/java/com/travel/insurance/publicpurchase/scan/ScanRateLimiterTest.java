package com.travel.insurance.publicpurchase.scan;

import com.travel.insurance.config.PublicPurchaseProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScanRateLimiterTest {

    private ScanRateLimiter limiter(int max) {
        PublicPurchaseProperties properties = new PublicPurchaseProperties();
        properties.getOcr().setMaxScansPerMinute(max);
        return new ScanRateLimiter(properties);
    }

    @Test
    void allowsUpToTheLimitThenRejects() {
        ScanRateLimiter limiter = limiter(2);

        assertThatCode(() -> {
            limiter.check("1.1.1.1");
            limiter.check("1.1.1.1");
        }).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.check("1.1.1.1")).isInstanceOf(TooManyScansException.class);
    }

    @Test
    void countsEachClientSeparately() {
        ScanRateLimiter limiter = limiter(1);
        limiter.check("1.1.1.1");

        assertThatCode(() -> limiter.check("2.2.2.2")).doesNotThrowAnyException();
    }
}

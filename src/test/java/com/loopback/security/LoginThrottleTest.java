package com.loopback.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.loopback.exception.BusinessException;

class LoginThrottleTest {

    private final Clock start = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void locksAfterFiveFailuresThenReleases() {
        LoginThrottle t = new LoginThrottle(start);
        for (int i = 0; i < 4; i++) {
            t.recordFailure("a@x.com");
        }
        assertDoesNotThrow(() -> t.checkAllowed("a@x.com"));
        t.recordFailure("a@x.com");
        assertThrows(BusinessException.class, () -> t.checkAllowed("a@x.com"));
        assertDoesNotThrow(() -> t.checkAllowed("other@x.com"));
        LoginThrottle later = new LoginThrottle(Clock.offset(start, Duration.ofMinutes(6)));
        assertDoesNotThrow(() -> later.checkAllowed("a@x.com"));
    }

    @Test
    void successResetsCounter() {
        LoginThrottle t = new LoginThrottle(start);
        for (int i = 0; i < 4; i++) {
            t.recordFailure("a@x.com");
        }
        t.recordSuccess("a@x.com");
        t.recordFailure("a@x.com");
        assertDoesNotThrow(() -> t.checkAllowed("a@x.com"));
    }
}

package com.loopback.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import com.loopback.exception.BusinessException;

/** Slows down password guessing: 5 wrong attempts for one email locks login for 5 minutes. */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(5);

    private record Entry(int failures, Instant lockedUntil) {
    }

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    public void checkAllowed(String key) {
        Entry e = entries.get(key);
        if (e != null && e.lockedUntil() != null && e.lockedUntil().isAfter(clock.instant())) {
            throw BusinessException.tooManyRequests("Too many failed attempts. Try again in a few minutes.");
        }
    }

    public void recordFailure(String key) {
        Instant now = clock.instant();
        entries.compute(key, (k, old) -> {
            int failures = (old == null || (old.lockedUntil() != null && !old.lockedUntil().isAfter(now)))
                    ? 1 : old.failures() + 1;
            return failures >= MAX_FAILURES ? new Entry(0, now.plus(LOCK)) : new Entry(failures, null);
        });
    }

    public void recordSuccess(String key) {
        entries.remove(key);
    }
}

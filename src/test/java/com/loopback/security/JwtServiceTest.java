package com.loopback.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.loopback.exception.BusinessException;
import com.loopback.model.Role;

class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-that-is-at-least-32-chars!!";
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final JwtService jwt = new JwtService(SECRET, 60, clock);

    @Test
    void roundTrip() {
        String token = jwt.issue(new AuthUser(7, Role.NGO, "Asha", 3L, null));
        AuthUser u = jwt.verify(token);
        assertEquals(7, u.userId());
        assertEquals(Role.NGO, u.role());
        assertEquals(3L, u.ngoId());
        assertNull(u.volunteerId());
    }

    @Test
    void tamperedPayloadIsRejected() {
        String token = jwt.issue(new AuthUser(7, Role.DONOR, "Priya", null, null));
        String[] p = token.split("\\.");
        String forgedPayload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":7,\"role\":\"ADMIN\",\"name\":\"x\",\"exp\":99999999999}".getBytes());
        assertThrows(BusinessException.class, () -> jwt.verify(p[0] + "." + forgedPayload + "." + p[2]));
    }

    @Test
    void wrongSecretIsRejected() {
        String token = new JwtService("another-secret-another-secret-another-1", 60, clock)
                .issue(new AuthUser(1, Role.ADMIN, "A", null, null));
        assertThrows(BusinessException.class, () -> jwt.verify(token));
    }

    @Test
    void expiredTokenIsRejected() {
        String token = jwt.issue(new AuthUser(1, Role.DONOR, "A", null, null));
        Clock later = Clock.offset(clock, Duration.ofMinutes(61));
        assertThrows(BusinessException.class, () -> new JwtService(SECRET, 60, later).verify(token));
    }

    @Test
    void garbageIsRejected() {
        assertThrows(BusinessException.class, () -> jwt.verify("not.a.token"));
        assertThrows(BusinessException.class, () -> jwt.verify("abc"));
    }

    @Test
    void shortSecretIsRefused() {
        assertThrows(IllegalStateException.class, () -> new JwtService("short", 60, clock));
    }
}

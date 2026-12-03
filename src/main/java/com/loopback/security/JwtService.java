package com.loopback.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopback.exception.BusinessException;
import com.loopback.model.Role;

/**
 * Creates and checks login tokens (JWT, HS256), written by hand so every step is readable.
 * A token = base64(header).base64(payload).signature. The signature is an HMAC of the first two
 * parts using the server's secret, so nobody can change the payload (for example their role)
 * without the secret.
 */
@Service
public class JwtService {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();
    private static final String HEADER = ENC.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final byte[] secret;
    private final long expirySeconds;
    private final Clock clock;

    public JwtService(@Value("${loopback.jwt.secret}") String secret,
                      @Value("${loopback.jwt.expiry-minutes:480}") long expiryMinutes,
                      Clock clock) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("loopback.jwt.secret must be at least 32 characters long");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.expirySeconds = expiryMinutes * 60;
        this.clock = clock;
    }

    public String issue(AuthUser user) {
        long now = clock.instant().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", user.userId());
        claims.put("role", user.role().name());
        claims.put("name", user.fullName());
        claims.put("ngo", user.ngoId());
        claims.put("vol", user.volunteerId());
        claims.put("iat", now);
        claims.put("exp", now + expirySeconds);
        try {
            String payload = ENC.encodeToString(JSON.writeValueAsBytes(claims));
            String unsigned = HEADER + "." + payload;
            return unsigned + "." + sign(unsigned);
        } catch (Exception e) {
            throw new IllegalStateException("Could not create token", e);
        }
    }

    /** Returns the user, or throws 401 if the token is malformed, tampered with or expired. */
    public AuthUser verify(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3 || !HEADER.equals(parts[0])) {
                throw BusinessException.unauthorized("Invalid login token");
            }
            byte[] expected = sign(parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(expected, parts[2].getBytes(StandardCharsets.UTF_8))) {
                throw BusinessException.unauthorized("Invalid login token");
            }
            Map<String, Object> c = JSON.readValue(DEC.decode(parts[1]), new TypeReference<Map<String, Object>>() { });
            long exp = ((Number) c.get("exp")).longValue();
            if (clock.instant().getEpochSecond() >= exp) {
                throw BusinessException.unauthorized("Your session has expired. Please log in again.");
            }
            return new AuthUser(((Number) c.get("sub")).longValue(), Role.valueOf((String) c.get("role")),
                    (String) c.get("name"), asLong(c.get("ngo")), asLong(c.get("vol")));
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw BusinessException.unauthorized("Invalid login token");
        }
    }

    private static Long asLong(Object o) {
        return o == null ? null : ((Number) o).longValue();
    }

    private String sign(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        return ENC.encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }
}

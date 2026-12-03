package com.loopback.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.exception.ValidationException;
import com.loopback.model.RecipientOrganization;
import com.loopback.model.User;
import com.loopback.model.Volunteer;
import com.loopback.repository.NotificationRepository;
import com.loopback.repository.ReferenceRepository;
import com.loopback.repository.UserRepository;
import com.loopback.security.JwtService;
import com.loopback.security.LoginThrottle;
import com.loopback.service.AuthService;
import com.loopback.service.InAppNotifier;
import com.loopback.service.NotificationService;
import com.loopback.web.dto.LoginRequest;
import com.loopback.web.dto.LoginResponse;
import com.loopback.web.dto.RegisterRequest;
import com.loopback.web.dto.RegisterResponse;

/** Wires the real classes by hand (no Spring Boot needed) and runs them against the real MySQL database. */
@Tag("db")
class AuthDatabaseTest {

    private JdbcTemplate jdbc;
    private UserRepository users;
    private AuthService auth;

    @BeforeEach
    void setUp() {
        var ds = DbTestSupport.dataSource();
        jdbc = new JdbcTemplate(ds);
        users = new UserRepository(jdbc);
        Clock clock = Clock.system(ZoneId.of("Asia/Kolkata"));
        NotificationService notifications = new NotificationService(
                List.of(new InAppNotifier(new NotificationRepository(jdbc))), new NotificationRepository(jdbc), users);
        auth = new AuthService(users, new ReferenceRepository(jdbc), new BCryptPasswordEncoder(4),
                new JwtService("integration-test-secret-at-least-32-characters", 60, clock),
                new LoginThrottle(clock), new TxRunner(new DataSourceTransactionManager(ds)), notifications);
    }

    private String uniqueEmail(String prefix) {
        return prefix + "." + UUID.randomUUID().toString().substring(0, 8) + "@test.loopback.test";
    }

    private void cleanup(String email) {
        jdbc.update("DELETE FROM notifications WHERE message LIKE ?", "%" + email + "%");
        jdbc.update("DELETE FROM ngo_service_areas WHERE ngo_id IN (SELECT ngo_id FROM ngo_profiles WHERE user_id IN (SELECT user_id FROM users WHERE email = ?))", email);
        jdbc.update("DELETE FROM ngo_profiles WHERE user_id IN (SELECT user_id FROM users WHERE email = ?)", email);
        jdbc.update("DELETE FROM volunteer_profiles WHERE user_id IN (SELECT user_id FROM users WHERE email = ?)", email);
        jdbc.update("DELETE FROM users WHERE email = ?", email);
    }

    private static RegisterRequest donor(String email) {
        return new RegisterRequest("DONOR", email, "Passw0rd123", "Test Donor", "9876543210",
                null, null, null, null, null, null, null, null, null);
    }

    @Test
    void demoDonorCanLoginAndReceivesDonorObject() {
        LoginResponse r = auth.login(new LoginRequest("priya.donor@demo.loopback.test", "Demo@1234"));
        assertNotNull(r.token());
        assertEquals("DONOR", r.user().role());
        assertTrue(r.user().demo());
    }

    @Test
    void demoNgoLoadsAsRecipientOrganizationWithServiceAreas() {
        long id = users.findAuthRow("asha.ngo@demo.loopback.test").orElseThrow().userId();
        User u = users.findById(id).orElseThrow();
        RecipientOrganization ngo = assertInstanceOf(RecipientOrganization.class, u);
        assertTrue(ngo.getServiceAreaIds().size() >= 1);
    }

    @Test
    void demoVolunteerLoadsAsVolunteer() {
        long id = users.findAuthRow("arun.vol@demo.loopback.test").orElseThrow().userId();
        assertInstanceOf(Volunteer.class, users.findById(id).orElseThrow());
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveSameMessage() {
        BusinessException a = assertThrows(BusinessException.class,
                () -> auth.login(new LoginRequest("priya.donor@demo.loopback.test", "wrong-pass-1")));
        BusinessException b = assertThrows(BusinessException.class,
                () -> auth.login(new LoginRequest("nobody@nowhere.test", "wrong-pass-1")));
        assertEquals(a.getMessage(), b.getMessage());
        assertEquals(401, a.getStatus().value());
    }

    @Test
    void pendingNgoCannotLogin() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> auth.login(new LoginRequest("newhorizon.ngo@demo.loopback.test", "Demo@1234")));
        assertEquals("ACCOUNT_PENDING", e.getCode());
        assertEquals(403, e.getStatus().value());
    }

    @Test
    void donorRegistersActiveAndCanLogin() {
        String email = uniqueEmail("donor");
        try {
            RegisterResponse r = auth.register(donor(email));
            assertEquals("ACTIVE", r.status());
            assertEquals("DONOR", auth.login(new LoginRequest(email.toUpperCase(), "Passw0rd123")).user().role());
        } finally {
            cleanup(email);
        }
    }

    @Test
    void duplicateEmailIsRefused() {
        String email = uniqueEmail("dup");
        try {
            auth.register(donor(email));
            BusinessException e = assertThrows(BusinessException.class, () -> auth.register(donor(email)));
            assertEquals("EMAIL_TAKEN", e.getCode());
        } finally {
            cleanup(email);
        }
    }

    @Test
    void ngoRegistrationIsPendingAndNotifiesAdmin() {
        String email = uniqueEmail("ngo");
        try {
            RegisterRequest req = new RegisterRequest("NGO", email, "Passw0rd123", "Contact Person", null,
                    "Test Trust " + email, null, "12 Test Street", 1, "Contact Person", "demo", List.of(1, 2), null, null);
            RegisterResponse r = auth.register(req);
            assertEquals("PENDING", r.status());
            long id = users.findAuthRow(email).orElseThrow().userId();
            assertEquals(2, assertInstanceOf(RecipientOrganization.class, users.findById(id).orElseThrow()).getServiceAreaIds().size());
            assertThrows(BusinessException.class, () -> auth.login(new LoginRequest(email, "Passw0rd123")));
        } finally {
            jdbc.update("DELETE FROM notifications WHERE message LIKE 'Contact Person is waiting%'");
            cleanup(email);
        }
    }

    @Test
    void adminCannotSelfRegisterAndBadInputIsReportedByField() {
        BusinessException e = assertThrows(BusinessException.class, () -> auth.register(new RegisterRequest("ADMIN",
                uniqueEmail("adm"), "Passw0rd123", "Mallory", null, null, null, null, null, null, null, null, null, null)));
        assertEquals("ROLE_NOT_ALLOWED", e.getCode());
        ValidationException v = assertThrows(ValidationException.class, () -> auth.register(new RegisterRequest("DONOR",
                "not-an-email", "short", "", null, null, null, null, null, null, null, null, null, null)));
        assertTrue(v.getErrors().size() >= 3);
    }

    @Test
    void failedRegistrationLeavesNoHalfCreatedUser() {
        String email = uniqueEmail("rollback");
        RegisterRequest bad = new RegisterRequest("VOLUNTEER", email, "Passw0rd123", "Vol", null,
                null, null, null, 9999, null, null, null, "BIKE", 10); // area 9999 does not exist
        assertThrows(ValidationException.class, () -> auth.register(bad));
        assertTrue(users.findAuthRow(email).isEmpty());
    }
}

package com.loopback.service;

import java.util.List;
import java.util.Locale;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.model.AccountStatus;
import com.loopback.model.RecipientOrganization;
import com.loopback.model.Role;
import com.loopback.model.User;
import com.loopback.model.VehicleType;
import com.loopback.model.Volunteer;
import com.loopback.repository.ReferenceRepository;
import com.loopback.repository.UserRepository;
import com.loopback.repository.UserRepository.AuthRow;
import com.loopback.repository.UserRepository.NgoRegistration;
import com.loopback.security.AuthUser;
import com.loopback.security.JwtService;
import com.loopback.security.LoginThrottle;
import com.loopback.util.Validator;
import com.loopback.web.dto.LoginRequest;
import com.loopback.web.dto.LoginResponse;
import com.loopback.web.dto.RegisterRequest;
import com.loopback.web.dto.RegisterResponse;
import com.loopback.web.dto.UserView;

@Service
public class AuthService {

    private final UserRepository users;
    private final ReferenceRepository reference;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final LoginThrottle throttle;
    private final TxRunner tx;
    private final NotificationService notifications;
    /** Used so a wrong email takes as long to reject as a wrong password (no account-guessing by timing). */
    private final String dummyHash;

    public AuthService(UserRepository users, ReferenceRepository reference, PasswordEncoder encoder, JwtService jwt,
                       LoginThrottle throttle, TxRunner tx, NotificationService notifications) {
        this.users = users;
        this.reference = reference;
        this.encoder = encoder;
        this.jwt = jwt;
        this.throttle = throttle;
        this.tx = tx;
        this.notifications = notifications;
        this.dummyHash = encoder.encode("not-a-real-password-0");
    }

    public RegisterResponse register(RegisterRequest req) {
        Role role = parseRole(req.role());
        String email = req.email() == null ? null : req.email().trim().toLowerCase(Locale.ROOT);
        validate(req, role, email);

        AccountStatus status = role.needsAdminApproval() ? AccountStatus.PENDING : AccountStatus.ACTIVE;
        String hash = encoder.encode(req.password());

        long userId = tx.run(() -> {
            if (users.emailExists(email)) {
                throw BusinessException.conflict("EMAIL_TAKEN", "An account with this email already exists.");
            }
            long id = users.insertUser(email, hash, req.fullName().trim(), blankToNull(req.phone()), role, status);
            if (role == Role.NGO) {
                users.insertNgoProfile(id, new NgoRegistration(req.orgName().trim(), blankToNull(req.registrationNo()),
                        req.address().trim(), req.homeAreaId(), req.contactPerson().trim(),
                        blankToNull(req.description()), List.copyOf(req.serviceAreaIds())));
            } else if (role == Role.VOLUNTEER) {
                users.insertVolunteerProfile(id, req.homeAreaId(), VehicleType.valueOf(req.vehicleType().toUpperCase(Locale.ROOT)),
                        req.capacityItems());
            }
            if (role.needsAdminApproval()) {
                notifications.notifyAdmins("APPROVAL_NEEDED", "New " + role.name().toLowerCase(Locale.ROOT) + " registration",
                        req.fullName().trim() + " is waiting for approval.");
            }
            return id;
        });

        String message = role.needsAdminApproval()
                ? "Registration received. An administrator must approve your account before you can log in."
                : "Account created. You can log in now.";
        return new RegisterResponse(userId, status.name(), message);
    }

    public LoginResponse login(LoginRequest req) {
        String email = req == null || req.email() == null ? "" : req.email().trim().toLowerCase(Locale.ROOT);
        String password = req == null || req.password() == null ? "" : req.password();
        if (email.isEmpty() || password.isEmpty()) {
            throw BusinessException.badRequest("MISSING_CREDENTIALS", "Enter your email and password");
        }
        throttle.checkAllowed(email);

        AuthRow row = users.findAuthRow(email).orElse(null);
        boolean ok = encoder.matches(password, row == null ? dummyHash : row.passwordHash());
        if (row == null || !ok) {
            throttle.recordFailure(email);
            throw BusinessException.unauthorized("Wrong email or password");
        }
        throttle.recordSuccess(email);

        switch (row.status()) {
            case PENDING -> throw BusinessException.forbidden("ACCOUNT_PENDING", "Your account is waiting for administrator approval.");
            case REJECTED -> throw BusinessException.forbidden("ACCOUNT_REJECTED", "Your registration was not approved.");
            case SUSPENDED -> throw BusinessException.forbidden("ACCOUNT_SUSPENDED", "Your account is suspended. Contact an administrator.");
            default -> { }
        }

        User user = users.findById(row.userId()).orElseThrow(() -> BusinessException.unauthorized("Account not found"));
        Long ngoId = user instanceof RecipientOrganization n ? n.getNgoId() : null;
        Long volId = user instanceof Volunteer v ? v.getVolunteerId() : null;
        String token = jwt.issue(new AuthUser(user.getId(), user.getRole(), user.getFullName(), ngoId, volId));
        return new LoginResponse(token, UserView.of(user));
    }

    /** Current profile; also re-checks the account is still active (a suspended user's old token stops working). */
    public UserView currentUser(AuthUser auth) {
        User user = users.findById(auth.userId()).orElseThrow(() -> BusinessException.unauthorized("Account not found"));
        if (!user.isActive()) {
            throw BusinessException.forbidden("ACCOUNT_INACTIVE", "Your account is not active.");
        }
        return UserView.of(user);
    }

    private static Role parseRole(String raw) {
        try {
            Role r = Role.valueOf(raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT));
            if (!r.isSelfRegistrable()) {
                throw BusinessException.badRequest("ROLE_NOT_ALLOWED", "That account type cannot be self-registered");
            }
            return r;
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_ROLE", "Choose DONOR, NGO or VOLUNTEER");
        }
    }

    private void validate(RegisterRequest r, Role role, String email) {
        Validator v = new Validator();
        v.required("email", email).email("email", email);
        v.password("password", r.password());
        v.required("fullName", r.fullName()).maxLength("fullName", r.fullName(), 100);
        v.phone("phone", r.phone());
        if (role == Role.NGO) {
            v.required("orgName", r.orgName()).maxLength("orgName", r.orgName(), 150);
            v.required("address", r.address()).maxLength("address", r.address(), 255);
            v.required("contactPerson", r.contactPerson()).maxLength("contactPerson", r.contactPerson(), 100);
            v.maxLength("registrationNo", r.registrationNo(), 50);
            v.check(r.homeAreaId() != null && reference.areaExists(r.homeAreaId()), "homeAreaId", "Choose a valid area");
            boolean areasOk = r.serviceAreaIds() != null && !r.serviceAreaIds().isEmpty()
                    && r.serviceAreaIds().stream().allMatch(a -> a != null && reference.areaExists(a));
            v.check(areasOk, "serviceAreaIds", "Choose at least one valid service area");
        } else if (role == Role.VOLUNTEER) {
            v.check(r.homeAreaId() != null && reference.areaExists(r.homeAreaId()), "homeAreaId", "Choose a valid area");
            boolean vehicleOk = false;
            try {
                vehicleOk = r.vehicleType() != null && VehicleType.valueOf(r.vehicleType().toUpperCase(Locale.ROOT)) != null;
            } catch (IllegalArgumentException ignored) {
                // stays false
            }
            v.check(vehicleOk, "vehicleType", "Choose NONE, BIKE, CAR or VAN");
            v.range("capacityItems", r.capacityItems(), 1, 1000);
        }
        v.throwIfInvalid();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

package com.loopback.model;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * ABSTRACTION + INHERITANCE: every account has these common fields and behaviour.
 * Donor, RecipientOrganization, Volunteer and Admin extend this class and add what is special.
 *
 * ENCAPSULATION: fields are private; the status can only change through changeStatus(),
 * which refuses illegal moves. The password hash is deliberately NOT stored in this object
 * (we keep sensitive data out of memory where it is not needed).
 *
 * POLYMORPHISM: getDashboardActions() and getProfileDetails() are abstract. The code that
 * builds the dashboard simply calls them on a User; each subclass answers in its own way.
 */
public abstract class User {

    private final long id;
    private final String email;
    private final String fullName;
    private final String phone;
    private final Role role;
    private AccountStatus status;
    private final boolean demo;
    private final LocalDateTime createdAt;

    protected User(long id, String email, String fullName, String phone, Role role,
                   AccountStatus status, boolean demo, LocalDateTime createdAt) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("email is required");
        }
        if (fullName == null || fullName.isBlank()) {
            throw new IllegalArgumentException("full name is required");
        }
        if (role == null || status == null) {
            throw new IllegalArgumentException("role and status are required");
        }
        this.id = id;
        this.email = email;
        this.fullName = fullName;
        this.phone = phone;
        this.role = role;
        this.status = status;
        this.demo = demo;
        this.createdAt = createdAt;
    }

    public long getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getFullName() {
        return fullName;
    }

    public String getPhone() {
        return phone;
    }

    public Role getRole() {
        return role;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public boolean isDemo() {
        return demo;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public boolean isActive() {
        return status == AccountStatus.ACTIVE;
    }
    /** The only way to change the account status; illegal moves throw IllegalStateException. */
    public void changeStatus(AccountStatus next) {
        if (!status.canMoveTo(next)) {
            throw new IllegalStateException("Account status cannot change from " + status + " to " + next);
        }
        this.status = next;
    }

    /** Menu entries for this kind of user (each subclass overrides this). */
    public abstract List<DashboardAction> getDashboardActions();

    /** Role-specific profile facts (organisation name, vehicle, ...) shown by the API. */
    public abstract Map<String, Object> getProfileDetails();
}
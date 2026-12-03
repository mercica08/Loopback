package com.loopback.model;

/** The four kinds of account. Stored in users.role. */
public enum Role {
    DONOR, NGO, VOLUNTEER, ADMIN;

    /** Roles a person may choose when registering (an ADMIN account can never be self-registered). */
    public boolean isSelfRegistrable() {
        return this != ADMIN;
    }

    /** NGOs and volunteers must be approved by an administrator before they can log in. */
    public boolean needsAdminApproval() {
        return this == NGO || this == VOLUNTEER;
    }
}

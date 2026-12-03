package com.loopback.security;

import com.loopback.model.Role;

/** Who is calling the API, as proven by a valid login token. */
public record AuthUser(long userId, Role role, String fullName, Long ngoId, Long volunteerId) {

    public boolean hasRole(Role r) {
        return role == r;
    }
}

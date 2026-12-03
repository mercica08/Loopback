package com.loopback.web.dto;

import java.util.List;
import java.util.Map;

import com.loopback.model.DashboardAction;
import com.loopback.model.User;

/** What the browser is allowed to see about a user (never the password hash). */
public record UserView(long id, String email, String fullName, String phone, String role, String status,
                       boolean demo, Map<String, Object> profile, List<DashboardAction> actions) {

    /** Polymorphism at work: profile and actions come from the concrete subclass. */
    public static UserView of(User u) {
        return new UserView(u.getId(), u.getEmail(), u.getFullName(), u.getPhone(), u.getRole().name(),
                u.getStatus().name(), u.isDemo(), u.getProfileDetails(), u.getDashboardActions());
    }
}

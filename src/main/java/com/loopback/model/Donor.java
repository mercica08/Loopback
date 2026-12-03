package com.loopback.model;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** A person or business that gives items away. */
public class Donor extends User {

    public Donor(long id, String email, String fullName, String phone, AccountStatus status,
                 boolean demo, LocalDateTime createdAt) {
        super(id, email, fullName, phone, Role.DONOR, status, demo, createdAt);
    }

    @Override
    public List<DashboardAction> getDashboardActions() {
        return List.of(
                new DashboardAction("CREATE_DONATION", "Donate items", "#/donations/new"),
                new DashboardAction("MY_DONATIONS", "My donations", "#/donor/donations"),
                new DashboardAction("APPROVALS", "Requests and plans to approve", "#/donor/approvals"),
                new DashboardAction("NOTIFICATIONS", "Notifications", "#/notifications"));
    }

    @Override
    public Map<String, Object> getProfileDetails() {
        return Map.of();
    }
}

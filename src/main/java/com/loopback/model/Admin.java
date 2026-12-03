package com.loopback.model;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Platform administrator: approves accounts, monitors recovery, investigates disputes. */
public class Admin extends User {

    public Admin(long id, String email, String fullName, String phone, AccountStatus status,
                 boolean demo, LocalDateTime createdAt) {
        super(id, email, fullName, phone, Role.ADMIN, status, demo, createdAt);
    }

    @Override
    public List<DashboardAction> getDashboardActions() {
        return List.of(
                new DashboardAction("STATS", "Statistics", "#/admin/stats"),
                new DashboardAction("APPROVALS", "Account approvals", "#/admin/approvals"),
                new DashboardAction("DONATIONS", "Manage donations", "#/admin/donations"),
                new DashboardAction("RECOVERY", "Recovery cases", "#/admin/recovery"),
                new DashboardAction("DISPUTES", "Delivery disputes", "#/admin/disputes"),
                new DashboardAction("USERS", "User accounts", "#/admin/users"),
                new DashboardAction("NOTIFICATIONS", "Notifications", "#/notifications"));
    }

    @Override
    public Map<String, Object> getProfileDetails() {
        return Map.of();
    }
}

package com.loopback.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.loopback.model.AccountStatus;
import com.loopback.model.Admin;
import com.loopback.model.Donor;
import com.loopback.model.RecipientOrganization;
import com.loopback.model.Role;
import com.loopback.model.User;
import com.loopback.model.VehicleType;
import com.loopback.model.Volunteer;

/**
 * All SQL about users and their role profiles. findById() returns the right SUBCLASS of User
 * (Donor, RecipientOrganization, Volunteer or Admin), which is where polymorphism starts.
 */
@Repository
public class UserRepository {

    /** What login needs: the stored hash plus identity. Deliberately NOT part of the User object. */
    public record AuthRow(long userId, String passwordHash, Role role, AccountStatus status) {
    }

    public record NgoRegistration(String orgName, String registrationNo, String address, int homeAreaId,
                                  String contactPerson, String description, List<Integer> serviceAreaIds) {
    }

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean emailExists(String email) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        return n != null && n > 0;
    }

    public long insertUser(String email, String passwordHash, String fullName, String phone, Role role,
                           AccountStatus status) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO users (email, password_hash, full_name, phone, role, status) VALUES (?,?,?,?,?,?)",
                email, passwordHash, fullName, phone, role.name(), status.name());
    }

    public long insertNgoProfile(long userId, NgoRegistration n) {
        long ngoId = JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO ngo_profiles (user_id, org_name, registration_no, address, home_area_id, contact_person, description)"
                        + " VALUES (?,?,?,?,?,?,?)",
                userId, n.orgName(), n.registrationNo(), n.address(), n.homeAreaId(), n.contactPerson(), n.description());
        for (int areaId : n.serviceAreaIds()) {
            jdbc.update("INSERT INTO ngo_service_areas (ngo_id, area_id) VALUES (?,?)", ngoId, areaId);
        }
        return ngoId;
    }

    public long insertVolunteerProfile(long userId, int homeAreaId, VehicleType vehicle, int capacity) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO volunteer_profiles (user_id, home_area_id, vehicle_type, capacity_items) VALUES (?,?,?,?)",
                userId, homeAreaId, vehicle.name(), capacity);
    }

    public Optional<AuthRow> findAuthRow(String email) {
        List<AuthRow> rows = jdbc.query(
                "SELECT user_id, password_hash, role, status FROM users WHERE email = ?",
                (rs, i) -> new AuthRow(rs.getLong("user_id"), rs.getString("password_hash"),
                        Role.valueOf(rs.getString("role")), AccountStatus.valueOf(rs.getString("status"))),
                email);
        return rows.stream().findFirst();
    }

    public List<Long> findActiveAdminIds() {
        return jdbc.queryForList("SELECT user_id FROM users WHERE role = 'ADMIN' AND status = 'ACTIVE'", Long.class);
    }

    public Optional<User> findById(long userId) {
        List<User> found = jdbc.query(
                "SELECT user_id, email, full_name, phone, role, status, is_demo, created_at FROM users WHERE user_id = ?",
                (rs, i) -> {
                    Role role = Role.valueOf(rs.getString("role"));
                    long id = rs.getLong("user_id");
                    String email = rs.getString("email");
                    String name = rs.getString("full_name");
                    String phone = rs.getString("phone");
                    AccountStatus status = AccountStatus.valueOf(rs.getString("status"));
                    boolean demo = rs.getBoolean("is_demo");
                    var created = JdbcSupport.ts(rs, "created_at");
                    return switch (role) {
                        case DONOR -> new Donor(id, email, name, phone, status, demo, created);
                        case ADMIN -> new Admin(id, email, name, phone, status, demo, created);
                        case NGO -> loadNgo(id, email, name, phone, status, demo, created);
                        case VOLUNTEER -> loadVolunteer(id, email, name, phone, status, demo, created);
                    };
                }, userId);
        return found.stream().findFirst();
    }

    private RecipientOrganization loadNgo(long id, String email, String name, String phone, AccountStatus status,
                                          boolean demo, java.time.LocalDateTime created) {
        return jdbc.queryForObject(
                "SELECT ngo_id, org_name, registration_no, address, home_area_id, contact_person, description"
                        + " FROM ngo_profiles WHERE user_id = ?",
                (rs, i) -> {
                    long ngoId = rs.getLong("ngo_id");
                    List<Integer> areas = jdbc.queryForList(
                            "SELECT area_id FROM ngo_service_areas WHERE ngo_id = ? ORDER BY area_id", Integer.class, ngoId);
                    return new RecipientOrganization(id, email, name, phone, status, demo, created, ngoId,
                            rs.getString("org_name"), rs.getString("registration_no"), rs.getString("address"),
                            rs.getInt("home_area_id"), rs.getString("contact_person"), rs.getString("description"), areas);
                }, id);
    }

    private Volunteer loadVolunteer(long id, String email, String name, String phone, AccountStatus status,
                                    boolean demo, java.time.LocalDateTime created) {
        return jdbc.queryForObject(
                "SELECT volunteer_id, home_area_id, vehicle_type, capacity_items FROM volunteer_profiles WHERE user_id = ?",
                (rs, i) -> new Volunteer(id, email, name, phone, status, demo, created, rs.getLong("volunteer_id"),
                        rs.getInt("home_area_id"), VehicleType.valueOf(rs.getString("vehicle_type")),
                        rs.getInt("capacity_items")),
                id);
    }

    /** A registration waiting for (or decided by) an administrator, for the admin screen. */
    public record AccountRow(long userId, String email, String fullName, String phone, String role, String status,
                             String organisation, boolean demo, java.time.LocalDateTime createdAt) {
    }

    public List<AccountRow> findAccountsByStatus(AccountStatus status) {
        return jdbc.query("SELECT u.user_id, u.email, u.full_name, u.phone, u.role, u.status, u.is_demo, u.created_at,"
                        + " n.org_name FROM users u LEFT JOIN ngo_profiles n ON n.user_id = u.user_id"
                        + " WHERE u.status = ? AND u.role <> 'ADMIN' ORDER BY u.created_at, u.user_id",
                (rs, i) -> new AccountRow(rs.getLong("user_id"), rs.getString("email"), rs.getString("full_name"),
                        rs.getString("phone"), rs.getString("role"), rs.getString("status"), rs.getString("org_name"),
                        rs.getBoolean("is_demo"), JdbcSupport.ts(rs, "created_at")),
                status.name());
    }

    /** Stores a new status; approver details are written only when an administrator approves. */
    public void updateStatus(long userId, AccountStatus status, Long approvedBy, java.time.LocalDateTime approvedAt) {
        if (approvedBy != null) {
            jdbc.update("UPDATE users SET status = ?, approved_by = ?, approved_at = ? WHERE user_id = ?",
                    status.name(), approvedBy, approvedAt, userId);
        } else {
            jdbc.update("UPDATE users SET status = ? WHERE user_id = ?", status.name(), userId);
        }
    }

    public Optional<Long> findUserIdOfNgo(long ngoId) {
        return jdbc.queryForList("SELECT user_id FROM ngo_profiles WHERE ngo_id = ?", Long.class, ngoId).stream().findFirst();
    }

    public Optional<Long> findUserIdOfVolunteer(long volunteerId) {
        return jdbc.queryForList("SELECT user_id FROM volunteer_profiles WHERE volunteer_id = ?", Long.class, volunteerId)
                .stream().findFirst();
    }

    public Optional<AccountStatus> findStatus(long userId) {
        return jdbc.queryForList("SELECT status FROM users WHERE user_id = ?", String.class, userId).stream()
                .findFirst().map(AccountStatus::valueOf);
    }
}

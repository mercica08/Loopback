package com.loopback.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.loopback.model.PickupPlan;
import com.loopback.model.PickupSource;
import com.loopback.model.PlanStatus;
import com.loopback.model.PlanType;

@Repository
public class PlanRepository {

    /** The active volunteer of a plan. */
    public record Assignment(long assignmentId, long planId, long volunteerId, long volunteerUserId,
                             String volunteerName, String status) {
    }

    /** A plan with what a list screen needs. The pickup address is included only for the assigned volunteer. */
    public record PlanRow(long planId, long donationId, String itemName, String planType, String pickupSource,
                          String status, LocalDateTime slotStart, LocalDateTime slotEnd,
                          LocalDateTime collectionDeadline, LocalDateTime approvedAt, LocalDateTime collectedAt,
                          Integer collectedQty, String areaName, String pickupAddress, int totalRequested,
                          String volunteerName) {
    }

    private static final String COLUMNS = "plan_id, donation_id, plan_type, pickup_source, pickup_slot_id, status,"
            + " collection_deadline, proposed_at, approved_at, collected_at, collected_qty, donor_confirmed_at,"
            + " completed_at, failure_reason";

    private static final RowMapper<PickupPlan> MAPPER = (rs, i) -> new PickupPlan(rs.getLong("plan_id"),
            rs.getLong("donation_id"), PlanType.valueOf(rs.getString("plan_type")),
            PickupSource.valueOf(rs.getString("pickup_source")), JdbcSupport.longOrNull(rs, "pickup_slot_id"),
            PlanStatus.valueOf(rs.getString("status")), JdbcSupport.ts(rs, "collection_deadline"),
            JdbcSupport.ts(rs, "proposed_at"), JdbcSupport.ts(rs, "approved_at"), JdbcSupport.ts(rs, "collected_at"),
            JdbcSupport.intOrNull(rs, "collected_qty"), JdbcSupport.ts(rs, "donor_confirmed_at"),
            JdbcSupport.ts(rs, "completed_at"), rs.getString("failure_reason"));

    private static final String ROW_SELECT = "SELECT p.plan_id, p.donation_id, d.item_name, p.plan_type,"
            + " p.pickup_source, p.status, s.slot_start, s.slot_end, p.collection_deadline, p.approved_at,"
            + " p.collected_at, p.collected_qty, a.area_name, d.pickup_address,"
            + " (SELECT COALESCE(SUM(r.quantity),0) FROM donation_requests r WHERE r.plan_id = p.plan_id"
            + "    AND r.status NOT IN ('REJECTED','EXPIRED','CANCELLED')) AS total_requested,"
            + " (SELECT u.full_name FROM pickup_assignments pa JOIN volunteer_profiles vp ON vp.volunteer_id = pa.volunteer_id"
            + "    JOIN users u ON u.user_id = vp.user_id WHERE pa.plan_id = p.plan_id AND pa.is_active = 1) AS volunteer_name"
            + " FROM pickup_plans p JOIN donations d ON d.donation_id = p.donation_id"
            + " JOIN areas a ON a.area_id = d.area_id"
            + " LEFT JOIN donation_pickup_slots s ON s.slot_id = p.pickup_slot_id";

    private static PlanRow rowOf(java.sql.ResultSet rs, boolean includeAddress) throws java.sql.SQLException {
        return new PlanRow(rs.getLong("plan_id"), rs.getLong("donation_id"), rs.getString("item_name"),
                rs.getString("plan_type"), rs.getString("pickup_source"), rs.getString("status"),
                JdbcSupport.ts(rs, "slot_start"), JdbcSupport.ts(rs, "slot_end"),
                JdbcSupport.ts(rs, "collection_deadline"), JdbcSupport.ts(rs, "approved_at"),
                JdbcSupport.ts(rs, "collected_at"), JdbcSupport.intOrNull(rs, "collected_qty"),
                rs.getString("area_name"), includeAddress ? rs.getString("pickup_address") : null,
                rs.getInt("total_requested"), rs.getString("volunteer_name"));
    }

    private final JdbcTemplate jdbc;

    public PlanRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(long donationId, PlanType type, PickupSource source, Long slotId, LocalDateTime deadline,
                       LocalDateTime proposedAt) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO pickup_plans (donation_id, plan_type, pickup_source, pickup_slot_id, collection_deadline,"
                        + " proposed_at) VALUES (?,?,?,?,?,?)",
                donationId, type.name(), source.name(), slotId, deadline, proposedAt);
    }

    public Optional<PickupPlan> findById(long planId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM pickup_plans WHERE plan_id = ?", MAPPER, planId)
                .stream().findFirst();
    }

    public void save(PickupPlan p) {
        jdbc.update("UPDATE pickup_plans SET status = ?, approved_at = ?, collected_at = ?, collected_qty = ?,"
                        + " donor_confirmed_at = ?, completed_at = ?, failure_reason = ? WHERE plan_id = ?",
                p.getStatus().name(), p.getApprovedAt(), p.getCollectedAt(), p.getCollectedQty(),
                p.getDonorConfirmedAt(), p.getCompletedAt(), p.getFailureReason(), p.getId());
    }

    public Optional<PlanRow> findRow(long planId, boolean includeAddress) {
        return jdbc.query(ROW_SELECT + " WHERE p.plan_id = ?", (rs, i) -> rowOf(rs, includeAddress), planId)
                .stream().findFirst();
    }

    public List<PlanRow> findRowsByDonation(long donationId) {
        return jdbc.query(ROW_SELECT + " WHERE p.donation_id = ? ORDER BY p.plan_id", (rs, i) -> rowOf(rs, true),
                donationId);
    }

    /** Approved volunteer plans nobody has claimed yet. No private address in this list. */
    public List<PlanRow> findOpenVolunteerPlans() {
        return jdbc.query(ROW_SELECT + " WHERE p.plan_type <> 'DIRECT' AND (p.status = 'APPROVED' OR (p.plan_type = 'LEFTOVER_REDISTRIBUTION' AND p.status = 'COLLECTED'))"
                + " AND NOT EXISTS (SELECT 1 FROM pickup_assignments pa WHERE pa.plan_id = p.plan_id AND pa.is_active = 1)"
                + " ORDER BY p.collection_deadline", (rs, i) -> rowOf(rs, false));
    }

    /** Plans a volunteer is (still) working on, with the address because they are assigned. */
    public List<PlanRow> findRowsForVolunteer(long volunteerId) {
        return jdbc.query(ROW_SELECT + " WHERE EXISTS (SELECT 1 FROM pickup_assignments pa WHERE pa.plan_id = p.plan_id"
                + " AND pa.volunteer_id = ? AND pa.is_active = 1) ORDER BY p.collection_deadline",
                (rs, i) -> rowOf(rs, true), volunteerId);
    }

    public List<Long> findOverdueApprovedIds(LocalDateTime now) {
        return jdbc.queryForList("SELECT plan_id FROM pickup_plans WHERE status = 'APPROVED' AND collected_at IS NULL"
                + " AND collection_deadline < ? ORDER BY plan_id", Long.class, now);
    }

    // ---- assignments ----------------------------------------------------------------------------------------

    public long insertAssignment(long planId, long volunteerId, LocalDateTime assignedAt) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO pickup_assignments (plan_id, volunteer_id, assigned_at) VALUES (?,?,?)",
                planId, volunteerId, assignedAt);
    }

    public Optional<Assignment> findActiveAssignment(long planId) {
        return jdbc.query("SELECT pa.assignment_id, pa.plan_id, pa.volunteer_id, vp.user_id, u.full_name, pa.status"
                        + " FROM pickup_assignments pa JOIN volunteer_profiles vp ON vp.volunteer_id = pa.volunteer_id"
                        + " JOIN users u ON u.user_id = vp.user_id WHERE pa.plan_id = ? AND pa.is_active = 1",
                (rs, i) -> new Assignment(rs.getLong("assignment_id"), rs.getLong("plan_id"), rs.getLong("volunteer_id"),
                        rs.getLong("user_id"), rs.getString("full_name"), rs.getString("status")),
                planId).stream().findFirst();
    }

    public void markAssignmentStarted(long assignmentId, LocalDateTime now) {
        jdbc.update("UPDATE pickup_assignments SET status = 'IN_PROGRESS', started_at = ? WHERE assignment_id = ?",
                now, assignmentId);
    }

    public void markAssignmentCompleted(long assignmentId, LocalDateTime now) {
        jdbc.update("UPDATE pickup_assignments SET status = 'COMPLETED', completed_at = ? WHERE assignment_id = ?",
                now, assignmentId);
    }

    public void markAssignmentEnded(long assignmentId, String status, LocalDateTime now) {
        jdbc.update("UPDATE pickup_assignments SET status = ?, completed_at = ? WHERE assignment_id = ?",
                status, now, assignmentId);
    }

    /** Sum of items volunteers have already handed to NGOs (for one plan). */
    public int sumHandedOver(long planId) {
        Integer n = jdbc.queryForObject("SELECT COALESCE(SUM(dr.handed_over_qty),0) FROM distribution_records dr"
                + " JOIN donation_requests r ON r.request_id = dr.request_id WHERE r.plan_id = ?", Integer.class, planId);
        return n == null ? 0 : n;
    }

    /** Items currently carried by a volunteer (collected, not yet handed over) across all their active plans. */
    public int volunteerLoad(long volunteerId) {
        Integer n = jdbc.queryForObject("SELECT COALESCE(SUM(p.collected_qty),0) FROM pickup_plans p"
                + " JOIN pickup_assignments pa ON pa.plan_id = p.plan_id AND pa.is_active = 1"
                + " WHERE pa.volunteer_id = ? AND p.status = 'COLLECTED'", Integer.class, volunteerId);
        return n == null ? 0 : n;
    }

    public boolean volunteerHasPlanOnDonation(long volunteerId, long donationId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM pickup_assignments pa JOIN pickup_plans p ON p.plan_id = pa.plan_id"
                + " WHERE pa.volunteer_id = ? AND p.donation_id = ? AND pa.is_active = 1", Integer.class,
                volunteerId, donationId);
        return n != null && n > 0;
    }
}

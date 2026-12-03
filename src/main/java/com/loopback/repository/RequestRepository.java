package com.loopback.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.loopback.model.DonationRequest;
import com.loopback.model.RequestOrigin;
import com.loopback.model.RequestStatus;

@Repository
public class RequestRepository {

    /** A request together with the names a screen needs to show. */
    public record RequestRow(long id, long donationId, String itemName, long donorUserId, long ngoId, String ngoName,
                             Long needId, Long planId, String origin, int quantity, String status,
                             LocalDateTime requestedAt, LocalDateTime expiresAt, LocalDateTime respondedAt,
                             LocalDateTime closedAt, String statusReason, Integer receivedQuantity) {
    }

    private static final String COLUMNS = "request_id, donation_id, ngo_id, need_id, plan_id, origin, quantity, status,"
            + " requested_at, ngo_agreed_at, expires_at, responded_at, closed_at, status_reason";

    private static final RowMapper<DonationRequest> MAPPER = (rs, i) -> new DonationRequest(rs.getLong("request_id"),
            rs.getLong("donation_id"), rs.getLong("ngo_id"), JdbcSupport.longOrNull(rs, "need_id"),
            JdbcSupport.longOrNull(rs, "plan_id"), RequestOrigin.valueOf(rs.getString("origin")),
            rs.getInt("quantity"), RequestStatus.valueOf(rs.getString("status")), JdbcSupport.ts(rs, "requested_at"),
            JdbcSupport.ts(rs, "ngo_agreed_at"), JdbcSupport.ts(rs, "expires_at"), JdbcSupport.ts(rs, "responded_at"),
            JdbcSupport.ts(rs, "closed_at"), rs.getString("status_reason"));

    private static final String ROW_SELECT = "SELECT r.request_id, r.donation_id, d.item_name, d.donor_id, r.ngo_id,"
            + " n.org_name, r.need_id, r.plan_id, r.origin, r.quantity, r.status, r.requested_at, r.expires_at,"
            + " r.responded_at, r.closed_at, r.status_reason, dr.received_qty"
            + " FROM donation_requests r JOIN donations d ON d.donation_id = r.donation_id"
            + " JOIN ngo_profiles n ON n.ngo_id = r.ngo_id"
            + " LEFT JOIN distribution_records dr ON dr.request_id = r.request_id";

    private static final RowMapper<RequestRow> ROW_MAPPER = (rs, i) -> new RequestRow(rs.getLong("request_id"),
            rs.getLong("donation_id"), rs.getString("item_name"), rs.getLong("donor_id"), rs.getLong("ngo_id"),
            rs.getString("org_name"), JdbcSupport.longOrNull(rs, "need_id"), JdbcSupport.longOrNull(rs, "plan_id"),
            rs.getString("origin"), rs.getInt("quantity"), rs.getString("status"),
            JdbcSupport.ts(rs, "requested_at"), JdbcSupport.ts(rs, "expires_at"), JdbcSupport.ts(rs, "responded_at"),
            JdbcSupport.ts(rs, "closed_at"), rs.getString("status_reason"), JdbcSupport.intOrNull(rs, "received_qty"));

    private final JdbcTemplate jdbc;

    public RequestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(long donationId, long ngoId, Long needId, RequestOrigin origin, int quantity,
                       LocalDateTime requestedAt, LocalDateTime ngoAgreedAt, LocalDateTime expiresAt) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO donation_requests (donation_id, ngo_id, need_id, origin, quantity, requested_at,"
                        + " ngo_agreed_at, expires_at) VALUES (?,?,?,?,?,?,?,?)",
                donationId, ngoId, needId, origin.name(), quantity, requestedAt, ngoAgreedAt, expiresAt);
    }

    /** Links a still-PENDING request to a proposed plan (the composite foreign key makes sure the donation matches). */
    public void attachToPlan(long requestId, long planId) {
        jdbc.update("UPDATE donation_requests SET plan_id = ? WHERE request_id = ? AND status = 'PENDING'", planId, requestId);
    }

    public Optional<DonationRequest> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM donation_requests WHERE request_id = ?", MAPPER, id)
                .stream().findFirst();
    }

    public List<DonationRequest> findByPlan(long planId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM donation_requests WHERE plan_id = ? ORDER BY request_id",
                MAPPER, planId);
    }

    public List<DonationRequest> findByDonationAndStatus(long donationId, RequestStatus status) {
        return jdbc.query("SELECT " + COLUMNS + " FROM donation_requests WHERE donation_id = ? AND status = ?"
                + " ORDER BY request_id", MAPPER, donationId, status.name());
    }

    /** Requests still holding stock (PENDING or ACCEPTED) of one NGO for one donation: 0 or 1 by the unique key. */
    public Optional<DonationRequest> findHolding(long donationId, long ngoId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM donation_requests WHERE donation_id = ? AND ngo_id = ?"
                + " AND status IN ('PENDING','ACCEPTED')", MAPPER, donationId, ngoId).stream().findFirst();
    }

    public int countByStatus(long donationId, RequestStatus status) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM donation_requests WHERE donation_id = ? AND status = ?",
                Integer.class, donationId, status.name());
        return n == null ? 0 : n;
    }

    /** Writes every field the model can change. The database triggers re-check the status change. */
    public void save(DonationRequest r) {
        jdbc.update("UPDATE donation_requests SET status = ?, plan_id = ?, ngo_agreed_at = ?, responded_at = ?,"
                        + " closed_at = ?, status_reason = ? WHERE request_id = ?",
                r.getStatus().name(), r.getPlanId(), r.getNgoAgreedAt(), r.getRespondedAt(), r.getClosedAt(),
                r.getStatusReason(), r.getId());
    }

    public Optional<RequestRow> findRow(long id) {
        return jdbc.query(ROW_SELECT + " WHERE r.request_id = ?", ROW_MAPPER, id).stream().findFirst();
    }

    public List<RequestRow> findRowsByDonation(long donationId) {
        return jdbc.query(ROW_SELECT + " WHERE r.donation_id = ? ORDER BY r.request_id", ROW_MAPPER, donationId);
    }

    public List<RequestRow> findRowsByNgo(long ngoId) {
        return jdbc.query(ROW_SELECT + " WHERE r.ngo_id = ? ORDER BY r.request_id DESC", ROW_MAPPER, ngoId);
    }

    public List<RequestRow> findRowsByPlan(long planId) {
        return jdbc.query(ROW_SELECT + " WHERE r.plan_id = ? ORDER BY r.request_id", ROW_MAPPER, planId);
    }

    /** Ids of PENDING requests whose decision deadline has passed (used by the scheduler). */
    public List<Long> findDueToExpire(LocalDateTime now) {
        return jdbc.queryForList("SELECT request_id FROM donation_requests WHERE status = 'PENDING'"
                + " AND expires_at <= ? ORDER BY request_id", Long.class, now);
    }

    /** Accepted requests whose plan is approved and ready to be collected (DIRECT, or a volunteer is assigned). */
    public int countAcceptedScheduled(long donationId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM donation_requests r JOIN pickup_plans p ON p.plan_id = r.plan_id"
                + " WHERE r.donation_id = ? AND r.status = 'ACCEPTED' AND p.status = 'APPROVED'"
                + " AND (p.plan_type = 'DIRECT' OR EXISTS (SELECT 1 FROM pickup_assignments pa"
                + " WHERE pa.plan_id = p.plan_id AND pa.is_active = 1))", Integer.class, donationId);
        return n == null ? 0 : n;
    }
}

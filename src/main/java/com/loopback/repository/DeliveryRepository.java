package com.loopback.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.loopback.model.DistributionRecord;
import com.loopback.model.RecordStatus;

@Repository
public class DeliveryRepository {

    /** A handover waiting for (or already answered by) the NGO, with names for display. */
    public record RecordRow(long recordId, long requestId, long donationId, String itemName, long ngoId,
                            String ngoName, int agreedQuantity, int handedOverQty, Integer receivedQty,
                            String status, String handedOverBy, LocalDateTime handedOverAt) {
    }

    public record DisputeRow(long disputeId, long recordId, long requestId, long donationId, String itemName,
                             String ngoName, String raisedBy, String reason, int handedOverQtySeen,
                             int receivedQtySeen, String status, Integer resolvedQty, String resolutionNote,
                             LocalDateTime createdAt) {
    }

    private static final String COLUMNS = "record_id, request_id, handed_over_by, handed_over_qty, handed_over_at,"
            + " received_qty, received_at, confirmed_by, status";

    private static final RowMapper<DistributionRecord> MAPPER = (rs, i) -> new DistributionRecord(rs.getLong("record_id"),
            rs.getLong("request_id"), rs.getLong("handed_over_by"), rs.getInt("handed_over_qty"),
            JdbcSupport.ts(rs, "handed_over_at"), JdbcSupport.intOrNull(rs, "received_qty"),
            JdbcSupport.ts(rs, "received_at"), JdbcSupport.longOrNull(rs, "confirmed_by"),
            RecordStatus.valueOf(rs.getString("status")));

    private static final String ROW_SELECT = "SELECT dr.record_id, dr.request_id, r.donation_id, d.item_name, r.ngo_id,"
            + " n.org_name, r.quantity, dr.handed_over_qty, dr.received_qty, dr.status, u.full_name AS handed_by,"
            + " dr.handed_over_at FROM distribution_records dr"
            + " JOIN donation_requests r ON r.request_id = dr.request_id"
            + " JOIN donations d ON d.donation_id = r.donation_id JOIN ngo_profiles n ON n.ngo_id = r.ngo_id"
            + " JOIN users u ON u.user_id = dr.handed_over_by";

    private static final RowMapper<RecordRow> ROW_MAPPER = (rs, i) -> new RecordRow(rs.getLong("record_id"),
            rs.getLong("request_id"), rs.getLong("donation_id"), rs.getString("item_name"), rs.getLong("ngo_id"),
            rs.getString("org_name"), rs.getInt("quantity"), rs.getInt("handed_over_qty"),
            JdbcSupport.intOrNull(rs, "received_qty"), rs.getString("status"), rs.getString("handed_by"),
            JdbcSupport.ts(rs, "handed_over_at"));

    private final JdbcTemplate jdbc;

    public DeliveryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insertRecord(long requestId, long handedOverBy, int qty, LocalDateTime at) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO distribution_records (request_id, handed_over_by, handed_over_qty, handed_over_at)"
                        + " VALUES (?,?,?,?)", requestId, handedOverBy, qty, at);
    }

    public Optional<DistributionRecord> findById(long recordId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM distribution_records WHERE record_id = ?", MAPPER, recordId)
                .stream().findFirst();
    }

    public Optional<DistributionRecord> findByRequest(long requestId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM distribution_records WHERE request_id = ?", MAPPER, requestId)
                .stream().findFirst();
    }

    public void save(DistributionRecord r) {
        jdbc.update("UPDATE distribution_records SET received_qty = ?, received_at = ?, confirmed_by = ?, status = ?"
                        + " WHERE record_id = ?",
                r.getReceivedQty(), r.getReceivedAt(), r.getConfirmedBy(), r.getStatus().name(), r.getId());
    }

    public Optional<RecordRow> findRow(long recordId) {
        return jdbc.query(ROW_SELECT + " WHERE dr.record_id = ?", ROW_MAPPER, recordId).stream().findFirst();
    }

    public List<RecordRow> findRowsForNgo(long ngoId) {
        return jdbc.query(ROW_SELECT + " WHERE r.ngo_id = ? ORDER BY dr.record_id DESC", ROW_MAPPER, ngoId);
    }

    // ---- disputes ------------------------------------------------------------------------------------------

    public long insertDispute(long recordId, long raisedBy, String reason, int handedSeen, int receivedSeen) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO delivery_disputes (record_id, raised_by, reason, handed_over_qty_seen, received_qty_seen)"
                        + " VALUES (?,?,?,?,?)", recordId, raisedBy, reason, handedSeen, receivedSeen);
    }

    public boolean resolveDispute(long recordId, long adminUserId, int resolvedQty, String note, LocalDateTime now) {
        return jdbc.update("UPDATE delivery_disputes SET status = 'RESOLVED', resolved_by = ?, resolved_qty = ?,"
                        + " resolution_note = ?, resolved_at = ? WHERE record_id = ? AND status = 'OPEN'",
                adminUserId, resolvedQty, note, now, recordId) > 0;
    }

    private static final String DISPUTE_SELECT = "SELECT x.dispute_id, x.record_id, dr.request_id, r.donation_id,"
            + " d.item_name, n.org_name, u.full_name AS raised_by_name, x.reason, x.handed_over_qty_seen,"
            + " x.received_qty_seen, x.status, x.resolved_qty, x.resolution_note, x.created_at"
            + " FROM delivery_disputes x JOIN distribution_records dr ON dr.record_id = x.record_id"
            + " JOIN donation_requests r ON r.request_id = dr.request_id JOIN donations d ON d.donation_id = r.donation_id"
            + " JOIN ngo_profiles n ON n.ngo_id = r.ngo_id JOIN users u ON u.user_id = x.raised_by";

    public List<DisputeRow> findDisputes(boolean openOnly) {
        return jdbc.query(DISPUTE_SELECT + (openOnly ? " WHERE x.status = 'OPEN'" : "") + " ORDER BY x.dispute_id DESC",
                (rs, i) -> new DisputeRow(rs.getLong("dispute_id"), rs.getLong("record_id"), rs.getLong("request_id"),
                        rs.getLong("donation_id"), rs.getString("item_name"), rs.getString("org_name"),
                        rs.getString("raised_by_name"), rs.getString("reason"), rs.getInt("handed_over_qty_seen"),
                        rs.getInt("received_qty_seen"), rs.getString("status"),
                        JdbcSupport.intOrNull(rs, "resolved_qty"), rs.getString("resolution_note"),
                        JdbcSupport.ts(rs, "created_at")));
    }
}

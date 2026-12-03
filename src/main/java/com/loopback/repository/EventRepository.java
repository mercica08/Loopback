package com.loopback.repository;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopback.model.EventType;

/** The audit trail. The database refuses UPDATE and DELETE on this table, so history cannot be rewritten. */
@Repository
public class EventRepository {

    public record EventRow(long id, Long requestId, Long planId, String type, String actorName, String fromStatus,
                           String toStatus, Integer quantity, String details, LocalDateTime occurredAt) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcTemplate jdbc;

    public EventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Appends one event. A null eventKey means "no duplicate protection needed". */
    public void append(long donationId, Long requestId, Long planId, EventType type, Long actorUserId,
                       String fromStatus, String toStatus, Integer quantity, Map<String, Object> details,
                       String eventKey) {
        jdbc.update("INSERT INTO donation_events (donation_id, request_id, plan_id, event_type, actor_user_id,"
                        + " from_status, to_status, quantity, details, event_key) VALUES (?,?,?,?,?,?,?,?,?,?)",
                donationId, requestId, planId, type.name(), actorUserId, fromStatus, toStatus, quantity,
                toJson(details), eventKey);
    }

    /**
     * Idempotent append: if an event with this key already exists, nothing is added and false is returned.
     * (A failed duplicate INSERT does not abort the surrounding transaction in MySQL.)
     */
    public boolean appendOnce(long donationId, Long requestId, Long planId, EventType type, Long actorUserId,
                              String fromStatus, String toStatus, Integer quantity, Map<String, Object> details,
                              String eventKey) {
        try {
            append(donationId, requestId, planId, type, actorUserId, fromStatus, toStatus, quantity, details, eventKey);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public List<EventRow> timeline(long donationId) {
        return jdbc.query(
                "SELECT e.event_id, e.request_id, e.plan_id, e.event_type, u.full_name AS actor, e.from_status,"
                        + " e.to_status, e.quantity, e.details, e.occurred_at"
                        + " FROM donation_events e LEFT JOIN users u ON u.user_id = e.actor_user_id"
                        + " WHERE e.donation_id = ? ORDER BY e.event_id",
                (rs, i) -> new EventRow(rs.getLong("event_id"), JdbcSupport.longOrNull(rs, "request_id"),
                        JdbcSupport.longOrNull(rs, "plan_id"), rs.getString("event_type"),
                        rs.getString("actor") == null ? "System" : rs.getString("actor"),
                        rs.getString("from_status"), rs.getString("to_status"),
                        JdbcSupport.intOrNull(rs, "quantity"), rs.getString("details"),
                        JdbcSupport.ts(rs, "occurred_at")),
                donationId);
    }

    public int countByType(long donationId, EventType type) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM donation_events WHERE donation_id = ? AND event_type = ?",
                Integer.class, donationId, type.name());
        return n == null ? 0 : n;
    }

    private static String toJson(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return null;
        }
        try {
            return JSON.writeValueAsString(new LinkedHashMap<>(details));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not write audit details", e);
        }
    }
}

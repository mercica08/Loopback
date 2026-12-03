package com.loopback.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.loopback.model.NeedStatus;
import com.loopback.model.RecipientNeed;
import com.loopback.model.Urgency;

@Repository
public class NeedRepository {

    private static final String SELECT = "SELECT n.need_id, n.ngo_id, n.category_id, n.description, n.quantity_needed,"
            + " n.urgency, n.needed_by, n.status, n.created_at, b.committed_quantity, b.remaining_quantity"
            + " FROM recipient_needs n JOIN v_need_balance b ON b.need_id = n.need_id";

    private static final RowMapper<RecipientNeed> MAPPER = (rs, i) -> new RecipientNeed(rs.getLong("need_id"),
            rs.getLong("ngo_id"), rs.getInt("category_id"), rs.getString("description"), rs.getInt("quantity_needed"),
            Urgency.valueOf(rs.getString("urgency")), rs.getDate("needed_by").toLocalDate(),
            NeedStatus.valueOf(rs.getString("status")), JdbcSupport.ts(rs, "created_at"),
            rs.getInt("committed_quantity"), rs.getInt("remaining_quantity"));

    private final JdbcTemplate jdbc;

    public NeedRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(long ngoId, int categoryId, String description, int quantity, Urgency urgency,
                       LocalDate neededBy, LocalDateTime createdAt) {
        return JdbcSupport.insertAndGetId(jdbc,
                "INSERT INTO recipient_needs (ngo_id, category_id, description, quantity_needed, urgency, needed_by,"
                        + " created_at) VALUES (?,?,?,?,?,?,?)",
                ngoId, categoryId, description, quantity, urgency.name(), neededBy, createdAt);
    }

    public Optional<RecipientNeed> findById(long needId) {
        return jdbc.query(SELECT + " WHERE n.need_id = ?", MAPPER, needId).stream().findFirst();
    }

    public List<RecipientNeed> findByNgo(long ngoId) {
        return jdbc.query(SELECT + " WHERE n.ngo_id = ? ORDER BY n.status, n.needed_by, n.need_id", MAPPER, ngoId);
    }

    public boolean close(long needId, LocalDateTime now) {
        return jdbc.update("UPDATE recipient_needs SET status = 'CLOSED', closed_at = ? WHERE need_id = ? AND status = 'OPEN'",
                now, needId) > 0;
    }
}

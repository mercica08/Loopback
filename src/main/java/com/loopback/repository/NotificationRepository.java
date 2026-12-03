package com.loopback.repository;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepository {

    public record NotificationRow(long id, Long donationId, String type, String title, String message,
                                  boolean read, LocalDateTime createdAt) {
    }

    private final JdbcTemplate jdbc;

    public NotificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(long userId, Long donationId, String type, String title, String message) {
        jdbc.update("INSERT INTO notifications (user_id, donation_id, type, title, message) VALUES (?,?,?,?,?)",
                userId, donationId, type, title, message);
    }

    public List<NotificationRow> findForUser(long userId, int limit) {
        return jdbc.query(
                "SELECT notification_id, donation_id, type, title, message, is_read, created_at FROM notifications"
                        + " WHERE user_id = ? ORDER BY created_at DESC, notification_id DESC LIMIT ?",
                (rs, i) -> new NotificationRow(rs.getLong("notification_id"), JdbcSupport.longOrNull(rs, "donation_id"),
                        rs.getString("type"), rs.getString("title"), rs.getString("message"),
                        rs.getBoolean("is_read"), JdbcSupport.ts(rs, "created_at")),
                userId, limit);
    }

    public int countUnread(long userId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND is_read = FALSE",
                Integer.class, userId);
        return n == null ? 0 : n;
    }

    /** Only marks the notification if it belongs to this user. Returns true if something changed. */
    public boolean markRead(long userId, long notificationId) {
        return jdbc.update(
                "UPDATE notifications SET is_read = TRUE, read_at = NOW() WHERE notification_id = ? AND user_id = ? AND is_read = FALSE",
                notificationId, userId) > 0;
    }

    public boolean existsForUser(long userId, long notificationId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE notification_id = ? AND user_id = ?",
                Integer.class, notificationId, userId);
        return n != null && n > 0;
    }

    public int markAllRead(long userId) {
        return jdbc.update("UPDATE notifications SET is_read = TRUE, read_at = NOW() WHERE user_id = ? AND is_read = FALSE",
                userId);
    }
}

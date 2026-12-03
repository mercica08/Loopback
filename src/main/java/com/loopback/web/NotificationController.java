package com.loopback.web;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.repository.NotificationRepository.NotificationRow;
import com.loopback.security.AnyRole;
import com.loopback.security.AuthUser;
import com.loopback.service.NotificationService;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @AnyRole
    @GetMapping
    public Map<String, Object> list(AuthUser user) {
        List<NotificationRow> items = notifications.list(user.userId());
        return Map.of("unread", notifications.unreadCount(user.userId()), "items", items);
    }

    @AnyRole
    @PostMapping("/{id}/read")
    public Map<String, Object> read(AuthUser user, @PathVariable long id) {
        notifications.markRead(user.userId(), id);
        return Map.of("ok", true);
    }

    @AnyRole
    @PostMapping("/read-all")
    public Map<String, Object> readAll(AuthUser user) {
        return Map.of("marked", notifications.markAllRead(user.userId()));
    }
}

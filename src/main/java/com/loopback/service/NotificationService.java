package com.loopback.service;

import java.util.List;

import org.springframework.stereotype.Service;

import com.loopback.exception.BusinessException;
import com.loopback.repository.NotificationRepository;
import com.loopback.repository.NotificationRepository.NotificationRow;
import com.loopback.repository.UserRepository;

@Service
public class NotificationService {

    private final List<Notifier> notifiers;
    private final NotificationRepository repository;
    private final UserRepository users;

    public NotificationService(List<Notifier> notifiers, NotificationRepository repository, UserRepository users) {
        this.notifiers = notifiers;
        this.repository = repository;
        this.users = users;
    }

    /** Sends through every Notifier (polymorphism: we do not care which kinds exist). */
    public void notifyUser(long userId, Long donationId, String type, String title, String message) {
        for (Notifier n : notifiers) {
            n.send(userId, donationId, type, title, message);
        }
    }

    public void notifyAdmins(String type, String title, String message) {
        for (long adminId : users.findActiveAdminIds()) {
            notifyUser(adminId, null, type, title, message);
        }
    }

    public List<NotificationRow> list(long userId) {
        return repository.findForUser(userId, 100);
    }

    public int unreadCount(long userId) {
        return repository.countUnread(userId);
    }

    public void markRead(long userId, long notificationId) {
        // Marking an already-read notification again is fine (idempotent); another user's id is "not found".
        if (!repository.markRead(userId, notificationId) && !repository.existsForUser(userId, notificationId)) {
            throw BusinessException.notFound("Notification not found");
        }
    }

    public int markAllRead(long userId) {
        return repository.markAllRead(userId);
    }
}

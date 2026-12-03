package com.loopback.service;

import org.springframework.stereotype.Component;

import com.loopback.repository.NotificationRepository;

/** Stores the notification in the database so the user sees it in the app inbox. */
@Component
public class InAppNotifier implements Notifier {

    private final NotificationRepository repository;

    public InAppNotifier(NotificationRepository repository) {
        this.repository = repository;
    }

    @Override
    public void send(long userId, Long donationId, String type, String title, String message) {
        repository.insert(userId, donationId, type, title, message);
    }
}

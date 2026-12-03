package com.loopback.service;

/**
 * ABSTRACTION + POLYMORPHISM: callers only know "something can notify a user". Today there are two
 * implementations (database inbox, log line). Email or SMS could be added later without touching callers.
 */
public interface Notifier {
    void send(long userId, Long donationId, String type, String title, String message);
}

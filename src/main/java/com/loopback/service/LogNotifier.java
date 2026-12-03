package com.loopback.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Writes a line to the console log; handy while demonstrating. */
@Component
public class LogNotifier implements Notifier {

    private static final Logger LOG = LoggerFactory.getLogger(LogNotifier.class);

    @Override
    public void send(long userId, Long donationId, String type, String title, String message) {
        LOG.info("NOTIFY user={} donation={} [{}] {}", userId, donationId, type, title);
    }
}

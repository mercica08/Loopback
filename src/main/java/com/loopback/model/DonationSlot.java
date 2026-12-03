package com.loopback.model;

import java.time.LocalDateTime;

/** One pickup window offered by a donor. */
public record DonationSlot(long id, long donationId, LocalDateTime start, LocalDateTime end) {
    public DonationSlot {
        if (start == null || end == null || !end.isAfter(start)) {
            throw new IllegalArgumentException("A pickup slot must end after it starts");
        }
    }
}

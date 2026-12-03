package com.loopback.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Life cycle of one NGO's request for (part of) a donation.
 *
 * PENDING and ACCEPTED are the only statuses that HOLD quantity. Every other
 * status releases it, which is how an expired or failed request frees stock.
 */
public enum RequestStatus {
    PENDING, ACCEPTED, REJECTED, EXPIRED, CANCELLED, COLLECTION_FAILED, PARTIALLY_DELIVERED, COMPLETED;

    private static final Map<RequestStatus, Set<RequestStatus>> NEXT = new EnumMap<>(RequestStatus.class);

    static {
        NEXT.put(PENDING, EnumSet.of(ACCEPTED, REJECTED, EXPIRED, CANCELLED));
        NEXT.put(ACCEPTED, EnumSet.of(COMPLETED, PARTIALLY_DELIVERED, COLLECTION_FAILED, CANCELLED));
        for (RequestStatus s : values()) {
            NEXT.putIfAbsent(s, EnumSet.noneOf(RequestStatus.class));
        }
    }

    public Set<RequestStatus> allowedNext() {
        return Collections.unmodifiableSet(NEXT.get(this));
    }

    public boolean canMoveTo(RequestStatus next) {
        return NEXT.get(this).contains(next);
    }

    public boolean isTerminal() {
        return NEXT.get(this).isEmpty();
    }

    /** True while the request keeps quantity reserved. */
    public boolean holdsQuantity() {
        return this == PENDING || this == ACCEPTED;
    }
}

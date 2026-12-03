package com.loopback.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The donation state machine. This table is the Java twin of the rows in the
 * database table status_transitions (a test checks that the two always agree).
 *
 * A status can only move along the arrows below; anything else is refused.
 */
public enum DonationStatus {
    AVAILABLE, REQUESTED, ACCEPTED, COLLECTION_SCHEDULED, COLLECTED,
    PARTIALLY_DISTRIBUTED, RECOVERY_PENDING, FULLY_DISTRIBUTED, WITHDRAWN;

    private static final Map<DonationStatus, Set<DonationStatus>> NEXT = new EnumMap<>(DonationStatus.class);

    static {
        NEXT.put(AVAILABLE, EnumSet.of(REQUESTED, WITHDRAWN));
        NEXT.put(REQUESTED, EnumSet.of(AVAILABLE, ACCEPTED, RECOVERY_PENDING, WITHDRAWN));
        NEXT.put(ACCEPTED, EnumSet.of(REQUESTED, COLLECTION_SCHEDULED, COLLECTED, PARTIALLY_DISTRIBUTED,
                RECOVERY_PENDING, WITHDRAWN));
        NEXT.put(COLLECTION_SCHEDULED, EnumSet.of(COLLECTED, RECOVERY_PENDING));
        NEXT.put(COLLECTED, EnumSet.of(PARTIALLY_DISTRIBUTED, FULLY_DISTRIBUTED, RECOVERY_PENDING));
        NEXT.put(PARTIALLY_DISTRIBUTED, EnumSet.of(FULLY_DISTRIBUTED, RECOVERY_PENDING));
        NEXT.put(RECOVERY_PENDING, EnumSet.of(REQUESTED, ACCEPTED, WITHDRAWN));
        NEXT.put(FULLY_DISTRIBUTED, EnumSet.noneOf(DonationStatus.class));
        NEXT.put(WITHDRAWN, EnumSet.noneOf(DonationStatus.class));
    }

    public Set<DonationStatus> allowedNext() {
        return Collections.unmodifiableSet(NEXT.get(this));
    }

    public boolean canMoveTo(DonationStatus next) {
        return NEXT.get(this).contains(next);
    }

    /** FULLY_DISTRIBUTED and WITHDRAWN are final. */
    public boolean isTerminal() {
        return NEXT.get(this).isEmpty();
    }

    /** Statuses in which NGOs may still ask for (part of) the donation. */
    public boolean isOpenForRequests() {
        return this == AVAILABLE || this == REQUESTED || this == ACCEPTED || this == RECOVERY_PENDING;
    }

    /** Statuses in which the donor can still withdraw (before anything left the donor's hands). */
    public boolean allowsWithdrawal() {
        return canMoveTo(WITHDRAWN);
    }
}

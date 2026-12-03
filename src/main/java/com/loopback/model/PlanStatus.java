package com.loopback.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Life cycle of a pickup plan. */
public enum PlanStatus {
    PROPOSED, APPROVED, COLLECTED, COMPLETED, FAILED, CANCELLED;

    private static final Map<PlanStatus, Set<PlanStatus>> NEXT = new EnumMap<>(PlanStatus.class);

    static {
        NEXT.put(PROPOSED, EnumSet.of(APPROVED, CANCELLED));
        NEXT.put(APPROVED, EnumSet.of(COLLECTED, COMPLETED, FAILED, CANCELLED));
        NEXT.put(COLLECTED, EnumSet.of(COMPLETED));
        for (PlanStatus s : values()) {
            NEXT.putIfAbsent(s, EnumSet.noneOf(PlanStatus.class));
        }
    }

    public Set<PlanStatus> allowedNext() {
        return Collections.unmodifiableSet(NEXT.get(this));
    }

    public boolean canMoveTo(PlanStatus next) {
        return NEXT.get(this).contains(next);
    }

    public boolean isTerminal() {
        return NEXT.get(this).isEmpty();
    }
}

package com.loopback.matching;

import java.util.List;

import com.loopback.model.DonationSlot;
import com.loopback.model.PickupSource;
import com.loopback.model.PlanType;

/** What the engine proposes: who gets how many, by which kind of plan, and (for a donor pickup) at which time. */
public record Allocation(PlanType type, PickupSource source, DonationSlot slot, List<Share> shares) {

    /** One organisation's portion. */
    public record Share(ScoredCandidate candidate, int quantity) {
    }

    public int placed() {
        return shares.stream().mapToInt(Share::quantity).sum();
    }
}

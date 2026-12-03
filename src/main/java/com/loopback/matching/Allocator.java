package com.loopback.matching;

import java.util.ArrayList;
import java.util.List;

import com.loopback.model.PickupSource;
import com.loopback.model.PlanType;

/**
 * Turns a ranked list into a proposal, in this order of preference:
 *   1. ONE organisation takes everything (the default: least inconvenience for the donor).
 *   2. Only if the donor allows splitting: several organisations share it through one volunteer pickup.
 *   3. Otherwise nothing is proposed now; the donation stays in recovery for future matching.
 * Never proposes more than the quantity to place, so it can never over-allocate.
 */
public final class Allocator {

    public static final int MAX_RECIPIENTS = 4;

    private Allocator() {
    }

    public static AllocationResult allocate(List<ScoredCandidate> ranked, MatchContext ctx) {
        int toPlace = ctx.quantityToPlace();
        boolean custody = ctx.source() == PickupSource.VOLUNTEER_CUSTODY;
        if (ranked.isEmpty()) {
            return AllocationResult.none("no organisation currently needs this kind of item");
        }
        // 1. one organisation takes the whole quantity (must also be able to collect if it is a direct pickup)
        for (ScoredCandidate c : ranked) {
            if (c.candidate().remainingQuantity() >= toPlace && (custody || c.bestSlot() != null)) {
                return AllocationResult.of(new Allocation(custody ? PlanType.LEFTOVER_REDISTRIBUTION : PlanType.DIRECT,
                        ctx.source(), custody ? null : c.bestSlot(), List.of(new Allocation.Share(c, toPlace))));
            }
        }
        if (!ctx.allowSplit()) {
            return AllocationResult.none("no single organisation needs all " + toPlace
                    + " items and the donor has not allowed splitting");
        }
        // 2. share between several organisations (best scores first)
        List<Allocation.Share> shares = new ArrayList<>();
        int left = toPlace;
        for (ScoredCandidate c : ranked) {
            if (shares.size() == MAX_RECIPIENTS || left == 0) {
                break;
            }
            int q = Math.min(c.candidate().remainingQuantity(), left);
            if (q > 0) {
                shares.add(new Allocation.Share(c, q));
                left -= q;
            }
        }
        if (shares.isEmpty()) {
            return AllocationResult.none("no organisation has anything left to receive");
        }
        if (custody) {
            return AllocationResult.of(new Allocation(PlanType.LEFTOVER_REDISTRIBUTION, ctx.source(), null, shares));
        }
        if (shares.size() == 1 && shares.get(0).candidate().bestSlot() != null) {
            return AllocationResult.of(new Allocation(PlanType.DIRECT, ctx.source(), shares.get(0).candidate().bestSlot(), shares));
        }
        // a volunteer collects once at the donor's earliest upcoming time and delivers to everyone
        return AllocationResult.of(new Allocation(PlanType.VOLUNTEER_CONSOLIDATED, ctx.source(), ctx.slots().get(0), shares));
    }
}

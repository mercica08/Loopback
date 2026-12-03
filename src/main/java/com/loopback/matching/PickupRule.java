package com.loopback.matching;

import com.loopback.model.PickupSource;

/**
 * Up to 15 points. If a volunteer already holds the items, delivery is flexible (full marks). Otherwise the NGO
 * must be able to collect in one of the donor's pickup times.
 */
public class PickupRule implements ScoreRule {

    static final int MAX = 15;

    @Override
    public ScorePart score(MatchContext ctx, MatchCandidate c) {
        if (ctx.source() == PickupSource.VOLUNTEER_CUSTODY) {
            return new ScorePart("pickup", MAX, MAX, "a volunteer delivers, so timing is flexible");
        }
        if (PickupCompatibility.firstCompatible(ctx.slots(), c.windows()).isPresent()) {
            return new ScorePart("pickup", MAX, MAX, "can collect in one of the donor's pickup times");
        }
        return new ScorePart("pickup", 0, MAX, "no pickup time fits its opening hours (needs a volunteer)");
    }
}

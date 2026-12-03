package com.loopback.matching;

/**
 * Up to 30 points. No distances are calculated (no map service is used): the NGO either serves the donation's area
 * (30), or one of its areas is in the same zone (15), or neither (0).
 */
public class LocationRule implements ScoreRule {

    static final int MAX = 30;

    @Override
    public ScorePart score(MatchContext ctx, MatchCandidate c) {
        if (c.servesArea(ctx.donationAreaId())) {
            return new ScorePart("location", MAX, MAX, "serves the donation's area");
        }
        String zone = ctx.donationZone();
        boolean sameZone = zone != null && (zone.equals(ctx.zoneByArea().get(c.homeAreaId()))
                || c.serviceAreaIds().stream().anyMatch(a -> zone.equals(ctx.zoneByArea().get(a))));
        if (sameZone) {
            return new ScorePart("location", 15, MAX, "same zone (" + zone + ")");
        }
        return new ScorePart("location", 0, MAX, "different zone");
    }
}

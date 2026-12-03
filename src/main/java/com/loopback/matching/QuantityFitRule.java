package com.loopback.matching;

/** Up to 30 points: full marks if the NGO can take everything that must be placed; otherwise proportional. */
public class QuantityFitRule implements ScoreRule {

    static final int MAX = 30;

    @Override
    public ScorePart score(MatchContext ctx, MatchCandidate c) {
        int needed = c.remainingQuantity();
        int toPlace = ctx.quantityToPlace();
        if (needed >= toPlace) {
            return new ScorePart("quantity", MAX, MAX, "needs " + needed + ", can take all " + toPlace);
        }
        int points = (int) Math.round(MAX * (double) needed / toPlace);
        return new ScorePart("quantity", points, MAX, "needs only " + needed + " of " + toPlace);
    }
}

package com.loopback.matching;

/** Up to 25 points: HIGH 25, MEDIUM 15, LOW 5. */
public class UrgencyRule implements ScoreRule {

    static final int MAX = 25;

    @Override
    public ScorePart score(MatchContext ctx, MatchCandidate c) {
        return new ScorePart("urgency", c.urgency().getPoints(), MAX, "urgency " + c.urgency());
    }
}

package com.loopback.matching;
//abs+poly
public interface ScoreRule {
    ScorePart score(MatchContext context, MatchCandidate candidate);
}

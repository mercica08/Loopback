package com.loopback.matching;

import java.util.List;
import java.util.stream.Collectors;

import com.loopback.model.DonationSlot;

/** A candidate with its score parts (out of 100) and the earliest pickup time that suits it (donor source only). */
public record ScoredCandidate(MatchCandidate candidate, List<ScorePart> parts, int total, DonationSlot bestSlot) {

    /** "quantity 30/30 (needs 20, can take all 20); urgency 25/25 ..." for logs and the audit trail. */
    public String explanation() {
        return parts.stream().map(p -> p.rule() + " " + p.points() + "/" + p.max() + " (" + p.reason() + ")")
                .collect(Collectors.joining("; "));
    }
}

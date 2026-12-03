package com.loopback.matching;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;

/**
 * Transparent, deterministic ranking (no AI): each rule gives points, the points are added up (maximum 100) and the
 * candidates are sorted by total. Ties are broken by (1) larger remaining need, (2) earlier needed-by date,
 * (3) lower NGO id, so the same input always gives the same order.
 *
 * Maximum points: quantity fit 30 + urgency 25 + location 30 + pickup compatibility 15 = 100.
 * This class only calculates; it never touches the database.
 */
@Service
public class MatchingService {

    private final List<ScoreRule> rules = List.of(new QuantityFitRule(), new UrgencyRule(), new LocationRule(),
            new PickupRule());

    public List<ScoredCandidate> rank(MatchContext ctx, List<MatchCandidate> candidates) {
        List<ScoredCandidate> scored = new ArrayList<>();
        for (MatchCandidate c : candidates) {
            List<ScorePart> parts = new ArrayList<>();
            int total = 0;
            for (ScoreRule rule : rules) {
                ScorePart part = rule.score(ctx, c);
                parts.add(part);
                total += part.points();
            }
            var slot = PickupCompatibility.firstCompatible(ctx.slots(), c.windows()).orElse(null);
            scored.add(new ScoredCandidate(c, List.copyOf(parts), total, slot));
        }
        scored.sort(Comparator.comparingInt(ScoredCandidate::total).reversed()
                .thenComparing(Comparator.comparingInt((ScoredCandidate s) -> s.candidate().remainingQuantity()).reversed())
                .thenComparing(s -> s.candidate().neededBy())
                .thenComparingLong(s -> s.candidate().ngoId()));
        return scored;
    }
}

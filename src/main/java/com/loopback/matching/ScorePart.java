package com.loopback.matching;

/** The points one rule gave, with a plain-language reason so every ranking can be explained. */
public record ScorePart(String rule, int points, int max, String reason) {
}

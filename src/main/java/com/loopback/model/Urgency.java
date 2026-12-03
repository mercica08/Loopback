package com.loopback.model;

/** How urgently an NGO needs something. Each level has the points used by the matching score. */
public enum Urgency {
    LOW(5), MEDIUM(15), HIGH(25);

    private final int points;

    Urgency(int points) {
        this.points = points;
    }

    public int getPoints() {
        return points;
    }
}

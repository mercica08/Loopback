package com.loopback.model;

/** One menu entry on a user's dashboard. The front end draws the menu from these. */
public record DashboardAction(String key, String label, String route) {
}

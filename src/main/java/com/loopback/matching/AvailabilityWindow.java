package com.loopback.matching;

import java.time.LocalTime;

/** A weekly time window in which an NGO can collect (ISO weekday: 1 = Monday ... 7 = Sunday). */
public record AvailabilityWindow(int isoWeekday, LocalTime start, LocalTime end) {
}

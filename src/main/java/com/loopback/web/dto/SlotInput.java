package com.loopback.web.dto;

import java.time.LocalDateTime;

/** A pickup window: ISO date-time text such as "2026-11-10T10:00:00" (Chennai time). */
public record SlotInput(LocalDateTime start, LocalDateTime end) {
}

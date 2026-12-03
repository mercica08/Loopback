package com.loopback.matching;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.loopback.model.DonationSlot;

/** Does one of the donor's pickup times fall inside an NGO's weekly opening hours? */
public final class PickupCompatibility {

    /** The overlap must be at least this long to count (a 5-minute overlap is no use). */
    public static final Duration MINIMUM_OVERLAP = Duration.ofMinutes(30);

    private PickupCompatibility() {
    }

    /** An NGO that has published no opening hours is treated as always available. */
    public static boolean isCompatible(DonationSlot slot, List<AvailabilityWindow> windows) {
        if (windows.isEmpty()) {
            return true;
        }
        for (LocalDate day = slot.start().toLocalDate(); !day.isAfter(slot.end().toLocalDate()); day = day.plusDays(1)) {
            for (AvailabilityWindow w : windows) {
                if (w.isoWeekday() != day.getDayOfWeek().getValue()) {
                    continue;
                }
                LocalDateTime from = max(slot.start(), day.atTime(w.start()));
                LocalDateTime to = min(slot.end(), day.atTime(w.end()));
                if (!to.isBefore(from) && Duration.between(from, to).compareTo(MINIMUM_OVERLAP) >= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The earliest of the (already sorted, future) slots that suits the NGO. */
    public static Optional<DonationSlot> firstCompatible(List<DonationSlot> slots, List<AvailabilityWindow> windows) {
        return slots.stream().filter(s -> isCompatible(s, windows)).findFirst();
    }

    private static LocalDateTime max(LocalDateTime a, LocalDateTime b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDateTime min(LocalDateTime a, LocalDateTime b) {
        return a.isBefore(b) ? a : b;
    }
}

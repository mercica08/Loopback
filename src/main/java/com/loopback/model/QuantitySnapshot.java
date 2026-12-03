package com.loopback.model;

/**
 * The quantity figures of one donation at one moment (read from the view v_donation_quantities).
 *
 *   total      : what the donor listed
 *   held       : promised to NGOs (PENDING or ACCEPTED requests), not yet handed over
 *   delivered  : confirmed as received by NGOs
 *   available  : total - held - delivered  (can still be offered to someone)
 *   remaining  : total - delivered         (still physically with the donor or a volunteer)
 */
public record QuantitySnapshot(int total, int held, int delivered, int available, int remaining) {

    public QuantitySnapshot {
        if (total <= 0 || held < 0 || delivered < 0) {
            throw new IllegalStateException("Invalid quantities: total=" + total + ", held=" + held
                    + ", delivered=" + delivered);
        }
        if (held + delivered > total) {
            throw new IllegalStateException("Over-allocated donation: held " + held + " + delivered "
                    + delivered + " > total " + total);
        }
        if (available != total - held - delivered || remaining != total - delivered) {
            throw new IllegalStateException("Inconsistent quantity snapshot");
        }
    }

    public static QuantitySnapshot of(int total, int held, int delivered) {
        return new QuantitySnapshot(total, held, delivered, total - held - delivered, total - delivered);
    }

    public boolean isFullyDelivered() {
        return delivered == total;
    }
}

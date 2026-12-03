package com.loopback.model;

import java.time.LocalDateTime;

/** One failed or short request that left stock needing a new home. */
public record RecoveryCase(long id, long donationId, long triggerRequestId, RecoveryReason reason, int quantityReleased,
                           CaseStatus status, LocalDateTime openedAt, LocalDateTime resolvedAt) {
}

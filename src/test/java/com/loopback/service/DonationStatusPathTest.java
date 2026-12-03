package com.loopback.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.loopback.model.DonationStatus;

/** The route-finder that moves a donation through the state machine one legal step at a time. */
class DonationStatusPathTest {

    @Test
    void findsShortestLegalRoute() {
        assertEquals(List.of(DonationStatus.REQUESTED, DonationStatus.ACCEPTED, DonationStatus.COLLECTION_SCHEDULED),
                DonationStatusService.path(DonationStatus.AVAILABLE, DonationStatus.COLLECTION_SCHEDULED));
        assertEquals(List.of(DonationStatus.REQUESTED), DonationStatusService.path(DonationStatus.AVAILABLE, DonationStatus.REQUESTED));
        assertEquals(List.of(DonationStatus.FULLY_DISTRIBUTED),
                DonationStatusService.path(DonationStatus.COLLECTED, DonationStatus.FULLY_DISTRIBUTED));
    }

    @Test
    void neverUsesRecoveryOrWithdrawalAsAStepStone() {
        // COLLECTION_SCHEDULED -> AVAILABLE is only possible through RECOVERY_PENDING, which must be chosen on purpose.
        assertNull(DonationStatusService.path(DonationStatus.COLLECTION_SCHEDULED, DonationStatus.AVAILABLE));
    }

    @Test
    void recoveryCanBeTheDestination() {
        assertEquals(List.of(DonationStatus.RECOVERY_PENDING),
                DonationStatusService.path(DonationStatus.COLLECTION_SCHEDULED, DonationStatus.RECOVERY_PENDING));
    }

    @Test
    void impossibleRoutesReturnNull() {
        assertNull(DonationStatusService.path(DonationStatus.FULLY_DISTRIBUTED, DonationStatus.AVAILABLE));
        assertNull(DonationStatusService.path(DonationStatus.WITHDRAWN, DonationStatus.REQUESTED));
    }
}

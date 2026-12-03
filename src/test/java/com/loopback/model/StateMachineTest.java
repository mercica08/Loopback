package com.loopback.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

class StateMachineTest {

    @Test
    void donationLegalAndIllegalMoves() {
        assertTrue(DonationStatus.AVAILABLE.canMoveTo(DonationStatus.REQUESTED));
        assertTrue(DonationStatus.COLLECTED.canMoveTo(DonationStatus.RECOVERY_PENDING));
        assertFalse(DonationStatus.AVAILABLE.canMoveTo(DonationStatus.COLLECTED));
        assertFalse(DonationStatus.FULLY_DISTRIBUTED.canMoveTo(DonationStatus.AVAILABLE));
        assertFalse(DonationStatus.WITHDRAWN.canMoveTo(DonationStatus.REQUESTED));
    }

    @Test
    void terminalStatesHaveNoExit() {
        assertTrue(DonationStatus.FULLY_DISTRIBUTED.isTerminal());
        assertTrue(DonationStatus.WITHDRAWN.isTerminal());
        assertFalse(DonationStatus.RECOVERY_PENDING.isTerminal());
        for (RequestStatus s : RequestStatus.values()) {
            if (s != RequestStatus.PENDING && s != RequestStatus.ACCEPTED) {
                assertTrue(s.isTerminal(), s + " should be terminal");
            }
        }
    }

    @Test
    void onlyPendingAndAcceptedRequestsHoldQuantity() {
        for (RequestStatus s : RequestStatus.values()) {
            assertEquals(s == RequestStatus.PENDING || s == RequestStatus.ACCEPTED, s.holdsQuantity(), s.name());
        }
    }

    @Test
    void accountStatusRules() {
        assertTrue(AccountStatus.PENDING.canMoveTo(AccountStatus.ACTIVE));
        assertFalse(AccountStatus.REJECTED.canMoveTo(AccountStatus.ACTIVE));
        assertFalse(AccountStatus.ACTIVE.canMoveTo(AccountStatus.PENDING));
    }

    @Test
    void donationObjectRefusesIllegalStatusChange() {
        Donation d = new Donation(1, 1, 1, "Books", null, ItemCondition.GOOD, 10, true, 1, "addr", null,
                DonationStatus.AVAILABLE, LocalDateTime.now());
        assertThrows(IllegalStateException.class, () -> d.changeStatus(DonationStatus.COLLECTED));
        d.changeStatus(DonationStatus.REQUESTED);
        assertEquals(DonationStatus.REQUESTED, d.getStatus());
    }

    @Test
    void donationRejectsBadQuantity() {
        assertThrows(IllegalArgumentException.class, () -> new Donation(1, 1, 1, "Books", null, ItemCondition.GOOD,
                0, true, 1, "a", null, DonationStatus.AVAILABLE, LocalDateTime.now()));
        assertThrows(IllegalArgumentException.class, () -> Donation.requireValidQuantity(100_001));
    }

    @Test
    void requestLifecycleAndExpiry() {
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 10, 0);
        DonationRequest r = new DonationRequest(1, 1, 1, null, null, RequestOrigin.NGO_REQUEST, 5,
                RequestStatus.PENDING, now.minusHours(80), null, now.minusHours(8), null, null, null);
        assertTrue(r.isDueToExpire(now));
        r.expire(now);
        assertEquals(RequestStatus.EXPIRED, r.getStatus());
        assertThrows(IllegalStateException.class, () -> r.cancel(now, "x"));
    }

    @Test
    void requestPartialDeliveryReleasesShortfall() {
        LocalDateTime now = LocalDateTime.now();
        DonationRequest r = new DonationRequest(1, 1, 1, null, 9L, RequestOrigin.NGO_REQUEST, 10,
                RequestStatus.ACCEPTED, now, now, now.plusDays(1), now, null, null);
        r.completeDelivery(now, 6);
        assertEquals(RequestStatus.PARTIALLY_DELIVERED, r.getStatus());
        assertFalse(r.isHolding());
    }

    @Test
    void deliveryRecordMismatchBecomesDisputed() {
        LocalDateTime now = LocalDateTime.now();
        DistributionRecord rec = new DistributionRecord(1, 1, 2, 10, now, null, null, null,
                RecordStatus.AWAITING_NGO_CONFIRMATION);
        assertEquals(RecordStatus.DISPUTED, rec.confirmReceipt(5, 8, now));
        rec.resolveDispute(9);
        assertEquals(RecordStatus.CONFIRMED, rec.getStatus());
        assertEquals(9, rec.getReceivedQty());
    }

    @Test
    void quantitySnapshotAddsUp() {
        QuantitySnapshot q = QuantitySnapshot.of(100, 30, 20);
        assertEquals(50, q.available());
        assertEquals(80, q.remaining());
        assertThrows(IllegalStateException.class, () -> QuantitySnapshot.of(10, 8, 5));
    }
}

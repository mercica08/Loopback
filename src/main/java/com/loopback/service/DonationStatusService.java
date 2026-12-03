package com.loopback.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.loopback.model.Donation;
import com.loopback.model.DonationStatus;
import com.loopback.model.EventType;
import com.loopback.model.QuantitySnapshot;
import com.loopback.model.RequestStatus;
import com.loopback.repository.DonationRepository;
import com.loopback.repository.EventRepository;
import com.loopback.repository.RecoveryRepository;
import com.loopback.repository.RequestRepository;

/**
 * Keeps donations.status in line with the facts (requests, plans, deliveries).
 *
 * Instead of every service deciding "what should the donation status be now?", they all call sync().
 * sync() works out the status the facts imply, then walks there one LEGAL step at a time (the same
 * state machine the database enforces) and writes one STATUS_CHANGED audit event per step.
 *
 * The caller must already hold the donation row lock (DonationRepository.lockById).
 */
@Service
public class DonationStatusService {

    private final DonationRepository donations;
    private final RequestRepository requests;
    private final EventRepository events;
    private final RecoveryRepository recovery;

    public DonationStatusService(DonationRepository donations, RequestRepository requests, EventRepository events,
                                 RecoveryRepository recovery) {
        this.donations = donations;
        this.requests = requests;
        this.events = events;
        this.recovery = recovery;
    }

    /** Recalculates and applies the status. Returns the (possibly unchanged) status. */
    public DonationStatus sync(long donationId, Long actorUserId) {
        Donation donation = donations.findById(donationId).orElseThrow();
        DonationStatus current = donation.getStatus();
        if (current.isTerminal()) {
            return current;
        }
        DonationStatus desired = desiredStatus(donationId, current);
        if (desired == current) {
            return current;
        }
        List<DonationStatus> path = path(current, desired);
        if (path == null) {
            throw new IllegalStateException("No legal route for donation " + donationId + " from " + current + " to " + desired);
        }
        DonationStatus from = current;
        for (DonationStatus step : path) {
            donations.updateStatus(donationId, step);
            events.append(donationId, null, null, EventType.STATUS_CHANGED, actorUserId, from.name(), step.name(),
                    null, null, null);
            from = step;
        }
        return desired;
    }

    /**
     * What the facts say. RECOVERY_PENDING is derived from one fact only: an unfinished recovery case exists and
     * nothing is currently in flight (no pending or accepted request). The Recovery Engine opens and closes the
     * cases; this method never invents them.
     */
    DonationStatus desiredStatus(long donationId, DonationStatus current) {
        QuantitySnapshot q = donations.quantities(donationId);
        if (q.isFullyDelivered()) {
            return DonationStatus.FULLY_DISTRIBUTED;
        }
        boolean inFlight = requests.countByStatus(donationId, RequestStatus.ACCEPTED)
                + requests.countByStatus(donationId, RequestStatus.PENDING) > 0;
        if (!inFlight && recovery.hasUnfinishedCase(donationId)
                && (current == DonationStatus.RECOVERY_PENDING || current.canMoveTo(DonationStatus.RECOVERY_PENDING))) {
            return DonationStatus.RECOVERY_PENDING;
        }
        if (donations.anyPlanCollected(donationId)) {
            return q.delivered() > 0 ? DonationStatus.PARTIALLY_DISTRIBUTED : DonationStatus.COLLECTED;
        }
        int accepted = requests.countByStatus(donationId, RequestStatus.ACCEPTED);
        int pending = requests.countByStatus(donationId, RequestStatus.PENDING);
        if (accepted > 0) {
            if (requests.countAcceptedScheduled(donationId) > 0) {
                return DonationStatus.COLLECTION_SCHEDULED;
            }
            // A donation already scheduled is not moved back when a volunteer drops out (the schedule stays).
            return current == DonationStatus.COLLECTION_SCHEDULED ? current : DonationStatus.ACCEPTED;
        }
        if (pending > 0) {
            return DonationStatus.REQUESTED;
        }
        return current == DonationStatus.RECOVERY_PENDING ? current : DonationStatus.AVAILABLE;
    }

    /**
     * Shortest legal route through the state machine (breadth-first search). Recovery and withdrawal are never
     * used as stepping stones: they must be chosen on purpose.
     */
    static List<DonationStatus> path(DonationStatus from, DonationStatus to) {
        Map<DonationStatus, DonationStatus> parent = new EnumMap<>(DonationStatus.class);
        Deque<DonationStatus> queue = new ArrayDeque<>();
        queue.add(from);
        parent.put(from, null);
        while (!queue.isEmpty()) {
            DonationStatus node = queue.poll();
            if (node == to) {
                List<DonationStatus> route = new ArrayList<>();
                for (DonationStatus s = to; s != from; s = parent.get(s)) {
                    route.add(s);
                }
                Collections.reverse(route);
                return route;
            }
            for (DonationStatus next : node.allowedNext()) {
                boolean steppingStone = next == DonationStatus.RECOVERY_PENDING || next == DonationStatus.WITHDRAWN;
                if (!parent.containsKey(next) && (!steppingStone || next == to)) {
                    parent.put(next, node);
                    queue.add(next);
                }
            }
        }
        return null;
    }
}

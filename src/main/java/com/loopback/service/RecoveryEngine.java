package com.loopback.service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.matching.Allocation;
import com.loopback.matching.AllocationResult;
import com.loopback.matching.Allocator;
import com.loopback.matching.MatchCandidate;
import com.loopback.matching.MatchContext;
import com.loopback.matching.MatchingService;
import com.loopback.matching.ScoredCandidate;
import com.loopback.model.CaseStatus;
import com.loopback.model.Donation;
import com.loopback.model.DonationRequest;
import com.loopback.model.DonationSlot;
import com.loopback.model.EventType;
import com.loopback.model.PickupPlan;
import com.loopback.model.PickupSource;
import com.loopback.model.PlanStatus;
import com.loopback.model.QuantitySnapshot;
import com.loopback.model.RecoveryCase;
import com.loopback.model.RecoveryReason;
import com.loopback.model.RecoveryTrigger;
import com.loopback.model.RequestOrigin;
import com.loopback.model.RequestStatus;
import com.loopback.model.Role;
import com.loopback.repository.DonationRepository;
import com.loopback.repository.EventRepository;
import com.loopback.repository.PlanRepository;
import com.loopback.repository.RecoveryRepository;
import com.loopback.repository.RequestRepository;
import com.loopback.repository.UserRepository;
import com.loopback.security.AuthUser;

/**
 * THE RECOVERY ENGINE. A separate service (controllers only call it) that keeps a donation alive when a plan fails.
 *
 * What it guarantees (the brief's mandatory rules):
 *  - a failed collection never cancels the donation: the stock is released and a recovery CASE is opened;
 *  - while a case is unfinished the donation stays active (status RECOVERY_PENDING) and can be matched again later;
 *  - reservations are released on failure / expiry / rejection, and new offers are PENDING requests that hold stock
 *    through the same database-checked quantity rules, so the same quantity is never offered twice;
 *  - the donor's arrangements are never changed without the donor approving the proposed plan (ProposalService);
 *  - every step is written to the audit trail, and processing the same failure twice creates nothing new
 *    (recovery_cases.trigger_request_id is UNIQUE and event keys are UNIQUE).
 *
 * Every public method that changes data takes the donation row lock first, like the rest of the system.
 */
@Service
public class RecoveryEngine {

    private static final Logger LOG = LoggerFactory.getLogger(RecoveryEngine.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** What one scheduler/admin sweep did. */
    public record SweepResult(int expiredRequests, int failedPlans, int cancelledProposals, int attempts) {
    }

    private enum Outcome { PROPOSED, NO_MATCH, SKIPPED, CLOSED }

    private final DonationRepository donations;
    private final RequestRepository requests;
    private final PlanRepository plans;
    private final RecoveryRepository recovery;
    private final EventRepository events;
    private final UserRepository users;
    private final DonationStatusService statusService;
    private final NotificationService notifications;
    private final RequestService requestService;
    private final MatchingService matching;
    private final TxRunner tx;
    private final Clock clock;
    private final long expiryHours;
    private final long recheckMinutes;

    public RecoveryEngine(DonationRepository donations, RequestRepository requests, PlanRepository plans,
                          RecoveryRepository recovery, EventRepository events, UserRepository users,
                          DonationStatusService statusService, NotificationService notifications,
                          RequestService requestService, MatchingService matching, TxRunner tx, Clock clock,
                          @Value("${loopback.request-expiry-hours:72}") long expiryHours,
                          @Value("${loopback.recovery.recheck-minutes:60}") long recheckMinutes) {
        this.donations = donations;
        this.requests = requests;
        this.plans = plans;
        this.recovery = recovery;
        this.events = events;
        this.users = users;
        this.statusService = statusService;
        this.notifications = notifications;
        this.requestService = requestService;
        this.matching = matching;
        this.tx = tx;
        this.clock = clock;
        this.expiryHours = expiryHours;
        this.recheckMinutes = recheckMinutes;
    }

    // =====================================================================================================
    //  1. FAILURES  (collection failed / short delivery)
    // =====================================================================================================

    /**
     * Somebody reports that an ACCEPTED request will not be collected / delivered. Returns the recovery case id.
     * Reporting the same failure twice returns the same case and changes nothing (idempotent).
     */
    public long reportFailure(AuthUser actor, long requestId, String reason) {
        if (reason != null && reason.length() > 200) {
            throw BusinessException.badRequest("REASON_TOO_LONG", "The reason can have at most 200 characters");
        }
        String why = reason == null || reason.isBlank() ? "Collection failed" : reason.trim();
        return tx.run(() -> {
            long donationId = requests.findById(requestId).orElseThrow(() -> BusinessException.notFound("Request not found"))
                    .getDonationId();
            Donation d = donations.lockById(donationId).orElseThrow();
            DonationRequest r = requests.findById(requestId).orElseThrow();
            requireMayReport(actor, d, r);
            if (r.getStatus() == RequestStatus.COLLECTION_FAILED) {
                return recovery.findCaseByTrigger(requestId).map(RecoveryCase::id).orElseThrow();
            }
            if (r.getStatus() != RequestStatus.ACCEPTED) {
                throw BusinessException.conflict("ILLEGAL_STATE", "Only an accepted request can fail to be collected.");
            }
            return failRequest(d, r, why, actor.userId(), LocalDateTime.now(clock));
        });
    }

    /** Called inside DeliveryService when an organisation received fewer items than agreed. Lock already held. */
    public void onShortDelivery(Donation d, DonationRequest r, int shortfall, long actorUserId, LocalDateTime now) {
        openCase(d, r, RecoveryReason.SHORT_DELIVERY, shortfall, actorUserId, now);
    }

    private void requireMayReport(AuthUser actor, Donation d, DonationRequest r) {
        boolean allowed = switch (actor.role()) {
            case ADMIN -> true;
            case DONOR -> d.isOwnedBy(actor.userId());
            case NGO -> r.belongsToNgo(actor.ngoId());
            case VOLUNTEER -> r.getPlanId() != null && plans.findActiveAssignment(r.getPlanId())
                    .filter(a -> a.volunteerId() == actor.volunteerId()).isPresent();
        };
        if (!allowed) {
            throw BusinessException.notFound("Request not found");
        }
    }

    /** ACCEPTED -> COLLECTION_FAILED, plan housekeeping, then a recovery case. Lock held by the caller. */
    private long failRequest(Donation d, DonationRequest r, String reason, Long actorUserId, LocalDateTime now) {
        Long planId = r.getPlanId();
        int quantity = r.getQuantity();
        r.markCollectionFailed(now, reason);
        requests.save(r);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        events.appendOnce(d.getId(), r.getId(), planId, EventType.COLLECTION_FAILED, actorUserId,
                RequestStatus.ACCEPTED.name(), RequestStatus.COLLECTION_FAILED.name(), quantity, details,
                "COLLECTION_FAILED:REQ:" + r.getId());
        events.appendOnce(d.getId(), r.getId(), planId, EventType.RESERVATION_RELEASED, actorUserId, null, null, quantity,
                Map.of("reason", "Collection failed"), "RESERVATION_RELEASED:REQ:" + r.getId());
        if (planId != null) {
            PickupPlan plan = plans.findById(planId).orElseThrow();
            boolean othersLeft = requests.findByPlan(planId).stream().anyMatch(x -> x.getStatus() == RequestStatus.ACCEPTED);
            if (!othersLeft) {
                if (plan.getStatus() == PlanStatus.APPROVED) {
                    plan.fail(now, reason);
                    plans.save(plan);
                    plans.findActiveAssignment(planId).ifPresent(a -> plans.markAssignmentEnded(a.assignmentId(), "CANCELLED", now));
                } else if (plan.getStatus() == PlanStatus.COLLECTED) {
                    plan.complete(now);
                    plans.save(plan);
                    plans.findActiveAssignment(planId).ifPresent(a -> plans.markAssignmentCompleted(a.assignmentId(), now));
                }
            }
        }
        users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, d.getId(), "COLLECTION_FAILED",
                "Collection marked as failed", "The pickup of " + d.getItemName() + " was marked as failed (" + reason + ")."));
        return openCase(d, r, RecoveryReason.COLLECTION_FAILED, quantity, actorUserId, now);
    }

    /** Opens the case (once per trigger request), re-syncs the donation status and runs the first attempt. */
    private long openCase(Donation d, DonationRequest trigger, RecoveryReason reason, int quantity, Long actorUserId,
                          LocalDateTime now) {
        Optional<Long> created = recovery.insertCase(d.getId(), trigger.getId(), reason, quantity, now);
        if (created.isEmpty()) {
            return recovery.findCaseByTrigger(trigger.getId()).map(RecoveryCase::id).orElseThrow();
        }
        long caseId = created.get();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("caseId", caseId);
        details.put("reason", reason.name());
        events.append(d.getId(), trigger.getId(), trigger.getPlanId(), EventType.RECOVERY_OPENED, actorUserId, null, null,
                quantity, details, "RECOVERY_OPENED:REQ:" + trigger.getId());
        statusService.sync(d.getId(), actorUserId);
        notifications.notifyUser(d.getDonorId(), d.getId(), "RECOVERY_OPENED", "We are finding another home for " + d.getItemName(),
                quantity + " items of " + d.getItemName() + " are still available. Your donation stays active; "
                        + "nothing changes about your pickup until you approve a new plan.");
        RecoveryCase c = recovery.findCase(caseId).orElseThrow();
        attemptLocked(d, c, RecoveryTrigger.FAILURE_EVENT, now);
        return caseId;
    }

    // =====================================================================================================
    //  2. MATCHING ATTEMPTS
    // =====================================================================================================

    /** Runs one attempt for one case (admin button, new need, scheduler). Returns true if a plan was proposed. */
    public boolean attempt(long caseId, RecoveryTrigger trigger) {
        return tx.run(() -> {
            RecoveryCase c = recovery.findCase(caseId).orElseThrow(() -> BusinessException.notFound("Recovery case not found"));
            Donation d = donations.lockById(c.donationId()).orElseThrow();
            c = recovery.findCase(caseId).orElseThrow();
            return attemptLocked(d, c, trigger, LocalDateTime.now(clock)) == Outcome.PROPOSED;
        });
    }

    private Outcome attemptLocked(Donation d, RecoveryCase c, RecoveryTrigger trigger, LocalDateTime now) {
        if (c.status() != CaseStatus.OPEN) {
            return Outcome.SKIPPED;
        }
        if (d.getStatus().isTerminal()) {
            finish(d, c, CaseStatus.CLOSED, "donation is " + d.getStatus(), null, now);
            return Outcome.CLOSED;
        }
        QuantitySnapshot q = donations.quantities(d.getId());
        int toPlace = Math.min(c.quantityReleased(), q.available());
        if (toPlace <= 0) {
            finish(d, c, CaseStatus.CLOSED, "the stock is no longer available", null, now);
            return Outcome.CLOSED;
        }
        DonationRequest trigger0 = requests.findById(c.triggerRequestId()).orElseThrow();
        PickupPlan originPlan = trigger0.getPlanId() == null ? null : plans.findById(trigger0.getPlanId()).orElse(null);
        boolean custody = originPlan != null && originPlan.getType().needsVolunteer() && originPlan.getCollectedAt() != null;
        PickupSource source = custody ? PickupSource.VOLUNTEER_CUSTODY : PickupSource.DONOR;
        List<DonationSlot> slots = donations.findSlots(d.getId()).stream().filter(s -> s.end().isAfter(now))
                .sorted((a, b) -> a.start().compareTo(b.start())).toList();

        Map<Long, String> excluded = recovery.findExcludedNgos(d.getId());
        List<MatchCandidate> eligible = recovery.findCandidates(d.getCategoryId(), now.toLocalDate()).stream()
                .filter(x -> !excluded.containsKey(x.ngoId())).toList();
        MatchContext ctx = new MatchContext(d.getAreaId(), toPlace, source, slots, recovery.zoneByArea(), d.isAllowSplit());
        List<ScoredCandidate> ranked = onePerNgo(matching.rank(ctx, eligible));

        AllocationResult result;
        if (source == PickupSource.DONOR && slots.isEmpty()) {
            result = AllocationResult.none("the donor has no upcoming pickup time (the donor was asked to add one)");
        } else {
            result = Allocator.allocate(ranked, ctx);
        }

        int attemptNo = recovery.nextAttemptNo(c.id());
        String ranking = rankingJson(ctx, ranked, excluded, result);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("caseId", c.id());
        details.put("attemptNo", attemptNo);
        details.put("trigger", trigger.name());
        details.put("quantityToPlace", toPlace);
        details.put("candidates", ranked.size());
        if (!result.found()) {
            recovery.insertAttempt(c.id(), attemptNo, trigger, false, toPlace, ranked.size(), null, ranking, now);
            details.put("reason", result.noMatchReason());
            events.append(d.getId(), c.triggerRequestId(), null, EventType.RECOVERY_ATTEMPTED, null, null, null, toPlace,
                    details, "RECOVERY_ATTEMPTED:CASE:" + c.id() + ":" + attemptNo);
            events.append(d.getId(), c.triggerRequestId(), null, EventType.RECOVERY_NO_MATCH, null, null, null, toPlace,
                    details, "RECOVERY_NO_MATCH:CASE:" + c.id() + ":" + attemptNo);
            if (attemptNo == 1) {
                notifications.notifyUser(d.getDonorId(), d.getId(), "RECOVERY_NO_MATCH", "No match yet for " + d.getItemName(),
                        "No organisation can take " + toPlace + " items right now (" + result.noMatchReason()
                                + "). Your donation stays active and we will keep checking.");
            }
            return Outcome.NO_MATCH;
        }
        propose(d, c, result.allocation(), attemptNo, toPlace, ranked.size(), ranking, trigger, details, now);
        return Outcome.PROPOSED;
    }

    private void propose(Donation d, RecoveryCase c, Allocation a, int attemptNo, int toPlace, int evaluated, String ranking,
                         RecoveryTrigger trigger, Map<String, Object> details, LocalDateTime now) {
        Long slotId = a.slot() == null ? null : a.slot().id();
        LocalDateTime deadline = a.slot() == null ? now.plusHours(24) : a.slot().end().plusHours(24);
        long planId = plans.insert(d.getId(), a.type(), a.source(), slotId, deadline, now);
        List<Map<String, Object>> shares = new ArrayList<>();
        for (Allocation.Share s : a.shares()) {
            MatchCandidate mc = s.candidate().candidate();
            long reqId = requests.insert(d.getId(), mc.ngoId(), mc.needId(), RequestOrigin.RECOVERY_PROPOSAL, s.quantity(), now,
                    null, now.plusHours(expiryHours));
            requests.attachToPlan(reqId, planId);
            events.append(d.getId(), reqId, planId, EventType.REQUEST_CREATED, null, null, RequestStatus.PENDING.name(),
                    s.quantity(), Map.of("origin", "RECOVERY_PROPOSAL", "ngoId", mc.ngoId(), "score", s.candidate().total()),
                    "REQUEST_CREATED:REQ:" + reqId);
            Map<String, Object> share = new LinkedHashMap<>();
            share.put("ngoId", mc.ngoId());
            share.put("organisation", mc.orgName());
            share.put("quantity", s.quantity());
            share.put("score", s.candidate().total());
            shares.add(share);
            notifications.notifyUser(mc.ngoUserId(), d.getId(), "RECOVERY_OFFER", "Offer: " + s.quantity() + " x " + d.getItemName(),
                    "A donation looking for a new home matches your need. Please agree or decline. The donor must also approve.");
        }
        int total = a.placed();
        events.append(d.getId(), null, planId, EventType.PLAN_PROPOSED, null, null, PlanStatus.PROPOSED.name(), total,
                Map.of("caseId", c.id(), "type", a.type().name(), "source", a.source().name()), "PLAN_PROPOSED:PLAN:" + planId);
        recovery.insertAttempt(c.id(), attemptNo, trigger, true, toPlace, evaluated, planId, ranking, now);
        recovery.updateStatus(c.id(), CaseStatus.PLAN_PROPOSED, null);
        details.put("planId", planId);
        details.put("type", a.type().name());
        details.put("shares", shares);
        events.append(d.getId(), null, planId, EventType.RECOVERY_ATTEMPTED, null, null, null, total, details,
                "RECOVERY_ATTEMPTED:CASE:" + c.id() + ":" + attemptNo);
        statusService.sync(d.getId(), null);
        notifications.notifyUser(d.getDonorId(), d.getId(), "RECOVERY_PROPOSAL", "New plan proposed for " + d.getItemName(),
                "We found " + a.shares().size() + " organisation(s) for " + total + " items. Once they agree, please approve "
                        + "or decline the plan. Nothing changes until you approve.");
    }

    private static List<ScoredCandidate> onePerNgo(List<ScoredCandidate> ranked) {
        Set<Long> seen = new LinkedHashSet<>();
        List<ScoredCandidate> out = new ArrayList<>();
        for (ScoredCandidate s : ranked) {
            if (seen.add(s.candidate().ngoId())) {
                out.add(s);
            }
        }
        return out;
    }

    private static String rankingJson(MatchContext ctx, List<ScoredCandidate> ranked, Map<Long, String> excluded,
                                      AllocationResult result) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("rules", "quantity 30 + urgency 25 + location 30 + pickup 15 = 100; ties: larger need, earlier date, lower NGO id");
        root.put("quantityToPlace", ctx.quantityToPlace());
        root.put("source", ctx.source().name());
        root.put("donorAllowsSplit", ctx.allowSplit());
        root.put("upcomingPickupTimes", ctx.slots().size());
        List<Map<String, Object>> ex = new ArrayList<>();
        excluded.forEach((id, why) -> ex.add(Map.of("ngoId", id, "reason", why)));
        root.put("excluded", ex);
        List<Map<String, Object>> cands = new ArrayList<>();
        int rank = 1;
        for (ScoredCandidate s : ranked) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rank", rank++);
            m.put("ngoId", s.candidate().ngoId());
            m.put("organisation", s.candidate().orgName());
            m.put("needId", s.candidate().needId());
            m.put("needsQuantity", s.candidate().remainingQuantity());
            m.put("total", s.total());
            m.put("explanation", s.explanation());
            cands.add(m);
        }
        root.put("candidates", cands);
        root.put("decision", result.found()
                ? result.allocation().type() + " for " + result.allocation().placed() + " items to "
                + result.allocation().shares().stream().map(x -> x.candidate().candidate().orgName() + " (" + x.quantity() + ")").toList()
                : "NO MATCH: " + result.noMatchReason());
        try {
            return JSON.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // =====================================================================================================
    //  3. FINISHING AND CANCELLING
    // =====================================================================================================

    /** Ends a case. The donation row lock must be held. */
    void finish(Donation d, RecoveryCase c, CaseStatus status, String note, Long actor, LocalDateTime now) {
        recovery.updateStatus(c.id(), status, now);
        events.appendOnce(d.getId(), c.triggerRequestId(), null, EventType.RECOVERY_RESOLVED, actor, c.status().name(), status.name(),
                null, Map.of("caseId", c.id(), "note", note), "RECOVERY_RESOLVED:CASE:" + c.id());
        statusService.sync(d.getId(), actor);
    }

    /** Closes every unfinished case of a donation (used when the donor withdraws). Caller holds the lock. */
    public void closeUnfinished(Donation d, String note, long actorUserId) {
        LocalDateTime now = LocalDateTime.now(clock);
        for (RecoveryCase c : recovery.findByDonation(d.getId())) {
            if (!c.status().isFinished()) {
                recovery.updateStatus(c.id(), CaseStatus.CLOSED, now);
                events.appendOnce(d.getId(), c.triggerRequestId(), null, EventType.RECOVERY_RESOLVED, actorUserId,
                        c.status().name(), CaseStatus.CLOSED.name(), null, Map.of("caseId", c.id(), "note", note),
                        "RECOVERY_RESOLVED:CASE:" + c.id());
            }
        }
    }

    /**
     * Cancels a proposal that cannot go ahead (an organisation said no or let it expire, or the donor said no).
     * Releases every still-PENDING offer, cancels the plan and puts the case back to OPEN. Lock held by the caller.
     */
    void cancelProposal(Donation d, PickupPlan plan, String reason, Long actorUserId, LocalDateTime now) {
        for (DonationRequest r : requests.findByPlan(plan.getId())) {
            if (r.getStatus() == RequestStatus.PENDING) {
                r.cancel(now, reason);
                requests.save(r);
                events.appendOnce(d.getId(), r.getId(), plan.getId(), EventType.REQUEST_CANCELLED, actorUserId,
                        RequestStatus.PENDING.name(), RequestStatus.CANCELLED.name(), r.getQuantity(), Map.of("reason", reason),
                        "REQUEST_CANCELLED:REQ:" + r.getId());
                events.appendOnce(d.getId(), r.getId(), plan.getId(), EventType.RESERVATION_RELEASED, actorUserId, null, null,
                        r.getQuantity(), Map.of("reason", reason), "RESERVATION_RELEASED:REQ:" + r.getId());
                users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, d.getId(), "RECOVERY_OFFER_CANCELLED",
                        "Offer withdrawn", "The offer for " + d.getItemName() + " is no longer available (" + reason + ")."));
            }
        }
        if (plan.getStatus() == PlanStatus.PROPOSED) {
            plan.cancel(now, reason);
            plans.save(plan);
            events.appendOnce(d.getId(), null, plan.getId(), EventType.PLAN_CANCELLED, actorUserId, PlanStatus.PROPOSED.name(),
                    PlanStatus.CANCELLED.name(), null, Map.of("reason", reason), "PLAN_CANCELLED:PLAN:" + plan.getId());
        }
        recovery.findCaseByProposedPlan(plan.getId()).filter(c -> c.status() == CaseStatus.PLAN_PROPOSED)
                .ifPresent(c -> recovery.updateStatus(c.id(), CaseStatus.OPEN, null));
        statusService.sync(d.getId(), actorUserId);
    }

    // =====================================================================================================
    //  4. BACKGROUND WORK  (scheduler and the admin "run now" button)
    // =====================================================================================================

    /**
     * One pass: expire old requests, fail overdue plans, drop dead proposals, retry open cases. Safe to run any
     * number of times; each item is its own transaction, so one problem never blocks the others.
     */
    public SweepResult sweep(boolean force) {
        int expired = requestService.expireDue();
        int failed = 0;
        for (long planId : plans.findOverdueApprovedIds(LocalDateTime.now(clock))) {
            try {
                if (Boolean.TRUE.equals(tx.run(() -> failOverduePlan(planId)))) {
                    failed++;
                }
            } catch (RuntimeException e) {
                LOG.error("Could not fail overdue plan {}", planId, e);
            }
        }
        int cancelled = 0;
        for (long planId : recovery.findProposedPlanIds()) {
            try {
                if (Boolean.TRUE.equals(tx.run(() -> reconcileProposal(planId)))) {
                    cancelled++;
                }
            } catch (RuntimeException e) {
                LOG.error("Could not reconcile proposal {}", planId, e);
            }
        }
        int attempts = 0;
        for (RecoveryCase open : recovery.findByStatus(CaseStatus.OPEN)) {
            try {
                Boolean ran = tx.run(() -> retryIfDue(open.id(), force));
                if (Boolean.TRUE.equals(ran)) {
                    attempts++;
                }
            } catch (RuntimeException e) {
                LOG.error("Could not retry recovery case {}", open.id(), e);
            }
        }
        return new SweepResult(expired, failed, cancelled, attempts);
    }

    private boolean failOverduePlan(long planId) {
        PickupPlan plan = plans.findById(planId).orElseThrow();
        Donation d = donations.lockById(plan.getDonationId()).orElseThrow();
        plan = plans.findById(planId).orElseThrow();
        LocalDateTime now = LocalDateTime.now(clock);
        if (!plan.isCollectionOverdue(now)) {
            return false;
        }
        List<DonationRequest> accepted = requests.findByPlan(planId).stream()
                .filter(r -> r.getStatus() == RequestStatus.ACCEPTED).toList();
        for (DonationRequest r : accepted) {
            failRequest(d, r, "Not collected before the deadline", null, now);
        }
        if (accepted.isEmpty()) {
            plan.fail(now, "Not collected before the deadline");
            plans.save(plan);
        }
        return true;
    }

    private boolean reconcileProposal(long planId) {
        PickupPlan plan = plans.findById(planId).orElseThrow();
        Donation d = donations.lockById(plan.getDonationId()).orElseThrow();
        plan = plans.findById(planId).orElseThrow();
        if (plan.getStatus() != PlanStatus.PROPOSED) {
            return false;
        }
        boolean dead = requests.findByPlan(planId).stream().anyMatch(r -> r.getStatus() != RequestStatus.PENDING);
        if (!dead) {
            return false;
        }
        cancelProposal(d, plan, "Another organisation in the proposal is no longer available", null, LocalDateTime.now(clock));
        return true;
    }

    private boolean retryIfDue(long caseId, boolean force) {
        RecoveryCase c = recovery.findCase(caseId).orElseThrow();
        Donation d = donations.lockById(c.donationId()).orElseThrow();
        c = recovery.findCase(caseId).orElseThrow();
        LocalDateTime now = LocalDateTime.now(clock);
        if (c.status() != CaseStatus.OPEN) {
            return false;
        }
        Optional<LocalDateTime> last = recovery.lastAttemptTime(caseId);
        boolean due = force || last.isEmpty() || Duration.between(last.get(), now).toMinutes() >= recheckMinutes;
        if (!due) {
            return false;
        }
        attemptLocked(d, c, force ? RecoveryTrigger.ADMIN_MANUAL : RecoveryTrigger.SCHEDULED_RECHECK, now);
        return true;
    }

    /** A new need was posted: every open case of that category gets a fresh attempt straight away. */
    public int onNewNeed(int categoryId) {
        int proposed = 0;
        for (RecoveryCase c : recovery.findOpenByCategory(categoryId)) {
            try {
                if (attempt(c.id(), RecoveryTrigger.NEW_NEED_POSTED)) {
                    proposed++;
                }
            } catch (RuntimeException e) {
                LOG.error("Could not re-match case {} after a new need", c.id(), e);
            }
        }
        return proposed;
    }

    // =====================================================================================================
    //  5. READING
    // =====================================================================================================

    public record CaseView(RecoveryCase recoveryCase, List<RecoveryRepository.AttemptRow> attempts) {
    }

    /** Cases of one donation with every attempt (donor of that donation, or an administrator). */
    public List<CaseView> casesForDonation(AuthUser user, long donationId) {
        Donation d = donations.findById(donationId).orElseThrow(() -> BusinessException.notFound("Donation not found"));
        if (user.role() != Role.ADMIN && !(user.role() == Role.DONOR && d.isOwnedBy(user.userId()))) {
            throw BusinessException.notFound("Donation not found");
        }
        return recovery.findByDonation(donationId).stream().map(c -> new CaseView(c, recovery.findAttempts(c.id()))).toList();
    }

    public List<CaseView> unfinishedCases() {
        return recovery.findUnfinished().stream().map(c -> new CaseView(c, recovery.findAttempts(c.id()))).toList();
    }
}

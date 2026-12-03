package com.loopback.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.model.CaseStatus;
import com.loopback.model.Donation;
import com.loopback.model.DonationRequest;
import com.loopback.model.EventType;
import com.loopback.model.PickupPlan;
import com.loopback.model.PlanStatus;
import com.loopback.model.PlanType;
import com.loopback.model.RecoveryCase;
import com.loopback.model.RequestOrigin;
import com.loopback.model.RequestStatus;
import com.loopback.model.DonationSlot;
import com.loopback.model.RecoveryTrigger;
import com.loopback.repository.DonationRepository;
import com.loopback.repository.EventRepository;
import com.loopback.repository.PlanRepository;
import com.loopback.repository.RecoveryRepository;
import com.loopback.repository.RequestRepository;
import com.loopback.repository.UserRepository;
import com.loopback.security.AuthUser;

/**
 * The answers to a recovery proposal. A proposal is a PROPOSED plan whose requests are PENDING:
 *   1. each organisation agrees (or declines) its own offer;
 *   2. only when ALL have agreed can the donor approve; nothing about the donor's pickup changes before that.
 * Approving turns the requests into ACCEPTED and the plan into APPROVED, exactly like a normal plan.
 * A refusal by anybody cancels the whole proposal, releases the quantity and puts the case back to OPEN.
 */
@Service
public class ProposalService {

    private final DonationRepository donations;
    private final RequestRepository requests;
    private final PlanRepository plans;
    private final RecoveryRepository recovery;
    private final EventRepository events;
    private final UserRepository users;
    private final DonationStatusService statusService;
    private final NotificationService notifications;
    private final RecoveryEngine engine;
    private final TxRunner tx;
    private final Clock clock;

    public ProposalService(DonationRepository donations, RequestRepository requests, PlanRepository plans,
                           RecoveryRepository recovery, EventRepository events, UserRepository users,
                           DonationStatusService statusService, NotificationService notifications,
                           RecoveryEngine engine, TxRunner tx, Clock clock) {
        this.donations = donations;
        this.requests = requests;
        this.plans = plans;
        this.recovery = recovery;
        this.events = events;
        this.users = users;
        this.statusService = statusService;
        this.notifications = notifications;
        this.engine = engine;
        this.tx = tx;
        this.clock = clock;
    }

    /** The organisation agrees to the offer. Repeating it changes nothing. */
    public void ngoAgree(AuthUser ngo, long requestId) {
        tx.runVoid(() -> {
            Donation d = lockDonationOfRequest(requestId);
            DonationRequest r = ownRecoveryRequest(ngo, requestId);
            if (r.getNgoAgreedAt() != null) {
                return;
            }
            if (r.getStatus() != RequestStatus.PENDING || !r.getExpiresAt().isAfter(LocalDateTime.now(clock))) {
                throw BusinessException.conflict("ILLEGAL_STATE", "This offer is no longer open.");
            }
            r.agreeByNgo(LocalDateTime.now(clock));
            requests.save(r);
            events.appendOnce(d.getId(), r.getId(), r.getPlanId(), EventType.REQUEST_CREATED, ngo.userId(), null,
                    RequestStatus.PENDING.name(), r.getQuantity(), Map.of("ngoAgreed", true), "NGO_AGREED:REQ:" + r.getId());
            notifications.notifyUser(d.getDonorId(), d.getId(), "RECOVERY_NGO_AGREED", "An organisation agreed",
                    ngo.fullName() + " agreed to take " + r.getQuantity() + " of " + d.getItemName() + ".");
        });
    }

    /** The organisation turns the offer down: the whole proposal is cancelled and matching starts again. */
    public void ngoDecline(AuthUser ngo, long requestId, String reason) {
        long caseId = tx.run(() -> {
            Donation d = lockDonationOfRequest(requestId);
            DonationRequest r = ownRecoveryRequest(ngo, requestId);
            if (r.getStatus() != RequestStatus.PENDING) {
                throw BusinessException.conflict("ILLEGAL_STATE", "This offer is already closed.");
            }
            LocalDateTime now = LocalDateTime.now(clock);
            String why = reason == null || reason.isBlank() ? "Declined by the organisation" : reason.trim();
            r.reject(now, why);
            requests.save(r);
            events.appendOnce(d.getId(), r.getId(), r.getPlanId(), EventType.REQUEST_REJECTED, ngo.userId(),
                    RequestStatus.PENDING.name(), RequestStatus.REJECTED.name(), r.getQuantity(), Map.of("reason", why),
                    "REQUEST_REJECTED:REQ:" + r.getId());
            events.appendOnce(d.getId(), r.getId(), r.getPlanId(), EventType.RESERVATION_RELEASED, ngo.userId(), null, null,
                    r.getQuantity(), Map.of("reason", why), "RESERVATION_RELEASED:REQ:" + r.getId());
            PickupPlan plan = plans.findById(r.getPlanId()).orElseThrow();
            engine.cancelProposal(d, plan, "An organisation declined the offer", ngo.userId(), now);
            return recovery.findCaseByProposedPlan(plan.getId()).map(RecoveryCase::id).orElse(0L);
        });
        if (caseId != 0L) {
            engine.attempt(caseId, RecoveryTrigger.SCHEDULED_RECHECK);
        }
    }

    /** The donor approves the proposal. Needs every organisation to have agreed. Repeating it changes nothing. */
    public void donorApprove(AuthUser donor, long planId) {
        tx.runVoid(() -> {
            PickupPlan plan = plans.findById(planId).orElseThrow(() -> BusinessException.notFound("Plan not found"));
            Donation d = donations.lockById(plan.getDonationId()).orElseThrow();
            if (!d.isOwnedBy(donor.userId())) {
                throw BusinessException.notFound("Plan not found");
            }
            plan = plans.findById(planId).orElseThrow();
            RecoveryCase c = recovery.findCaseByProposedPlan(planId)
                    .orElseThrow(() -> BusinessException.notFound("Plan not found"));
            if (plan.getStatus() == PlanStatus.APPROVED || plan.getStatus() == PlanStatus.COLLECTED
                    || plan.getStatus() == PlanStatus.COMPLETED) {
                return; // already approved: safe to repeat
            }
            if (plan.getStatus() != PlanStatus.PROPOSED) {
                throw BusinessException.conflict("ILLEGAL_STATE", "This proposal is no longer open.");
            }
            LocalDateTime now = LocalDateTime.now(clock);
            List<DonationRequest> reqs = requests.findByPlan(planId);
            for (DonationRequest r : reqs) {
                if (r.getStatus() != RequestStatus.PENDING) {
                    throw BusinessException.conflict("ILLEGAL_STATE", "One of the offers is no longer open.");
                }
                if (r.getNgoAgreedAt() == null) {
                    throw BusinessException.conflict("NGO_NOT_AGREED", "Not every organisation has agreed yet.");
                }
                if (!r.getExpiresAt().isAfter(now)) {
                    throw BusinessException.conflict("REQUEST_EXPIRED", "An offer has expired.");
                }
            }
            if (plan.getSlotId() != null) {
                DonationSlot slot = donations.findSlot(d.getId(), plan.getSlotId()).orElseThrow();
                if (!slot.end().isAfter(now)) {
                    throw BusinessException.conflict("SLOT_PAST", "The pickup time has passed. Decline this plan and add a new pickup time.");
                }
            }
            int total = reqs.stream().mapToInt(DonationRequest::getQuantity).sum();
            for (DonationRequest r : reqs) {
                r.accept(now, planId);
                requests.save(r);
                events.append(d.getId(), r.getId(), planId, EventType.REQUEST_ACCEPTED, donor.userId(), RequestStatus.PENDING.name(),
                        RequestStatus.ACCEPTED.name(), r.getQuantity(), Map.of("origin", RequestOrigin.RECOVERY_PROPOSAL.name()),
                        "REQUEST_ACCEPTED:REQ:" + r.getId());
            }
            plan.approve(now);
            plans.save(plan);
            events.append(d.getId(), null, planId, EventType.PLAN_APPROVED, donor.userId(), PlanStatus.PROPOSED.name(),
                    PlanStatus.APPROVED.name(), total, null, "PLAN_APPROVED:PLAN:" + planId);
            if (plan.getType() == PlanType.LEFTOVER_REDISTRIBUTION) {
                // A volunteer already holds these items, so they count as collected from this moment.
                plan.markCollected(now, total);
                plans.save(plan);
            }
            engine.finish(d, c, CaseStatus.RESOLVED, "donor approved the proposed plan", donor.userId(), now);
            for (DonationRequest r : reqs) {
                users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, d.getId(), "REQUEST_ACCEPTED",
                        "Offer confirmed", "The donor approved the plan for " + d.getItemName() + "."));
            }
        });
    }

    /** The donor refuses the proposal. Nothing about their donation changes; the offered organisations are not re-offered. */
    public void donorDecline(AuthUser donor, long planId, String reason) {
        tx.runVoid(() -> {
            PickupPlan plan = plans.findById(planId).orElseThrow(() -> BusinessException.notFound("Plan not found"));
            Donation d = donations.lockById(plan.getDonationId()).orElseThrow();
            if (!d.isOwnedBy(donor.userId())) {
                throw BusinessException.notFound("Plan not found");
            }
            plan = plans.findById(planId).orElseThrow();
            recovery.findCaseByProposedPlan(planId).orElseThrow(() -> BusinessException.notFound("Plan not found"));
            if (plan.getStatus() == PlanStatus.CANCELLED) {
                return; // already declined
            }
            if (plan.getStatus() != PlanStatus.PROPOSED) {
                throw BusinessException.conflict("ILLEGAL_STATE", "This proposal is no longer open.");
            }
            LocalDateTime now = LocalDateTime.now(clock);
            String why = reason == null || reason.isBlank() ? "Declined by the donor" : reason.trim();
            for (DonationRequest r : requests.findByPlan(planId)) {
                if (r.getStatus() == RequestStatus.PENDING) {
                    r.reject(now, why);
                    requests.save(r);
                    events.appendOnce(d.getId(), r.getId(), planId, EventType.REQUEST_REJECTED, donor.userId(),
                            RequestStatus.PENDING.name(), RequestStatus.REJECTED.name(), r.getQuantity(), Map.of("reason", why),
                            "REQUEST_REJECTED:REQ:" + r.getId());
                    events.appendOnce(d.getId(), r.getId(), planId, EventType.RESERVATION_RELEASED, donor.userId(), null, null,
                            r.getQuantity(), Map.of("reason", why), "RESERVATION_RELEASED:REQ:" + r.getId());
                }
            }
            engine.cancelProposal(d, plan, why, donor.userId(), now);
        });
    }

    /** Proposals waiting for this organisation's answer. */
    public List<RequestRepository.RequestRow> offersForNgo(AuthUser ngo) {
        return requests.findRowsByNgo(ngo.ngoId()).stream()
                .filter(r -> r.status().equals("PENDING") && "RECOVERY_PROPOSAL".equals(r.origin())).toList();
    }

    private Donation lockDonationOfRequest(long requestId) {
        long donationId = requests.findById(requestId).orElseThrow(() -> BusinessException.notFound("Request not found"))
                .getDonationId();
        return donations.lockById(donationId).orElseThrow();
    }

    private DonationRequest ownRecoveryRequest(AuthUser ngo, long requestId) {
        DonationRequest r = requests.findById(requestId).orElseThrow(() -> BusinessException.notFound("Request not found"));
        if (!r.belongsToNgo(ngo.ngoId()) || r.getOrigin() != RequestOrigin.RECOVERY_PROPOSAL) {
            throw BusinessException.notFound("Request not found");
        }
        return r;
    }
}

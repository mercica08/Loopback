package com.loopback.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.model.Donation;
import com.loopback.model.DonationRequest;
import com.loopback.model.DonationSlot;
import com.loopback.model.EventType;
import com.loopback.model.PickupPlan;
import com.loopback.model.PickupSource;
import com.loopback.model.PlanStatus;
import com.loopback.model.PlanType;
import com.loopback.model.RequestStatus;
import com.loopback.model.Role;
import com.loopback.model.User;
import com.loopback.model.Volunteer;
import com.loopback.repository.DonationRepository;
import com.loopback.repository.EventRepository;
import com.loopback.repository.PlanRepository;
import com.loopback.repository.PlanRepository.Assignment;
import com.loopback.repository.PlanRepository.PlanRow;
import com.loopback.repository.RequestRepository;
import com.loopback.repository.UserRepository;
import com.loopback.security.AuthUser;
import com.loopback.web.dto.AcceptRequestsInput;

/**
 * Pickup plans: the donor accepts requests (creating plans), volunteers claim and collect.
 *
 * Plan types created here:
 *   DIRECT                 : one plan per accepted request; the NGO collects from the donor.
 *   VOLUNTEER_CONSOLIDATED : one plan for several accepted requests; a volunteer collects once and delivers to each NGO.
 */
@Service
public class PlanService {

    private final DonationRepository donations;
    private final RequestRepository requests;
    private final PlanRepository plans;
    private final EventRepository events;
    private final UserRepository users;
    private final DonationStatusService statusService;
    private final NotificationService notifications;
    private final TxRunner tx;
    private final Clock clock;
    private final long graceHours;

    public PlanService(DonationRepository donations, RequestRepository requests, PlanRepository plans,
                       EventRepository events, UserRepository users, DonationStatusService statusService,
                       NotificationService notifications, TxRunner tx, Clock clock,
                       @Value("${loopback.plan.collection-grace-hours:24}") long graceHours) {
        this.donations = donations;
        this.requests = requests;
        this.plans = plans;
        this.events = events;
        this.users = users;
        this.statusService = statusService;
        this.notifications = notifications;
        this.tx = tx;
        this.clock = clock;
        this.graceHours = graceHours;
    }

    // ---- donor accepts --------------------------------------------------------------------------------------

    /** Accepts the chosen PENDING requests and creates (and approves) the plan(s). Returns the new plan ids. */
    public List<Long> acceptRequests(AuthUser donor, long donationId, AcceptRequestsInput in) {
        if (in.requestIds() == null || in.requestIds().isEmpty() || new HashSet<>(in.requestIds()).size() != in.requestIds().size()) {
            throw BusinessException.badRequest("INVALID_REQUESTS", "Choose at least one request (each only once)");
        }
        if (in.slotId() == null) {
            throw BusinessException.badRequest("SLOT_REQUIRED", "Choose one of your pickup times");
        }
        boolean consolidate = Boolean.TRUE.equals(in.consolidate());
        return tx.run(() -> {
            LocalDateTime now = LocalDateTime.now(clock);
            Donation d = donations.lockById(donationId).orElseThrow(() -> BusinessException.notFound("Donation not found"));
            if (!d.isOwnedBy(donor.userId())) {
                throw BusinessException.notFound("Donation not found");
            }
            DonationSlot slot = donations.findSlot(donationId, in.slotId())
                    .orElseThrow(() -> BusinessException.badRequest("INVALID_SLOT", "That pickup time does not belong to this donation"));
            if (!slot.end().isAfter(now)) {
                throw BusinessException.conflict("SLOT_PAST", "That pickup time has already passed. Choose another.");
            }
            List<DonationRequest> chosen = new ArrayList<>();
            for (long rid : in.requestIds()) {
                DonationRequest r = requests.findById(rid).filter(x -> x.getDonationId() == donationId)
                        .orElseThrow(() -> BusinessException.notFound("Request " + rid + " not found for this donation"));
                if (r.getStatus() != RequestStatus.PENDING) {
                    throw BusinessException.conflict("ILLEGAL_STATE", "Request " + rid + " is no longer pending.");
                }
                if (r.getNgoAgreedAt() == null) {
                    throw BusinessException.conflict("NGO_NOT_AGREED", "The organisation has not agreed to request " + rid + " yet.");
                }
                if (!r.getExpiresAt().isAfter(now)) {
                    throw BusinessException.conflict("REQUEST_EXPIRED", "Request " + rid + " has expired.");
                }
                chosen.add(r);
            }
            LocalDateTime deadline = slot.end().plusHours(graceHours);
            List<Long> planIds = new ArrayList<>();
            if (consolidate) {
                planIds.add(createAndApprove(d, PlanType.VOLUNTEER_CONSOLIDATED, slot, deadline, chosen, donor.userId(), now));
            } else {
                for (DonationRequest r : chosen) {
                    planIds.add(createAndApprove(d, PlanType.DIRECT, slot, deadline, List.of(r), donor.userId(), now));
                }
            }
            statusService.sync(donationId, donor.userId());
            return planIds;
        });
    }

    private long createAndApprove(Donation d, PlanType type, DonationSlot slot, LocalDateTime deadline,
                                  List<DonationRequest> reqs, long actor, LocalDateTime now) {
        long planId = plans.insert(d.getId(), type, PickupSource.DONOR, slot.id(), deadline, now);
        int total = reqs.stream().mapToInt(DonationRequest::getQuantity).sum();
        events.append(d.getId(), null, planId, EventType.PLAN_PROPOSED, actor, null, PlanStatus.PROPOSED.name(), total,
                Map.of("type", type.name(), "requests", reqs.size()), null);
        for (DonationRequest r : reqs) {
            r.accept(now, planId);
            requests.save(r);
            events.append(d.getId(), r.getId(), planId, EventType.REQUEST_ACCEPTED, actor, RequestStatus.PENDING.name(),
                    RequestStatus.ACCEPTED.name(), r.getQuantity(), null, "REQUEST_ACCEPTED:REQ:" + r.getId());
        }
        PickupPlan plan = plans.findById(planId).orElseThrow();
        plan.approve(now);
        plans.save(plan);
        events.append(d.getId(), null, planId, EventType.PLAN_APPROVED, actor, PlanStatus.PROPOSED.name(),
                PlanStatus.APPROVED.name(), total, null, "PLAN_APPROVED:PLAN:" + planId);
        for (DonationRequest r : reqs) {
            users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, d.getId(), "REQUEST_ACCEPTED",
                    "Request accepted", "Your request for " + d.getItemName() + " was accepted. Pickup window starts "
                            + slot.start() + (type.needsVolunteer() ? ", a volunteer will collect and deliver it." : ".")));
        }
        return planId;
    }

    // ---- volunteers -----------------------------------------------------------------------------------------

    public List<PlanRow> openPlans() {
        return plans.findOpenVolunteerPlans();
    }

    public List<PlanRow> myTasks(AuthUser volunteer) {
        return plans.findRowsForVolunteer(volunteer.volunteerId());
    }

    /** A volunteer takes an unclaimed plan. */
    public void claim(AuthUser volunteer, long planId) {
        tx.runVoid(() -> {
            PickupPlan plan = lockPlan(planId);
            Volunteer v = loadVolunteer(volunteer.volunteerId());
            assign(plan, v, volunteer.userId(), false);
        });
    }

    /** An administrator assigns (or replaces) the volunteer of a plan. */
    public void adminAssign(AuthUser admin, long planId, Long volunteerId) {
        if (volunteerId == null) {
            throw BusinessException.badRequest("VOLUNTEER_REQUIRED", "Choose a volunteer");
        }
        tx.runVoid(() -> {
            PickupPlan plan = lockPlan(planId);
            assign(plan, loadVolunteer(volunteerId), admin.userId(), true);
        });
    }

    private void assign(PickupPlan plan, Volunteer v, long actorUserId, boolean allowReplace) {
        if (!plan.getType().needsVolunteer()) {
            throw BusinessException.conflict("PLAN_NEEDS_VOLUNTEER_TYPE", "This plan is collected directly by the organisation.");
        }
        // A LEFTOVER plan is "collected" from the start (the items are already in a volunteer's hands).
        boolean leftoverWaiting = plan.getType() == PlanType.LEFTOVER_REDISTRIBUTION && plan.getStatus() == PlanStatus.COLLECTED;
        if (!leftoverWaiting && (plan.getStatus() != PlanStatus.APPROVED || plan.getCollectedAt() != null)) {
            throw BusinessException.conflict("ILLEGAL_STATE", "This plan is not waiting for a volunteer.");
        }
        if (!v.isActive()) {
            throw BusinessException.forbidden("ACCOUNT_NOT_APPROVED", "That volunteer account is not active.");
        }
        int total = plans.findRowsByDonation(plan.getDonationId()).stream().filter(p -> p.planId() == plan.getId())
                .mapToInt(PlanRow::totalRequested).findFirst().orElse(0);
        if (!v.canCarry(total)) {
            throw BusinessException.conflict("TOO_MUCH_TO_CARRY",
                    "This pickup is " + total + " items but the volunteer can carry " + v.getCapacityItems() + ".");
        }
        if (plans.volunteerLoad(v.getVolunteerId()) + total > v.getCapacityItems()) {
            throw BusinessException.conflict("TOO_MUCH_TO_CARRY", "The volunteer is already carrying items and has no room for this pickup.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Assignment current = plans.findActiveAssignment(plan.getId()).orElse(null);
        if (current != null) {
            if (!allowReplace) {
                throw BusinessException.conflict("ALREADY_ASSIGNED", "Another volunteer already took this pickup.");
            }
            plans.markAssignmentEnded(current.assignmentId(), "REASSIGNED", now);
        }
        plans.insertAssignment(plan.getId(), v.getVolunteerId(), now);
        Donation d = donations.findById(plan.getDonationId()).orElseThrow();
        events.append(d.getId(), null, plan.getId(), EventType.VOLUNTEER_ASSIGNED, actorUserId, null, null, total,
                Map.of("volunteerId", v.getVolunteerId(), "volunteer", v.getFullName()), null);
        statusService.sync(d.getId(), actorUserId);
        notifications.notifyUser(d.getDonorId(), d.getId(), "VOLUNTEER_ASSIGNED", "Volunteer assigned",
                v.getFullName() + " will collect your " + d.getItemName() + ".");
        for (DonationRequest r : requests.findByPlan(plan.getId())) {
            users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, d.getId(), "VOLUNTEER_ASSIGNED",
                    "Volunteer assigned", v.getFullName() + " will collect " + d.getItemName() + " and deliver it to you."));
        }
    }

    /** The volunteer gives the task back before collecting anything. The plan becomes claimable again. */
    public void release(AuthUser volunteer, long planId) {
        tx.runVoid(() -> {
            PickupPlan plan = lockPlan(planId);
            Assignment a = plans.findActiveAssignment(planId)
                    .filter(x -> x.volunteerId() == volunteer.volunteerId())
                    .orElseThrow(() -> BusinessException.notFound("Task not found"));
            if (plan.getCollectedAt() != null) {
                throw BusinessException.conflict("ILLEGAL_STATE", "You already collected these items and cannot give the task back.");
            }
            plans.markAssignmentEnded(a.assignmentId(), "CANCELLED", LocalDateTime.now(clock));
            Donation d = donations.findById(plan.getDonationId()).orElseThrow();
            events.append(d.getId(), null, planId, EventType.VOLUNTEER_ASSIGNED, volunteer.userId(), null, null, null,
                    Map.of("released", true, "volunteer", volunteer.fullName()), null);
            statusService.sync(d.getId(), volunteer.userId());
            notifications.notifyUser(d.getDonorId(), d.getId(), "VOLUNTEER_RELEASED", "Volunteer dropped out",
                    "The volunteer for " + d.getItemName() + " can no longer collect it. We are looking for another one.");
            notifications.notifyAdmins("VOLUNTEER_RELEASED", "Pickup needs a volunteer",
                    "Plan " + planId + " for " + d.getItemName() + " has no volunteer again.");
        });
    }

    /** The volunteer reports that the items were collected from the donor. */
    public void pickup(AuthUser volunteer, long planId, Integer quantity) {
        tx.runVoid(() -> {
            PickupPlan plan = lockPlan(planId);
            plans.findActiveAssignment(planId).filter(x -> x.volunteerId() == volunteer.volunteerId())
                    .orElseThrow(() -> BusinessException.notFound("Task not found"));
            if (plan.getType() != PlanType.VOLUNTEER_CONSOLIDATED || plan.getStatus() != PlanStatus.APPROVED) {
                throw BusinessException.conflict("ILLEGAL_STATE", "This task cannot be marked as collected.");
            }
            int agreed = requests.findByPlan(planId).stream().filter(r -> r.getStatus() == RequestStatus.ACCEPTED)
                    .mapToInt(DonationRequest::getQuantity).sum();
            if (quantity == null || quantity < 1 || quantity > agreed) {
                throw BusinessException.badRequest("INVALID_QUANTITY", "Enter how many items you collected (1 to " + agreed + ")");
            }
            LocalDateTime now = LocalDateTime.now(clock);
            plan.markCollected(now, quantity);
            plans.save(plan);
            Assignment a = plans.findActiveAssignment(planId).orElseThrow();
            plans.markAssignmentStarted(a.assignmentId(), now);
            Donation d = donations.findById(plan.getDonationId()).orElseThrow();
            events.append(d.getId(), null, planId, EventType.PICKUP_CONFIRMED_BY_VOLUNTEER, volunteer.userId(),
                    PlanStatus.APPROVED.name(), PlanStatus.COLLECTED.name(), quantity, null, "PICKUP_VOL:PLAN:" + planId);
            statusService.sync(d.getId(), volunteer.userId());
            notifications.notifyUser(d.getDonorId(), d.getId(), "PICKUP_REPORTED", "Please confirm the pickup",
                    volunteer.fullName() + " reports collecting " + quantity + " items of " + d.getItemName() + ".");
        });
    }

    /** The donor confirms what the volunteer reported (a second pair of eyes; safe to repeat). */
    public void donorConfirmPickup(AuthUser donor, long planId) {
        tx.runVoid(() -> {
            PickupPlan plan = lockPlan(planId);
            Donation d = donations.findById(plan.getDonationId()).orElseThrow();
            if (!d.isOwnedBy(donor.userId())) {
                throw BusinessException.notFound("Plan not found");
            }
            if (plan.getDonorConfirmedAt() != null) {
                return;
            }
            if (plan.getCollectedAt() == null) {
                throw BusinessException.conflict("ILLEGAL_STATE", "Nothing has been collected yet.");
            }
            plan.confirmByDonor(LocalDateTime.now(clock));
            plans.save(plan);
            events.append(d.getId(), null, planId, EventType.PICKUP_CONFIRMED_BY_DONOR, donor.userId(), null, null,
                    plan.getCollectedQty(), null, "PICKUP_DONOR:PLAN:" + planId);
        });
    }

    // ---- reading --------------------------------------------------------------------------------------------

    /** A plan page. The pickup address is shown only to the donor, an admin or the assigned volunteer. */
    public PlanRow detail(AuthUser user, long planId) {
        PickupPlan plan = plans.findById(planId).orElseThrow(() -> BusinessException.notFound("Plan not found"));
        Donation d = donations.findById(plan.getDonationId()).orElseThrow();
        boolean privileged = user.role() == Role.ADMIN || (user.role() == Role.DONOR && d.isOwnedBy(user.userId()))
                || (user.role() == Role.VOLUNTEER && plans.findActiveAssignment(planId)
                        .filter(a -> a.volunteerId() == user.volunteerId()).isPresent());
        boolean ngoInvolved = user.role() == Role.NGO
                && requests.findByPlan(planId).stream().anyMatch(r -> r.belongsToNgo(user.ngoId()));
        if (!privileged && !ngoInvolved) {
            throw BusinessException.notFound("Plan not found");
        }
        return plans.findRow(planId, privileged || ngoInvolved).orElseThrow();
    }

    /** The requests (organisation, quantity, status) inside one plan, for the people involved in it. */
    public List<com.loopback.repository.RequestRepository.RequestRow> requestsOf(AuthUser user, long planId) {
        PickupPlan plan = plans.findById(planId).orElseThrow(() -> BusinessException.notFound("Plan not found"));
        Donation d = donations.findById(plan.getDonationId()).orElseThrow();
        boolean allowed = user.role() == Role.ADMIN || (user.role() == Role.DONOR && d.isOwnedBy(user.userId()))
                || (user.role() == Role.VOLUNTEER && plans.findActiveAssignment(planId)
                        .filter(a -> a.volunteerId() == user.volunteerId()).isPresent());
        List<com.loopback.repository.RequestRepository.RequestRow> rows = requests.findRowsByPlan(planId);
        if (user.role() == Role.NGO) {
            rows = rows.stream().filter(r -> r.ngoId() == user.ngoId()).toList();
            allowed = !rows.isEmpty();
        }
        if (!allowed) {
            throw BusinessException.notFound("Plan not found");
        }
        return rows;
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    /** Locks the donation that owns the plan (the same lock every stock change uses) and returns the plan. */
    private PickupPlan lockPlan(long planId) {
        PickupPlan p = plans.findById(planId).orElseThrow(() -> BusinessException.notFound("Plan not found"));
        donations.lockById(p.getDonationId()).orElseThrow();
        return plans.findById(planId).orElseThrow();
    }

    private Volunteer loadVolunteer(long volunteerId) {
        long userId = users.findUserIdOfVolunteer(volunteerId)
                .orElseThrow(() -> BusinessException.notFound("Volunteer not found"));
        User u = users.findById(userId).orElseThrow();
        if (!(u instanceof Volunteer v)) {
            throw BusinessException.notFound("Volunteer not found");
        }
        return v;
    }
}

package com.loopback.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.model.Donation;
import com.loopback.model.DonationRequest;
import com.loopback.model.DonationStatus;
import com.loopback.model.DistributionRecord;
import com.loopback.model.EventType;
import com.loopback.model.PickupPlan;
import com.loopback.model.PlanStatus;
import com.loopback.model.PlanType;
import com.loopback.model.RecordStatus;
import com.loopback.model.RequestStatus;
import com.loopback.repository.DeliveryRepository;
import com.loopback.repository.DeliveryRepository.DisputeRow;
import com.loopback.repository.DeliveryRepository.RecordRow;
import com.loopback.repository.DonationRepository;
import com.loopback.repository.EventRepository;
import com.loopback.repository.PlanRepository;
import com.loopback.repository.PlanRepository.Assignment;
import com.loopback.repository.RequestRepository;
import com.loopback.repository.UserRepository;
import com.loopback.security.AuthUser;

/**
 * The two-sided handover: someone hands items over (donor or volunteer), then the receiving NGO confirms how
 * many it really received. Equal numbers settle the delivery. Different numbers become a dispute that only an
 * administrator can resolve. Nothing counts as "delivered" until it is CONFIRMED.
 */
@Service
public class DeliveryService {

    private final DonationRepository donations;
    private final RequestRepository requests;
    private final PlanRepository plans;
    private final DeliveryRepository deliveries;
    private final EventRepository events;
    private final UserRepository users;
    private final DonationStatusService statusService;
    private final RecoveryEngine recoveryEngine;
    private final NotificationService notifications;
    private final TxRunner tx;
    private final Clock clock;

    public DeliveryService(DonationRepository donations, RequestRepository requests, PlanRepository plans,
                           DeliveryRepository deliveries, EventRepository events, UserRepository users,
                           DonationStatusService statusService, NotificationService notifications, TxRunner tx,
                           Clock clock, RecoveryEngine recoveryEngine) {
        this.recoveryEngine = recoveryEngine;
        this.donations = donations;
        this.requests = requests;
        this.plans = plans;
        this.deliveries = deliveries;
        this.events = events;
        this.users = users;
        this.statusService = statusService;
        this.notifications = notifications;
        this.tx = tx;
        this.clock = clock;
    }

    // ---- hand over ------------------------------------------------------------------------------------------

    /** DIRECT plan: the donor reports handing the items to the organisation. Returns the record id. */
    public long handoverDirect(AuthUser donor, long planId, Integer quantity) {
        return tx.run(() -> {
            PickupPlan plan = lockPlan(planId);
            Donation d = donations.findById(plan.getDonationId()).orElseThrow();
            if (!d.isOwnedBy(donor.userId())) {
                throw BusinessException.notFound("Plan not found");
            }
            if (plan.getType() != PlanType.DIRECT || plan.getStatus() != PlanStatus.APPROVED) {
                throw BusinessException.conflict("ILLEGAL_STATE", "This plan cannot be handed over directly.");
            }
            DonationRequest r = requests.findByPlan(planId).stream().filter(x -> x.getStatus() == RequestStatus.ACCEPTED)
                    .findFirst().orElseThrow(() -> BusinessException.conflict("ILLEGAL_STATE", "No accepted request in this plan."));
            requireQuantity(quantity, r.getQuantity());
            LocalDateTime now = LocalDateTime.now(clock);
            plan.markCollected(now, quantity);
            plan.confirmByDonor(now);
            plans.save(plan);
            long recordId = deliveries.insertRecord(r.getId(), donor.userId(), quantity, now);
            events.append(d.getId(), null, planId, EventType.PICKUP_CONFIRMED_BY_DONOR, donor.userId(),
                    PlanStatus.APPROVED.name(), PlanStatus.COLLECTED.name(), quantity, null, "PICKUP_DONOR:PLAN:" + planId);
            events.append(d.getId(), r.getId(), planId, EventType.DELIVERY_RECORDED, donor.userId(), null,
                    RecordStatus.AWAITING_NGO_CONFIRMATION.name(), quantity, null, "DELIVERY_RECORDED:REQ:" + r.getId());
            statusService.sync(d.getId(), donor.userId());
            users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, d.getId(), "CONFIRM_RECEIPT",
                    "Please confirm what you received", "The donor reports handing over " + quantity + " of " + d.getItemName() + "."));
            return recordId;
        });
    }

    /** Volunteer plan: the volunteer reports handing items to one organisation. Returns the record id. */
    public long handoverByVolunteer(AuthUser volunteer, long requestId, Integer quantity) {
        return tx.run(() -> {
            DonationRequest first = requests.findById(requestId).orElseThrow(() -> BusinessException.notFound("Request not found"));
            if (first.getPlanId() == null) {
                throw BusinessException.notFound("Request not found");
            }
            PickupPlan plan = lockPlan(first.getPlanId());
            DonationRequest r = requests.findById(requestId).orElseThrow();
            Assignment a = plans.findActiveAssignment(plan.getId()).filter(x -> x.volunteerId() == volunteer.volunteerId())
                    .orElseThrow(() -> BusinessException.notFound("Request not found"));
            if (plan.getStatus() != PlanStatus.COLLECTED || r.getStatus() != RequestStatus.ACCEPTED) {
                throw BusinessException.conflict("ILLEGAL_STATE", "Collect the items first, and only hand over accepted requests.");
            }
            if (deliveries.findByRequest(requestId).isPresent()) {
                throw BusinessException.conflict("ALREADY_RECORDED", "A handover for this request was already recorded.");
            }
            requireQuantity(quantity, r.getQuantity());
            int stillCarried = plan.getCollectedQty() - plans.sumHandedOver(plan.getId());
            if (quantity > stillCarried) {
                throw BusinessException.conflict("NOT_ENOUGH_CARRIED", "You only have " + stillCarried + " items left to hand over.");
            }
            Donation d = donations.findById(r.getDonationId()).orElseThrow();
            LocalDateTime now = LocalDateTime.now(clock);
            long recordId = deliveries.insertRecord(requestId, volunteer.userId(), quantity, now);
            events.append(d.getId(), requestId, plan.getId(), EventType.DELIVERY_RECORDED, volunteer.userId(), null,
                    RecordStatus.AWAITING_NGO_CONFIRMATION.name(), quantity, Map.of("assignmentId", a.assignmentId()),
                    "DELIVERY_RECORDED:REQ:" + requestId);
            users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, d.getId(), "CONFIRM_RECEIPT",
                    "Please confirm what you received", volunteer.fullName() + " reports handing over " + quantity + " of "
                            + d.getItemName() + "."));
            return recordId;
        });
    }

    // ---- NGO confirms ---------------------------------------------------------------------------------------

    public RecordStatus confirmReceipt(AuthUser ngo, long recordId, Integer receivedQuantity) {
        return tx.run(() -> {
            RecordRow row = deliveries.findRow(recordId).filter(x -> x.ngoId() == ngo.ngoId())
                    .orElseThrow(() -> BusinessException.notFound("Delivery not found"));
            Donation d = donations.lockById(row.donationId()).orElseThrow();
            DistributionRecord rec = deliveries.findById(recordId).orElseThrow();
            DonationRequest r = requests.findById(rec.getRequestId()).orElseThrow();
            if (!rec.isAwaitingConfirmation()) {
                throw BusinessException.conflict("ALREADY_ANSWERED", "You already answered this delivery.");
            }
            requireQuantity(receivedQuantity, r.getQuantity());
            LocalDateTime now = LocalDateTime.now(clock);
            RecordStatus result = rec.confirmReceipt(ngo.userId(), receivedQuantity, now);
            deliveries.save(rec);
            if (result == RecordStatus.CONFIRMED) {
                events.append(d.getId(), r.getId(), r.getPlanId(), EventType.DELIVERY_CONFIRMED, ngo.userId(), null,
                        RecordStatus.CONFIRMED.name(), receivedQuantity, null, "DELIVERY_CONFIRMED:REC:" + recordId);
                finalizeRequest(d, r, receivedQuantity, ngo.userId(), now);
            } else {
                deliveries.insertDispute(recordId, ngo.userId(), "Quantity received differs from quantity handed over",
                        rec.getHandedOverQty(), receivedQuantity);
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("handedOver", rec.getHandedOverQty());
                details.put("received", receivedQuantity);
                events.append(d.getId(), r.getId(), r.getPlanId(), EventType.DELIVERY_DISPUTED, ngo.userId(), null,
                        RecordStatus.DISPUTED.name(), receivedQuantity, details, "DELIVERY_DISPUTED:REC:" + recordId);
                notifications.notifyAdmins("DISPUTE_OPENED", "Delivery dispute",
                        "Handed over " + rec.getHandedOverQty() + " but received " + receivedQuantity + " for " + d.getItemName() + ".");
                notifications.notifyUser(d.getDonorId(), d.getId(), "DELIVERY_DISPUTED", "Delivery under review",
                        "The quantities for " + d.getItemName() + " do not match; an administrator will review them.");
            }
            return result;
        });
    }

    // ---- admin resolves -------------------------------------------------------------------------------------

    public void resolveDispute(AuthUser admin, long recordId, Integer finalQuantity, String note) {
        if (note != null && note.length() > 500) {
            throw BusinessException.badRequest("NOTE_TOO_LONG", "The note can have at most 500 characters");
        }
        tx.runVoid(() -> {
            RecordRow row = deliveries.findRow(recordId).orElseThrow(() -> BusinessException.notFound("Delivery not found"));
            Donation d = donations.lockById(row.donationId()).orElseThrow();
            DistributionRecord rec = deliveries.findById(recordId).orElseThrow();
            DonationRequest r = requests.findById(rec.getRequestId()).orElseThrow();
            if (rec.getStatus() != RecordStatus.DISPUTED) {
                throw BusinessException.conflict("ILLEGAL_STATE", "Only a disputed delivery can be resolved.");
            }
            requireQuantity(finalQuantity, r.getQuantity());
            LocalDateTime now = LocalDateTime.now(clock);
            // Order matters: the dispute row must be RESOLVED before the database lets the record become CONFIRMED.
            if (!deliveries.resolveDispute(recordId, admin.userId(), finalQuantity, note == null ? null : note.trim(), now)) {
                throw BusinessException.conflict("ILLEGAL_STATE", "This dispute is already resolved.");
            }
            rec.resolveDispute(finalQuantity);
            deliveries.save(rec);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("resolvedQuantity", finalQuantity);
            details.put("note", note);
            events.append(d.getId(), r.getId(), r.getPlanId(), EventType.DISPUTE_RESOLVED, admin.userId(),
                    RecordStatus.DISPUTED.name(), RecordStatus.CONFIRMED.name(), finalQuantity, details,
                    "DISPUTE_RESOLVED:REC:" + recordId);
            finalizeRequest(d, r, finalQuantity, admin.userId(), now);
            notifications.notifyUser(d.getDonorId(), d.getId(), "DISPUTE_RESOLVED", "Delivery settled",
                    "The delivery of " + d.getItemName() + " was settled at " + finalQuantity + " items.");
            users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, d.getId(), "DISPUTE_RESOLVED",
                    "Delivery settled", "The delivery of " + d.getItemName() + " was settled at " + finalQuantity + " items."));
        });
    }

    // ---- reading --------------------------------------------------------------------------------------------

    public List<RecordRow> listForNgo(AuthUser ngo) {
        return deliveries.findRowsForNgo(ngo.ngoId());
    }

    public List<DisputeRow> listDisputes(boolean openOnly) {
        return deliveries.findDisputes(openOnly);
    }

    // ---- shared ---------------------------------------------------------------------------------------------

    /**
     * A delivery is settled at 'received' items: the request ends (COMPLETED, or PARTIALLY_DELIVERED when fewer than
     * agreed, which releases the difference), the plan may finish, and the donation status follows.
     */
    private void finalizeRequest(Donation d, DonationRequest r, int received, long actorUserId, LocalDateTime now) {
        int agreed = r.getQuantity();
        r.completeDelivery(now, received);
        requests.save(r);
        if (received < agreed) {
            events.append(d.getId(), r.getId(), r.getPlanId(), EventType.RESERVATION_RELEASED, actorUserId, null, null,
                    agreed - received, Map.of("reason", "Delivered fewer items than agreed"),
                    "RESERVATION_RELEASED:REQ:" + r.getId());
        }
        if (r.getPlanId() != null) {
            completePlanIfDone(r.getPlanId(), now);
        }
        DonationStatus before = donations.findById(d.getId()).orElseThrow().getStatus();
        DonationStatus after = statusService.sync(d.getId(), actorUserId);
        if (after == DonationStatus.FULLY_DISTRIBUTED && before != after) {
            events.append(d.getId(), null, null, EventType.DONATION_FULLY_DISTRIBUTED, actorUserId, before.name(), after.name(),
                    d.getTotalQuantity(), null, "DONATION_FULLY_DISTRIBUTED:DON:" + d.getId());
        }
        if (received < agreed) {
            // The organisation got fewer items than agreed: the difference is not lost, it goes into recovery.
            recoveryEngine.onShortDelivery(d, r, agreed - received, actorUserId, now);
        }
    }

    private void completePlanIfDone(long planId, LocalDateTime now) {
        PickupPlan plan = plans.findById(planId).orElseThrow();
        boolean anyOpen = requests.findByPlan(planId).stream().anyMatch(x -> x.getStatus() == RequestStatus.ACCEPTED);
        if (!anyOpen && plan.getStatus() == PlanStatus.COLLECTED) {
            plan.complete(now);
            plans.save(plan);
            plans.findActiveAssignment(planId).ifPresent(a -> plans.markAssignmentCompleted(a.assignmentId(), now));
        }
    }

    private PickupPlan lockPlan(long planId) {
        PickupPlan p = plans.findById(planId).orElseThrow(() -> BusinessException.notFound("Plan not found"));
        donations.lockById(p.getDonationId()).orElseThrow();
        return plans.findById(planId).orElseThrow();
    }

    private static void requireQuantity(Integer q, int max) {
        if (q == null || q < 1 || q > max) {
            throw BusinessException.badRequest("INVALID_QUANTITY", "Enter a quantity between 1 and " + max);
        }
    }
}

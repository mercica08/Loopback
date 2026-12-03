package com.loopback.service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.model.Donation;
import com.loopback.model.DonationSlot;
import com.loopback.model.DonationStatus;
import com.loopback.model.EventType;
import com.loopback.model.ItemCondition;
import com.loopback.model.QuantitySnapshot;
import com.loopback.model.RequestStatus;
import com.loopback.model.Role;
import com.loopback.repository.DonationRepository;
import com.loopback.repository.DonationRepository.Overview;
import com.loopback.repository.EventRepository;
import com.loopback.repository.EventRepository.EventRow;
import com.loopback.repository.PlanRepository;
import com.loopback.repository.ReferenceRepository;
import com.loopback.repository.RequestRepository;
import com.loopback.repository.RequestRepository.RequestRow;
import com.loopback.security.AuthUser;
import com.loopback.util.Validator;
import com.loopback.web.dto.CreateDonationRequest;
import com.loopback.web.dto.DonationDetail;
import com.loopback.web.dto.SlotInput;
import com.loopback.web.dto.UpdateDonationRequest;

@Service
public class DonationService {

    private static final Duration MAX_SLOT_LENGTH = Duration.ofHours(12);
    private static final int MAX_SLOTS = 10;

    private final DonationRepository donations;
    private final RequestRepository requests;
    private final PlanRepository plans;
    private final EventRepository events;
    private final ReferenceRepository reference;
    private final DonationStatusService statusService;
    private final RecoveryEngine recoveryEngine;
    private final TxRunner tx;
    private final Clock clock;

    public DonationService(DonationRepository donations, RequestRepository requests, PlanRepository plans,
                           EventRepository events, ReferenceRepository reference, DonationStatusService statusService,
                           TxRunner tx, Clock clock, RecoveryEngine recoveryEngine) {
        this.recoveryEngine = recoveryEngine;
        this.donations = donations;
        this.requests = requests;
        this.plans = plans;
        this.events = events;
        this.reference = reference;
        this.statusService = statusService;
        this.tx = tx;
        this.clock = clock;
    }

    // ---- create ---------------------------------------------------------------------------------------------

    public long create(AuthUser donor, CreateDonationRequest in) {
        LocalDateTime now = LocalDateTime.now(clock);
        Validator v = new Validator();
        v.check(in.categoryId() != null && reference.findCategories().stream().anyMatch(c -> c.id() == in.categoryId()),
                "categoryId", "Choose a valid category");
        v.required("itemName", in.itemName()).maxLength("itemName", in.itemName(), 120);
        v.maxLength("description", in.description(), 2000);
        v.maxLength("handlingInstructions", in.handlingInstructions(), 2000);
        v.required("pickupAddress", in.pickupAddress()).maxLength("pickupAddress", in.pickupAddress(), 255);
        v.check(in.areaId() != null && reference.areaExists(in.areaId()), "areaId", "Choose a valid area");
        v.range("totalQuantity", in.totalQuantity(), 1, Donation.MAX_QUANTITY);
        ItemCondition condition = parseCondition(in.condition(), v);
        validateSlots(in.slots(), now, v);
        v.throwIfInvalid();

        return tx.run(() -> {
            long id = donations.insert(donor.userId(), in.categoryId(), in.itemName().trim(), blankToNull(in.description()),
                    condition, in.totalQuantity(), Boolean.TRUE.equals(in.allowSplit()), in.areaId(),
                    in.pickupAddress().trim(), blankToNull(in.handlingInstructions()));
            for (SlotInput s : in.slots()) {
                donations.insertSlot(id, s.start(), s.end());
            }
            events.append(id, null, null, EventType.DONATION_CREATED, donor.userId(), null, DonationStatus.AVAILABLE.name(),
                    in.totalQuantity(), Map.of("slots", in.slots().size()), null);
            return id;
        });
    }

    private static ItemCondition parseCondition(String raw, Validator v) {
        try {
            return ItemCondition.valueOf(raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            v.check(false, "condition", "Choose NEW, LIKE_NEW, GOOD or FAIR");
            return null;
        }
    }

    private static void validateSlots(List<SlotInput> slots, LocalDateTime now, Validator v) {
        if (slots == null || slots.isEmpty() || slots.size() > MAX_SLOTS) {
            v.check(false, "slots", "Offer between 1 and " + MAX_SLOTS + " pickup times");
            return;
        }
        Set<LocalDateTime> starts = new HashSet<>();
        for (SlotInput s : slots) {
            if (s == null || s.start() == null || s.end() == null) {
                v.check(false, "slots", "Every pickup time needs a start and an end");
                return;
            }
            v.check(s.end().isAfter(s.start()), "slots", "A pickup time must end after it starts");
            v.check(s.start().isAfter(now), "slots", "Pickup times must be in the future");
            v.check(!Duration.between(s.start(), s.end()).minus(MAX_SLOT_LENGTH).isPositive(), "slots",
                    "A pickup window can be at most 12 hours long");
            v.check(starts.add(s.start()), "slots", "Two pickup times start at the same moment");
        }
    }

    // ---- change / withdraw ----------------------------------------------------------------------------------

    public void update(AuthUser donor, long donationId, UpdateDonationRequest in) {
        Validator v = new Validator();
        v.maxLength("description", in.description(), 2000);
        v.maxLength("handlingInstructions", in.handlingInstructions(), 2000);
        v.required("pickupAddress", in.pickupAddress()).maxLength("pickupAddress", in.pickupAddress(), 255);
        v.range("totalQuantity", in.totalQuantity(), 1, Donation.MAX_QUANTITY);
        v.throwIfInvalid();

        tx.runVoid(() -> {
            Donation d = lockOwned(donor, donationId);
            if (d.getStatus() != DonationStatus.AVAILABLE && d.getStatus() != DonationStatus.REQUESTED) {
                throw BusinessException.conflict("FIELD_LOCKED",
                        "A donation can only be edited before a request is accepted.");
            }
            QuantitySnapshot q = donations.quantities(donationId);
            int committed = q.held() + q.delivered();
            if (in.totalQuantity() < committed) {
                throw BusinessException.conflict("QUANTITY_BELOW_COMMITTED",
                        "The total cannot be lower than the " + committed + " items already requested or delivered.");
            }
            donations.updateDetails(donationId, blankToNull(in.description()), blankToNull(in.handlingInstructions()),
                    in.pickupAddress().trim(), in.totalQuantity());
            events.append(donationId, null, null, EventType.DONATION_UPDATED, donor.userId(), null, null, in.totalQuantity(),
                    Map.of("previousTotal", d.getTotalQuantity(), "newTotal", in.totalQuantity()), null);
        });
    }

    /** The donor offers one more pickup time (needed when recovery has no time left to use). */
    public long addSlot(AuthUser donor, long donationId, SlotInput in) {
        Validator v = new Validator();
        LocalDateTime now = LocalDateTime.now(clock);
        validateSlots(in == null ? null : List.of(in), now, v);
        v.throwIfInvalid();
        return tx.run(() -> {
            Donation d = lockOwned(donor, donationId);
            if (d.getStatus().isTerminal()) {
                throw BusinessException.conflict("DONATION_CLOSED", "This donation is finished.");
            }
            if (donations.findSlots(donationId).size() >= MAX_SLOTS) {
                throw BusinessException.conflict("TOO_MANY_SLOTS", "A donation can have at most " + MAX_SLOTS + " pickup times.");
            }
            long slotId = donations.insertSlot(donationId, in.start(), in.end());
            events.append(donationId, null, null, EventType.DONATION_UPDATED, donor.userId(), null, null, null,
                    Map.of("slotAdded", slotId), null);
            return slotId;
        });
    }

    public void withdraw(AuthUser donor, long donationId) {
        tx.runVoid(() -> {
            Donation d = lockOwned(donor, donationId);
            if (!d.canBeWithdrawn()) {
                throw BusinessException.conflict("WITHDRAWAL_NOT_ALLOWED",
                        "This donation can no longer be withdrawn (it is already " + d.getStatus() + ").");
            }
            int active = requests.countByStatus(donationId, RequestStatus.PENDING)
                    + requests.countByStatus(donationId, RequestStatus.ACCEPTED);
            if (active > 0) {
                throw BusinessException.conflict("WITHDRAWAL_NOT_ALLOWED",
                        "Organisations have active requests. Reject the pending ones first.");
            }
            recoveryEngine.closeUnfinished(d, "donor withdrew the donation", donor.userId());
            donations.updateStatus(donationId, DonationStatus.WITHDRAWN);
            events.append(donationId, null, null, EventType.DONATION_WITHDRAWN, donor.userId(), d.getStatus().name(),
                    DonationStatus.WITHDRAWN.name(), null, null, null);
        });
    }

    // ---- reading --------------------------------------------------------------------------------------------

    public List<Overview> listMine(AuthUser donor) {
        return donations.findOverviewsByDonor(donor.userId());
    }

    /** NGOs browse open donations. The private address and instructions are removed from every row. */
    public List<Overview> browse(Integer categoryId, Integer areaId) {
        return donations.findBrowsable(categoryId, areaId).stream().map(Overview::withoutPrivateDetails).toList();
    }

    public List<Overview> listAll(String status) {
        if (status != null) {
            try {
                DonationStatus.valueOf(status.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "Unknown status");
            }
        }
        return donations.findAllOverviews(status == null ? null : status.toUpperCase(Locale.ROOT));
    }

    /** One donation page. Each role sees only what it is allowed to (privacy rules are enforced here). */
    public DonationDetail detail(AuthUser user, long donationId) {
        Overview o = donations.findOverview(donationId).orElseThrow(() -> BusinessException.notFound("Donation not found"));
        List<DonationSlot> slots = donations.findSlots(donationId);
        switch (user.role()) {
            case ADMIN:
                return new DonationDetail(o, slots, requests.findRowsByDonation(donationId), plans.findRowsByDonation(donationId));
            case DONOR:
                if (o.donorId() != user.userId()) {
                    throw BusinessException.notFound("Donation not found");
                }
                return new DonationDetail(o, slots, requests.findRowsByDonation(donationId), plans.findRowsByDonation(donationId));
            case NGO: {
                List<RequestRow> mine = requests.findRowsByDonation(donationId).stream()
                        .filter(r -> r.ngoId() == user.ngoId()).toList();
                boolean open = DonationStatus.valueOf(o.status()).isOpenForRequests();
                if (!open && mine.isEmpty()) {
                    throw BusinessException.notFound("Donation not found");
                }
                // The address is revealed only once this NGO has an accepted (or finished) request.
                boolean reveal = mine.stream().anyMatch(r -> r.status().equals("ACCEPTED")
                        || r.status().equals("COMPLETED") || r.status().equals("PARTIALLY_DELIVERED"));
                return new DonationDetail(reveal ? o : o.withoutPrivateDetails(), slots, mine, List.of());
            }
            case VOLUNTEER:
                if (user.volunteerId() == null || !plans.volunteerHasPlanOnDonation(user.volunteerId(), donationId)) {
                    throw BusinessException.notFound("Donation not found");
                }
                return new DonationDetail(o, slots, List.of(), plans.findRowsByDonation(donationId).stream()
                        .filter(p -> p.volunteerName() != null).toList());
            default:
                throw BusinessException.forbidden("WRONG_ROLE", "Not allowed");
        }
    }

    /** Full history of a donation; only its donor or an administrator may read it. */
    public List<EventRow> timeline(AuthUser user, long donationId) {
        Donation d = donations.findById(donationId).orElseThrow(() -> BusinessException.notFound("Donation not found"));
        if (user.role() != Role.ADMIN && !(user.role() == Role.DONOR && d.isOwnedBy(user.userId()))) {
            throw BusinessException.notFound("Donation not found");
        }
        return events.timeline(donationId);
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    /** Locks the donation row and checks that this donor owns it (somebody else's id looks like "not found"). */
    private Donation lockOwned(AuthUser donor, long donationId) {
        Donation d = donations.lockById(donationId).orElseThrow(() -> BusinessException.notFound("Donation not found"));
        if (!d.isOwnedBy(donor.userId())) {
            throw BusinessException.notFound("Donation not found");
        }
        return d;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

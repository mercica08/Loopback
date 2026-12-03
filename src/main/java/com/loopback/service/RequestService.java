package com.loopback.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.loopback.config.TxRunner;
import com.loopback.exception.BusinessException;
import com.loopback.model.Donation;
import com.loopback.model.DonationRequest;
import com.loopback.model.DonationStatus;
import com.loopback.model.EventType;
import com.loopback.model.QuantitySnapshot;
import com.loopback.model.RecipientNeed;
import com.loopback.model.RequestOrigin;
import com.loopback.model.RequestStatus;
import com.loopback.model.Role;
import com.loopback.repository.DonationRepository;
import com.loopback.repository.EventRepository;
import com.loopback.repository.NeedRepository;
import com.loopback.repository.RequestRepository;
import com.loopback.repository.RequestRepository.RequestRow;
import com.loopback.repository.UserRepository;
import com.loopback.security.AuthUser;
import com.loopback.web.dto.CreateRequestInput;

/**
 * NGO requests: asking for stock, cancelling, being rejected, and expiring.
 *
 * THE RULE THAT PREVENTS OVERBOOKING: every method here first locks the donation row
 * (DonationRepository.lockById = SELECT ... FOR UPDATE). Two NGOs asking for the same donation at the same
 * instant are therefore handled one after the other, and the second one sees the first one's reservation.
 * The database trigger trg_requests_bi repeats the check as a last line of defence.
 */
@Service
public class RequestService {

    private static final Logger LOG = LoggerFactory.getLogger(RequestService.class);

    private final DonationRepository donations;
    private final RequestRepository requests;
    private final NeedRepository needs;
    private final EventRepository events;
    private final UserRepository users;
    private final DonationStatusService statusService;
    private final NotificationService notifications;
    private final TxRunner tx;
    private final Clock clock;
    private final long expiryHours;

    public RequestService(DonationRepository donations, RequestRepository requests, NeedRepository needs,
                          EventRepository events, UserRepository users, DonationStatusService statusService,
                          NotificationService notifications, TxRunner tx, Clock clock,
                          @Value("${loopback.request-expiry-hours:72}") long expiryHours) {
        this.donations = donations;
        this.requests = requests;
        this.needs = needs;
        this.events = events;
        this.users = users;
        this.statusService = statusService;
        this.notifications = notifications;
        this.tx = tx;
        this.clock = clock;
        this.expiryHours = expiryHours;
    }

    /** An NGO asks for a quantity. Returns the new request id. */
    public long create(AuthUser ngo, long donationId, CreateRequestInput in) {
        if (in.quantity() == null || in.quantity() < 1) {
            throw BusinessException.badRequest("INVALID_QUANTITY", "Enter a quantity of at least 1");
        }
        int quantity = in.quantity();
        return tx.run(() -> {
            LocalDateTime now = LocalDateTime.now(clock);
            Donation d = donations.lockById(donationId).orElseThrow(() -> BusinessException.notFound("Donation not found"));
            if (!d.isOpenForRequests()) {
                throw BusinessException.conflict("DONATION_CLOSED", "This donation is not open for requests.");
            }
            QuantitySnapshot q = donations.quantities(donationId);
            if (quantity > q.available()) {
                throw BusinessException.conflict("OVER_ALLOCATION", q.available() == 0
                        ? "Everything in this donation is already reserved."
                        : "Only " + q.available() + " items are still available.");
            }
            if (requests.findHolding(donationId, ngo.ngoId()).isPresent()) {
                throw BusinessException.conflict("ALREADY_REQUESTED",
                        "Your organisation already has an active request for this donation.");
            }
            if (!d.isAllowSplit() && donations.hasHoldingRequestFromOtherNgo(donationId, ngo.ngoId())) {
                throw BusinessException.conflict("SINGLE_NGO_ONLY",
                        "The donor wants this donation to go to one organisation only, and another one has already asked.");
            }
            Long needId = in.needId();
            if (needId != null) {
                RecipientNeed need = needs.findById(needId).filter(n -> n.ngoId() == ngo.ngoId())
                        .orElseThrow(() -> BusinessException.badRequest("INVALID_NEED", "That need does not belong to your organisation"));
                if (need.status() != com.loopback.model.NeedStatus.OPEN || need.categoryId() != d.getCategoryId()) {
                    throw BusinessException.badRequest("INVALID_NEED", "That need is closed or is for another category");
                }
                if (quantity > need.remainingQuantity()) {
                    throw BusinessException.conflict("MORE_THAN_NEEDED",
                            "Your need only has " + need.remainingQuantity() + " items left to cover.");
                }
            }
            long id = requests.insert(donationId, ngo.ngoId(), needId, RequestOrigin.NGO_REQUEST, quantity, now, now,
                    now.plusHours(expiryHours));
            events.append(donationId, id, null, EventType.REQUEST_CREATED, ngo.userId(), null, RequestStatus.PENDING.name(),
                    quantity, Map.of("ngoId", ngo.ngoId()), null);
            statusService.sync(donationId, ngo.userId());
            notifications.notifyUser(d.getDonorId(), donationId, "REQUEST_RECEIVED", "New request for " + d.getItemName(),
                    ngo.fullName() + " asked for " + quantity + " of " + d.getItemName() + ".");
            return id;
        });
    }

    /** The NGO withdraws a request that is still PENDING. */
    public void cancel(AuthUser ngo, long requestId) {
        tx.runVoid(() -> {
            long donationId = donationIdOf(requestId);
            Donation d = donations.lockById(donationId).orElseThrow();
            DonationRequest r = requests.findById(requestId).orElseThrow();
            if (!r.belongsToNgo(ngo.ngoId())) {
                throw BusinessException.notFound("Request not found");
            }
            if (r.getStatus() != RequestStatus.PENDING) {
                throw BusinessException.conflict("ILLEGAL_STATE", r.getStatus() == RequestStatus.ACCEPTED
                        ? "An accepted request cannot be cancelled here. Please contact the donor or an administrator."
                        : "This request is already closed.");
            }
            LocalDateTime now = LocalDateTime.now(clock);
            r.cancel(now, "Cancelled by the organisation");
            requests.save(r);
            closeEvents(r, EventType.REQUEST_CANCELLED, ngo.userId(), "REQUEST_CANCELLED:REQ:" + requestId);
            statusService.sync(donationId, ngo.userId());
            notifications.notifyUser(d.getDonorId(), donationId, "REQUEST_CANCELLED", "Request cancelled",
                    ngo.fullName() + " cancelled its request for " + d.getItemName() + ".");
        });
    }

    /** The donor turns down a PENDING request. */
    public void reject(AuthUser donor, long requestId, String reason) {
        if (reason != null && reason.length() > 200) {
            throw BusinessException.badRequest("REASON_TOO_LONG", "The reason can have at most 200 characters");
        }
        tx.runVoid(() -> {
            long donationId = donationIdOf(requestId);
            Donation d = donations.lockById(donationId).orElseThrow();
            if (!d.isOwnedBy(donor.userId())) {
                throw BusinessException.notFound("Request not found");
            }
            DonationRequest r = requests.findById(requestId).orElseThrow();
            if (r.getStatus() != RequestStatus.PENDING) {
                throw BusinessException.conflict("ILLEGAL_STATE", "Only a pending request can be rejected.");
            }
            r.reject(LocalDateTime.now(clock), reason == null || reason.isBlank() ? "Declined by the donor" : reason.trim());
            requests.save(r);
            closeEvents(r, EventType.REQUEST_REJECTED, donor.userId(), "REQUEST_REJECTED:REQ:" + requestId);
            statusService.sync(donationId, donor.userId());
            users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, donationId, "REQUEST_REJECTED",
                    "Request declined", "Your request for " + d.getItemName() + " was declined."));
        });
    }

    /**
     * Expires PENDING requests whose deadline has passed (the scheduler calls this). Each request is handled in
     * its own transaction, so one problem never blocks the others. Safe to run repeatedly.
     */
    public int expireDue() {
        LocalDateTime now = LocalDateTime.now(clock);
        int expired = 0;
        for (long requestId : requests.findDueToExpire(now)) {
            try {
                Boolean done = tx.run(() -> expireOne(requestId, now));
                if (Boolean.TRUE.equals(done)) {
                    expired++;
                }
            } catch (RuntimeException e) {
                // One bad request must not stop the others; it will be tried again on the next run.
                LOG.error("Could not expire request {}", requestId, e);
            }
        }
        return expired;
    }

    private boolean expireOne(long requestId, LocalDateTime now) {
        long donationId = donationIdOf(requestId);
        Donation d = donations.lockById(donationId).orElseThrow();
        DonationRequest r = requests.findById(requestId).orElseThrow();
        if (!r.isDueToExpire(now)) {
            return false; // somebody answered in the meantime
        }
        r.expire(now);
        requests.save(r);
        closeEvents(r, EventType.REQUEST_EXPIRED, null, "REQUEST_EXPIRED:REQ:" + requestId);
        statusService.sync(donationId, null);
        notifications.notifyUser(d.getDonorId(), donationId, "REQUEST_EXPIRED", "Request expired",
                "A request for " + d.getItemName() + " expired without an answer.");
        users.findUserIdOfNgo(r.getNgoId()).ifPresent(uid -> notifications.notifyUser(uid, donationId, "REQUEST_EXPIRED",
                "Request expired", "Your request for " + d.getItemName() + " expired because the donor did not answer in time."));
        return true;
    }

    // ---- reading --------------------------------------------------------------------------------------------

    public List<RequestRow> listForNgo(AuthUser ngo) {
        return requests.findRowsByNgo(ngo.ngoId());
    }

    public List<RequestRow> listForDonation(AuthUser user, long donationId) {
        Donation d = donations.findById(donationId).orElseThrow(() -> BusinessException.notFound("Donation not found"));
        if (user.role() != Role.ADMIN && !d.isOwnedBy(user.userId())) {
            throw BusinessException.notFound("Donation not found");
        }
        return requests.findRowsByDonation(donationId);
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private long donationIdOf(long requestId) {
        return requests.findById(requestId).orElseThrow(() -> BusinessException.notFound("Request not found")).getDonationId();
    }

    /** Writes the "this request ended" event and the matching "stock released" event. */
    private void closeEvents(DonationRequest r, EventType type, Long actor, String key) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", r.getStatusReason());
        events.append(r.getDonationId(), r.getId(), null, type, actor, null, r.getStatus().name(), r.getQuantity(), details, key);
        events.append(r.getDonationId(), r.getId(), null, EventType.RESERVATION_RELEASED, actor, null, null, r.getQuantity(),
                null, "RESERVATION_RELEASED:REQ:" + r.getId());
    }
}

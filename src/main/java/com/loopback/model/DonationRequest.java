package com.loopback.model;

import java.time.LocalDateTime;

/**
 * One NGO's request for (part of) a donation. A donation can have many of these, which is how
 * several NGOs share one donation.
 *
 * Each action method below checks the state machine first, so a request can never jump to an
 * illegal status (for example COMPLETED -> PENDING).
 */
public class DonationRequest {

    private final long id;
    private final long donationId;
    private final long ngoId;
    private final Long needId;
    private Long planId;
    private final RequestOrigin origin;
    private final int quantity;
    private RequestStatus status;
    private final LocalDateTime requestedAt;
    private LocalDateTime ngoAgreedAt;
    private final LocalDateTime expiresAt;
    private LocalDateTime respondedAt;
    private LocalDateTime closedAt;
    private String statusReason;

    public DonationRequest(long id, long donationId, long ngoId, Long needId, Long planId, RequestOrigin origin,
                           int quantity, RequestStatus status, LocalDateTime requestedAt, LocalDateTime ngoAgreedAt,
                           LocalDateTime expiresAt, LocalDateTime respondedAt, LocalDateTime closedAt,
                           String statusReason) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Requested quantity must be positive");
        }
        this.id = id;
        this.donationId = donationId;
        this.ngoId = ngoId;
        this.needId = needId;
        this.planId = planId;
        this.origin = origin;
        this.quantity = quantity;
        this.status = status;
        this.requestedAt = requestedAt;
        this.ngoAgreedAt = ngoAgreedAt;
        this.expiresAt = expiresAt;
        this.respondedAt = respondedAt;
        this.closedAt = closedAt;
        this.statusReason = statusReason;
    }

    public long getId() {
        return id;
    }

    public long getDonationId() {
        return donationId;
    }

    public long getNgoId() {
        return ngoId;
    }

    public Long getNeedId() {
        return needId;
    }

    public Long getPlanId() {
        return planId;
    }

    public RequestOrigin getOrigin() {
        return origin;
    }

    public int getQuantity() {
        return quantity;
    }

    public RequestStatus getStatus() {
        return status;
    }

    public LocalDateTime getRequestedAt() {
        return requestedAt;
    }

    public LocalDateTime getNgoAgreedAt() {
        return ngoAgreedAt;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public LocalDateTime getRespondedAt() {
        return respondedAt;
    }

    public LocalDateTime getClosedAt() {
        return closedAt;
    }

    public String getStatusReason() {
        return statusReason;
    }

    public boolean isHolding() {
        return status.holdsQuantity();
    }

    public boolean belongsToNgo(long candidateNgoId) {
        return ngoId == candidateNgoId;
    }

    /** True when the request is still PENDING and its decision deadline has passed. */
    public boolean isDueToExpire(LocalDateTime now) {
        return status == RequestStatus.PENDING && !expiresAt.isAfter(now);
    }

    /** The NGO agrees to a proposal made by the Recovery Engine. */
    public void agreeByNgo(LocalDateTime now) {
        if (status != RequestStatus.PENDING) {
            throw new IllegalStateException("Only a PENDING request can be agreed to");
        }
        if (ngoAgreedAt == null) {
            ngoAgreedAt = now;
        }
    }

    /** Donor accepts (the request becomes part of a plan). The NGO must already have agreed. */
    public void accept(LocalDateTime now, long newPlanId) {
        if (ngoAgreedAt == null) {
            throw new IllegalStateException("The NGO has not agreed to this request yet");
        }
        moveTo(RequestStatus.ACCEPTED);
        this.respondedAt = now;
        this.planId = newPlanId;
    }

    public void reject(LocalDateTime now, String reason) {
        moveTo(RequestStatus.REJECTED);
        this.respondedAt = now;
        close(now, reason);
    }

    /** The decision deadline passed. Only allowed once the deadline has really passed. */
    public void expire(LocalDateTime now) {
        if (!isDueToExpire(now)) {
            throw new IllegalStateException("The request is not due to expire yet");
        }
        moveTo(RequestStatus.EXPIRED);
        close(now, "No decision before the deadline");
    }

    public void cancel(LocalDateTime now, String reason) {
        moveTo(RequestStatus.CANCELLED);
        close(now, reason);
    }

    public void markCollectionFailed(LocalDateTime now, String reason) {
        moveTo(RequestStatus.COLLECTION_FAILED);
        close(now, reason);
    }

    /**
     * Delivery finished with the quantity the NGO really received.
     * Everything agreed -> COMPLETED; fewer items -> PARTIALLY_DELIVERED (the shortfall is released).
     */
    public void completeDelivery(LocalDateTime now, int receivedQuantity) {
        if (receivedQuantity < 1 || receivedQuantity > quantity) {
            throw new IllegalArgumentException("Received quantity must be between 1 and " + quantity);
        }
        if (receivedQuantity == quantity) {
            moveTo(RequestStatus.COMPLETED);
            close(now, null);
        } else {
            moveTo(RequestStatus.PARTIALLY_DELIVERED);
            close(now, "NGO received " + receivedQuantity + " of " + quantity);
        }
    }

    private void moveTo(RequestStatus next) {
        if (!status.canMoveTo(next)) {
            throw new IllegalStateException("A request cannot change from " + status + " to " + next);
        }
        this.status = next;
    }

    private void close(LocalDateTime now, String reason) {
        this.closedAt = now;
        this.statusReason = reason;
    }
}

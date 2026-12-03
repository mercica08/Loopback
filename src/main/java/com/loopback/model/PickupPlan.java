package com.loopback.model;

import java.time.LocalDateTime;

/**
 * How the requests of one donation will physically be collected.
 *
 * COMPOSITION: a plan "has" several DonationRequests (via requests.plan_id) and, for volunteer plans,
 * one active assignment. The plan itself only tracks its own life cycle and dates.
 */
public class PickupPlan {

    private final long id;
    private final long donationId;
    private final PlanType type;
    private final PickupSource source;
    private final Long slotId;
    private PlanStatus status;
    private final LocalDateTime collectionDeadline;
    private final LocalDateTime proposedAt;
    private LocalDateTime approvedAt;
    private LocalDateTime collectedAt;
    private Integer collectedQty;
    private LocalDateTime donorConfirmedAt;
    private LocalDateTime completedAt;
    private String failureReason;

    public PickupPlan(long id, long donationId, PlanType type, PickupSource source, Long slotId, PlanStatus status,
                      LocalDateTime collectionDeadline, LocalDateTime proposedAt, LocalDateTime approvedAt,
                      LocalDateTime collectedAt, Integer collectedQty, LocalDateTime donorConfirmedAt,
                      LocalDateTime completedAt, String failureReason) {
        if ((source == PickupSource.DONOR) != (slotId != null)) {
            throw new IllegalArgumentException(
                    "A plan collecting from the donor needs one of the donor's pickup slots (and no other plan may have one)");
        }
        this.id = id;
        this.donationId = donationId;
        this.type = type;
        this.source = source;
        this.slotId = slotId;
        this.status = status;
        this.collectionDeadline = collectionDeadline;
        this.proposedAt = proposedAt;
        this.approvedAt = approvedAt;
        this.collectedAt = collectedAt;
        this.collectedQty = collectedQty;
        this.donorConfirmedAt = donorConfirmedAt;
        this.completedAt = completedAt;
        this.failureReason = failureReason;
    }

    public long getId() {
        return id;
    }

    public long getDonationId() {
        return donationId;
    }

    public PlanType getType() {
        return type;
    }

    public PickupSource getSource() {
        return source;
    }

    public Long getSlotId() {
        return slotId;
    }

    public PlanStatus getStatus() {
        return status;
    }

    public LocalDateTime getCollectionDeadline() {
        return collectionDeadline;
    }

    public LocalDateTime getProposedAt() {
        return proposedAt;
    }

    public LocalDateTime getApprovedAt() {
        return approvedAt;
    }

    public LocalDateTime getCollectedAt() {
        return collectedAt;
    }

    public Integer getCollectedQty() {
        return collectedQty;
    }

    public LocalDateTime getDonorConfirmedAt() {
        return donorConfirmedAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public String getFailureReason() {
        return failureReason;
    }

    /** Approved, nothing collected yet, and the agreed deadline has passed. */
    public boolean isCollectionOverdue(LocalDateTime now) {
        return status == PlanStatus.APPROVED && collectedAt == null && collectionDeadline.isBefore(now);
    }

    /** The donor approves the plan. */
    public void approve(LocalDateTime now) {
        moveTo(PlanStatus.APPROVED);
        this.approvedAt = now;
    }

    /** The items left the donor's hands (volunteer picked them up, or the NGO collected them directly). */
    public void markCollected(LocalDateTime now, int quantity) {
        if (quantity < 1) {
            throw new IllegalArgumentException("Collected quantity must be positive");
        }
        moveTo(PlanStatus.COLLECTED);
        this.collectedAt = now;
        this.collectedQty = quantity;
    }

    public void confirmByDonor(LocalDateTime now) {
        if (collectedAt == null) {
            throw new IllegalStateException("Nothing has been collected yet");
        }
        this.donorConfirmedAt = now;
    }

    public void complete(LocalDateTime now) {
        moveTo(PlanStatus.COMPLETED);
        this.completedAt = now;
    }

    public void fail(LocalDateTime now, String reason) {
        moveTo(PlanStatus.FAILED);
        this.completedAt = now;
        this.failureReason = reason;
    }

    public void cancel(LocalDateTime now, String reason) {
        moveTo(PlanStatus.CANCELLED);
        this.completedAt = now;
        this.failureReason = reason;
    }

    private void moveTo(PlanStatus next) {
        if (!status.canMoveTo(next)) {
            throw new IllegalStateException("A plan cannot change from " + status + " to " + next);
        }
        this.status = next;
    }
}

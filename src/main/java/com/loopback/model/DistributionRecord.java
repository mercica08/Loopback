package com.loopback.model;

import java.time.LocalDateTime;

/**
 * One handover of items to an NGO, confirmed from both sides:
 *   handedOverQty : reported by whoever handed the items over (donor or volunteer)
 *   receivedQty   : reported by the receiving NGO
 * Equal numbers -> CONFIRMED. Different numbers -> DISPUTED, and only an administrator can settle it.
 */
public class DistributionRecord {

    private final long id;
    private final long requestId;
    private final long handedOverBy;
    private final int handedOverQty;
    private final LocalDateTime handedOverAt;
    private Integer receivedQty;
    private LocalDateTime receivedAt;
    private Long confirmedBy;
    private RecordStatus status;

    public DistributionRecord(long id, long requestId, long handedOverBy, int handedOverQty,
                              LocalDateTime handedOverAt, Integer receivedQty, LocalDateTime receivedAt,
                              Long confirmedBy, RecordStatus status) {
        if (handedOverQty <= 0) {
            throw new IllegalArgumentException("Handed-over quantity must be positive");
        }
        this.id = id;
        this.requestId = requestId;
        this.handedOverBy = handedOverBy;
        this.handedOverQty = handedOverQty;
        this.handedOverAt = handedOverAt;
        this.receivedQty = receivedQty;
        this.receivedAt = receivedAt;
        this.confirmedBy = confirmedBy;
        this.status = status;
    }

    public long getId() {
        return id;
    }

    public long getRequestId() {
        return requestId;
    }

    public long getHandedOverBy() {
        return handedOverBy;
    }

    public int getHandedOverQty() {
        return handedOverQty;
    }

    public LocalDateTime getHandedOverAt() {
        return handedOverAt;
    }

    public Integer getReceivedQty() {
        return receivedQty;
    }

    public LocalDateTime getReceivedAt() {
        return receivedAt;
    }

    public Long getConfirmedBy() {
        return confirmedBy;
    }

    public RecordStatus getStatus() {
        return status;
    }

    /** True if the NGO has not answered yet. */
    public boolean isAwaitingConfirmation() {
        return status == RecordStatus.AWAITING_NGO_CONFIRMATION;
    }

    /** The NGO states how many items it received. Returns the resulting status. */
    public RecordStatus confirmReceipt(long ngoUserId, int quantity, LocalDateTime now) {
        if (!isAwaitingConfirmation()) {
            throw new IllegalStateException("This delivery has already been answered");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Received quantity must be positive");
        }
        this.receivedQty = quantity;
        this.receivedAt = now;
        this.confirmedBy = ngoUserId;
        this.status = (quantity == handedOverQty) ? RecordStatus.CONFIRMED : RecordStatus.DISPUTED;
        return status;
    }

    /** An administrator settles a dispute by deciding the true quantity. */
    public void resolveDispute(int finalQuantity) {
        if (status != RecordStatus.DISPUTED) {
            throw new IllegalStateException("Only a DISPUTED delivery can be resolved");
        }
        if (finalQuantity <= 0) {
            throw new IllegalArgumentException("Resolved quantity must be positive");
        }
        this.receivedQty = finalQuantity;
        this.status = RecordStatus.CONFIRMED;
    }
}

package com.loopback.model;

import java.time.LocalDateTime;

/**
 * A donation listing.
 *
 * ENCAPSULATION: every field is private and final except the status. The status can only be
 * changed with changeStatus(), which asks the state machine (DonationStatus) whether the move is legal.
 * The quantity is validated when the object is created, so an invalid Donation cannot exist.
 *
 * Note: held / delivered / available quantities are NOT fields here. They change all the time, so
 * they are always read fresh from the database view (see QuantitySnapshot).
 */
public class Donation {

    public static final int MAX_QUANTITY = 100_000;

    private final long id;
    private final long donorId;
    private final int categoryId;
    private final String itemName;
    private final String description;
    private final ItemCondition condition;
    private final int totalQuantity;
    private final boolean allowSplit;
    private final int areaId;
    private final String pickupAddress;
    private final String handlingInstructions;
    private DonationStatus status;
    private final LocalDateTime createdAt;

    public Donation(long id, long donorId, int categoryId, String itemName, String description,
                    ItemCondition condition, int totalQuantity, boolean allowSplit, int areaId,
                    String pickupAddress, String handlingInstructions, DonationStatus status,
                    LocalDateTime createdAt) {
        if (itemName == null || itemName.isBlank()) {
            throw new IllegalArgumentException("item name is required");
        }
        if (status == null || condition == null) {
            throw new IllegalArgumentException("status and condition are required");
        }
        this.id = id;
        this.donorId = donorId;
        this.categoryId = categoryId;
        this.itemName = itemName;
        this.description = description;
        this.condition = condition;
        this.totalQuantity = requireValidQuantity(totalQuantity);
        this.allowSplit = allowSplit;
        this.areaId = areaId;
        this.pickupAddress = pickupAddress;
        this.handlingInstructions = handlingInstructions;
        this.status = status;
        this.createdAt = createdAt;
    }

    /** Quantity rule used everywhere: a whole number from 1 to 100 000. */
    public static int requireValidQuantity(int quantity) {
        if (quantity < 1 || quantity > MAX_QUANTITY) {
            throw new IllegalArgumentException("Quantity must be between 1 and " + MAX_QUANTITY);
        }
        return quantity;
    }

    public long getId() {
        return id;
    }

    public long getDonorId() {
        return donorId;
    }

    public int getCategoryId() {
        return categoryId;
    }

    public String getItemName() {
        return itemName;
    }

    public String getDescription() {
        return description;
    }

    public ItemCondition getCondition() {
        return condition;
    }

    public int getTotalQuantity() {
        return totalQuantity;
    }

    public boolean isAllowSplit() {
        return allowSplit;
    }

    public int getAreaId() {
        return areaId;
    }

    public String getPickupAddress() {
        return pickupAddress;
    }

    public String getHandlingInstructions() {
        return handlingInstructions;
    }

    public DonationStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public boolean isOwnedBy(long userId) {
        return donorId == userId;
    }

    public boolean isOpenForRequests() {
        return status.isOpenForRequests();
    }

    /** Status-based part of the withdrawal rule (the service also checks there are no active requests). */
    public boolean canBeWithdrawn() {
        return status.allowsWithdrawal();
    }

    /** The only way to change the status. Illegal moves throw IllegalStateException. */
    public void changeStatus(DonationStatus next) {
        if (!status.canMoveTo(next)) {
            throw new IllegalStateException("A donation cannot change from " + status + " to " + next);
        }
        this.status = next;
    }
}

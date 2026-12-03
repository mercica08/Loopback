package com.loopback.model;

/**
 * Life cycle of a user account.
 * PENDING -> ACTIVE | REJECTED ; ACTIVE <-> SUSPENDED ; REJECTED is final.
 */
public enum AccountStatus {
    PENDING, ACTIVE, SUSPENDED, REJECTED;

    public boolean canMoveTo(AccountStatus next) {
        return switch (this) {
            case PENDING -> next == ACTIVE || next == REJECTED;
            case ACTIVE -> next == SUSPENDED;
            case SUSPENDED -> next == ACTIVE;
            case REJECTED -> false;
        };
    }
}

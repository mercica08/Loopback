package com.loopback.model;

/** Life of a recovery case (recovery_cases.status). */
public enum CaseStatus {
    /** Stock is waiting to be placed with another organisation. */
    OPEN,
    /** Everything is offered to organisations; waiting for their and the donor's answers. */
    PLAN_PROPOSED,
    /** All the released stock found a new home (accepted by the donor). */
    RESOLVED,
    /** Nothing more to do (stock taken by another request, donation withdrawn or fully distributed). */
    CLOSED;

    public boolean isFinished() {
        return this == RESOLVED || this == CLOSED;
    }
}

package com.loopback.matching;

/** Either a proposal or the reason nothing could be proposed right now. */
public record AllocationResult(Allocation allocation, String noMatchReason) {

    public static AllocationResult of(Allocation a) {
        return new AllocationResult(a, null);
    }

    public static AllocationResult none(String reason) {
        return new AllocationResult(null, reason);
    }

    public boolean found() {
        return allocation != null;
    }
}

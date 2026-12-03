package com.loopback.model;

/** What started one recovery attempt (recovery_attempts.triggered_by). */
public enum RecoveryTrigger {
    FAILURE_EVENT, SCHEDULED_RECHECK, NEW_NEED_POSTED, ADMIN_MANUAL
}

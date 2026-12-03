package com.loopback.model;

/**
 * DIRECT                  : one NGO collects from the donor.
 * VOLUNTEER_CONSOLIDATED  : one volunteer collects once and delivers to several NGOs.
 * LEFTOVER_REDISTRIBUTION : items a volunteer already holds are re-offered to other NGOs.
 */
public enum PlanType {
    DIRECT, VOLUNTEER_CONSOLIDATED, LEFTOVER_REDISTRIBUTION;

    public boolean needsVolunteer() {
        return this != DIRECT;
    }
}

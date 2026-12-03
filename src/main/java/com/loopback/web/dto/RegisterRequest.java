package com.loopback.web.dto;

import java.util.List;

/**
 * One flat request used by all three self-registration types. Fields that do not apply to the chosen
 * role are simply ignored. "role" must be DONOR, NGO or VOLUNTEER (an admin can never be self-registered).
 */
public record RegisterRequest(
        String role, String email, String password, String fullName, String phone,
        // NGO only
        String orgName, String registrationNo, String address, Integer homeAreaId, String contactPerson,
        String description, List<Integer> serviceAreaIds,
        // VOLUNTEER only (homeAreaId is shared with NGO)
        String vehicleType, Integer capacityItems) {
}

package com.loopback.model;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An NGO (or other eligible organisation) that receives donations. */
public class RecipientOrganization extends User {

    private final long ngoId;
    private final String orgName;
    private final String registrationNo;
    private final String address;
    private final int homeAreaId;
    private final String contactPerson;
    private final String description;
    private final List<Integer> serviceAreaIds;

    public RecipientOrganization(long id, String email, String fullName, String phone, AccountStatus status,
                                 boolean demo, LocalDateTime createdAt, long ngoId, String orgName,
                                 String registrationNo, String address, int homeAreaId, String contactPerson,
                                 String description, List<Integer> serviceAreaIds) {
        super(id, email, fullName, phone, Role.NGO, status, demo, createdAt);
        if (orgName == null || orgName.isBlank()) {
            throw new IllegalArgumentException("organisation name is required");
        }
        this.ngoId = ngoId;
        this.orgName = orgName;
        this.registrationNo = registrationNo;
        this.address = address;
        this.homeAreaId = homeAreaId;
        this.contactPerson = contactPerson;
        this.description = description;
        this.serviceAreaIds = List.copyOf(serviceAreaIds);
    }

    public long getNgoId() {
        return ngoId;
    }

    public String getOrgName() {
        return orgName;
    }

    public String getRegistrationNo() {
        return registrationNo;
    }

    public String getAddress() {
        return address;
    }

    public int getHomeAreaId() {
        return homeAreaId;
    }

    public String getContactPerson() {
        return contactPerson;
    }

    public String getDescription() {
        return description;
    }

    public List<Integer> getServiceAreaIds() {
        return serviceAreaIds;
    }

    /** True if this NGO serves the given area. */
    public boolean servesArea(int areaId) {
        return serviceAreaIds.contains(areaId);
    }

    @Override
    public List<DashboardAction> getDashboardActions() {
        return List.of(
                new DashboardAction("POST_NEED", "Our needs", "#/ngo/needs"),
                new DashboardAction("BROWSE", "Browse donations", "#/donations"),
                new DashboardAction("MY_REQUESTS", "Requests and deliveries", "#/ngo/requests"),
                new DashboardAction("PROFILE", "Organisation profile", "#/ngo/profile"),
                new DashboardAction("NOTIFICATIONS", "Notifications", "#/notifications"));
    }

    @Override
    public Map<String, Object> getProfileDetails() {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("ngoId", ngoId);
        details.put("orgName", orgName);
        details.put("registrationNo", registrationNo);
        details.put("address", address);
        details.put("homeAreaId", homeAreaId);
        details.put("contactPerson", contactPerson);
        details.put("description", description);
        details.put("serviceAreaIds", serviceAreaIds);
        return details;
    }
}

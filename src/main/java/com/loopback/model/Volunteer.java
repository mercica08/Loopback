package com.loopback.model;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A volunteer who collects donations and delivers them to NGOs. */
public class Volunteer extends User {

    private final long volunteerId;
    private final int homeAreaId;
    private final VehicleType vehicleType;
    private final int capacityItems;

    public Volunteer(long id, String email, String fullName, String phone, AccountStatus status, boolean demo,
                     LocalDateTime createdAt, long volunteerId, int homeAreaId, VehicleType vehicleType,
                     int capacityItems) {
        super(id, email, fullName, phone, Role.VOLUNTEER, status, demo, createdAt);
        if (capacityItems <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.volunteerId = volunteerId;
        this.homeAreaId = homeAreaId;
        this.vehicleType = vehicleType;
        this.capacityItems = capacityItems;
    }

    public long getVolunteerId() {
        return volunteerId;
    }

    public int getHomeAreaId() {
        return homeAreaId;
    }

    public VehicleType getVehicleType() {
        return vehicleType;
    }

    public int getCapacityItems() {
        return capacityItems;
    }

    /** Can this volunteer carry the given number of items in one trip? */
    public boolean canCarry(int items) {
        return items > 0 && items <= capacityItems;
    }

    @Override
    public List<DashboardAction> getDashboardActions() {
        return List.of(
                new DashboardAction("MY_TASKS", "My collection and delivery tasks", "#/volunteer/tasks"),
                new DashboardAction("HISTORY", "Task history", "#/volunteer/history"),
                new DashboardAction("NOTIFICATIONS", "Notifications", "#/notifications"));
    }

    @Override
    public Map<String, Object> getProfileDetails() {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("volunteerId", volunteerId);
        details.put("homeAreaId", homeAreaId);
        details.put("vehicleType", vehicleType.name());
        details.put("capacityItems", capacityItems);
        return details;
    }
}

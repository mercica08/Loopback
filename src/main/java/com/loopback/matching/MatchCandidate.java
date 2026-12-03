package com.loopback.matching;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import com.loopback.model.Urgency;

/** One open need of one active NGO, with everything the scoring rules look at. */
public record MatchCandidate(long needId, long ngoId, long ngoUserId, String orgName, Urgency urgency,
                             LocalDate neededBy, int remainingQuantity, int homeAreaId, Set<Integer> serviceAreaIds,
                             List<AvailabilityWindow> windows) {

    public boolean servesArea(int areaId) {
        return homeAreaId == areaId || serviceAreaIds.contains(areaId);
    }
}

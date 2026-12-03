package com.loopback.matching;

import java.util.List;
import java.util.Map;

import com.loopback.model.DonationSlot;
import com.loopback.model.PickupSource;

/**
 * The situation being matched: how much must be placed, where it physically is, and the donor's pickup times.
 * zoneByArea lets the rules say "same zone" without any map service (decision D6).
 */
public record MatchContext(int donationAreaId, int quantityToPlace, PickupSource source, List<DonationSlot> slots,
                           Map<Integer, String> zoneByArea, boolean allowSplit) {

    public String donationZone() {
        return zoneByArea.get(donationAreaId);
    }
}

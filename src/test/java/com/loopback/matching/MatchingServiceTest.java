package com.loopback.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.loopback.model.DonationSlot;
import com.loopback.model.PickupSource;
import com.loopback.model.PlanType;
import com.loopback.model.Urgency;

/** The matching rules need no database: plain inputs, plain outputs. This is also the worked example in the docs. */
class MatchingServiceTest {

    private static final Map<Integer, String> ZONES = Map.of(1, "SOUTH", 2, "SOUTH", 3, "CENTRAL", 4, "WEST");
    // 2026-11-10 is a Tuesday (ISO weekday 2)
    private static final LocalDate TUESDAY = LocalDate.of(2026, 11, 10);
    private static final DonationSlot AFTERNOON = new DonationSlot(1, 1, TUESDAY.atTime(15, 0), TUESDAY.atTime(17, 0));

    private static List<AvailabilityWindow> daily(int fromHour, int toHour) {
        return java.util.stream.IntStream.rangeClosed(1, 7)
                .mapToObj(d -> new AvailabilityWindow(d, LocalTime.of(fromHour, 0), LocalTime.of(toHour, 0))).toList();
    }

    private static MatchCandidate ngo(long id, Urgency u, int remaining, int home, Set<Integer> service, List<AvailabilityWindow> w) {
        return new MatchCandidate(id * 10, id, id + 100, "Org " + id, u, TUESDAY.plusDays(20), remaining, home, service, w);
    }

    private static MatchContext ctx(int toPlace, boolean split) {
        return new MatchContext(1, toPlace, PickupSource.DONOR, List.of(AFTERNOON), ZONES, split);
    }

    private final MatchingService service = new MatchingService();

    @Test
    void workedExample() {
        // 10 items in area 1 (SOUTH). Pickup Tuesday 15:00-17:00.
        MatchCandidate a = ngo(1, Urgency.HIGH, 10, 3, Set.of(2), daily(9, 19));      // area 3 CENTRAL, serves 2 (SOUTH)
        MatchCandidate b = ngo(2, Urgency.MEDIUM, 10, 1, Set.of(), daily(9, 19));     // home area 1: same area
        MatchCandidate c = ngo(3, Urgency.HIGH, 4, 4, Set.of(), daily(9, 12));        // area 4 WEST, mornings only

        List<ScoredCandidate> ranked = service.rank(ctx(10, false), List.of(a, b, c));

        // A: quantity 30 + urgency 25 + location 15 (same zone SOUTH via service area 2) + pickup 15 = 85
        // B: quantity 30 + urgency 15 + location 30 (serves the donation's area)          + pickup 15 = 90
        // C: quantity round(30*4/10)=12 + urgency 25 + location 0 + pickup 0 (mornings only)         = 37
        assertEquals(List.of(2L, 1L, 3L), ranked.stream().map(s -> s.candidate().ngoId()).toList());
        assertEquals(90, ranked.get(0).total());
        assertEquals(85, ranked.get(1).total());
        assertEquals(37, ranked.get(2).total());
        assertTrue(ranked.get(0).explanation().contains("location 30/30"));

        AllocationResult result = Allocator.allocate(ranked, ctx(10, false));
        assertTrue(result.found());
        assertEquals(PlanType.DIRECT, result.allocation().type());
        assertEquals(1, result.allocation().shares().size());
        assertEquals(2L, result.allocation().shares().get(0).candidate().candidate().ngoId());
        assertEquals(AFTERNOON, result.allocation().slot());
    }

    @Test
    void sameInputAlwaysGivesTheSameOrderAndTiesAreBrokenByNgoId() {
        MatchCandidate x = ngo(7, Urgency.MEDIUM, 10, 1, Set.of(), daily(9, 19));
        MatchCandidate y = ngo(5, Urgency.MEDIUM, 10, 1, Set.of(), daily(9, 19));
        List<Long> first = service.rank(ctx(10, false), List.of(x, y)).stream().map(s -> s.candidate().ngoId()).toList();
        List<Long> second = service.rank(ctx(10, false), List.of(y, x)).stream().map(s -> s.candidate().ngoId()).toList();
        assertEquals(List.of(5L, 7L), first);
        assertEquals(first, second);
    }

    @Test
    void splitIsUsedOnlyWhenTheDonorAllowsIt() {
        MatchCandidate a = ngo(1, Urgency.HIGH, 6, 1, Set.of(), daily(9, 19));
        MatchCandidate b = ngo(2, Urgency.MEDIUM, 6, 1, Set.of(), daily(9, 19));

        AllocationResult noSplit = Allocator.allocate(service.rank(ctx(10, false), List.of(a, b)), ctx(10, false));
        assertFalse(noSplit.found());
        assertTrue(noSplit.noMatchReason().contains("not allowed splitting"));

        AllocationResult split = Allocator.allocate(service.rank(ctx(10, true), List.of(a, b)), ctx(10, true));
        assertTrue(split.found());
        assertEquals(PlanType.VOLUNTEER_CONSOLIDATED, split.allocation().type());
        assertEquals(10, split.allocation().placed());
        assertEquals(List.of(6, 4), split.allocation().shares().stream().map(Allocation.Share::quantity).toList());
    }

    @Test
    void neverPlacesMoreThanThereIsOrMoreThanAnOrganisationNeeds() {
        MatchCandidate a = ngo(1, Urgency.HIGH, 3, 1, Set.of(), daily(9, 19));
        MatchCandidate b = ngo(2, Urgency.HIGH, 3, 1, Set.of(), daily(9, 19));
        AllocationResult r = Allocator.allocate(service.rank(ctx(10, true), List.of(a, b)), ctx(10, true));
        // only 6 of the 10 can be placed; the rest stays available. Nothing is over-allocated.
        assertTrue(r.found());
        assertEquals(6, r.allocation().placed());
        assertTrue(r.allocation().shares().stream().allMatch(s -> s.quantity() <= 3));
    }

    @Test
    void noCandidatesMeansNoMatchNotAnError() {
        AllocationResult r = Allocator.allocate(service.rank(ctx(5, true), Collections.emptyList()), ctx(5, true));
        assertFalse(r.found());
        assertNotNull(r.noMatchReason());
        assertNull(r.allocation());
    }

    @Test
    void anOrganisationThatCannotCollectInTimeIsNotChosenForADirectPickup() {
        MatchCandidate mornings = ngo(1, Urgency.HIGH, 10, 1, Set.of(), daily(8, 12));
        AllocationResult r = Allocator.allocate(service.rank(ctx(10, false), List.of(mornings)), ctx(10, false));
        assertFalse(r.found(), "its opening hours never overlap the donor's pickup time");
    }

    @Test
    void volunteerCustodyIgnoresOpeningHours() {
        MatchContext custody = new MatchContext(1, 4, PickupSource.VOLUNTEER_CUSTODY, List.of(), ZONES, false);
        MatchCandidate mornings = ngo(1, Urgency.LOW, 4, 1, Set.of(), daily(8, 12));
        AllocationResult r = Allocator.allocate(service.rank(custody, List.of(mornings)), custody);
        assertTrue(r.found());
        assertEquals(PlanType.LEFTOVER_REDISTRIBUTION, r.allocation().type());
        assertNull(r.allocation().slot());
    }

    @Test
    void pickupCompatibilityNeedsAtLeastThirtyMinutesOfOverlap() {
        DonationSlot slot = new DonationSlot(2, 1, TUESDAY.atTime(15, 0), TUESDAY.atTime(17, 0));
        assertTrue(PickupCompatibility.isCompatible(slot, List.of(new AvailabilityWindow(2, LocalTime.of(16, 0), LocalTime.of(20, 0)))));
        assertFalse(PickupCompatibility.isCompatible(slot, List.of(new AvailabilityWindow(2, LocalTime.of(16, 50), LocalTime.of(20, 0)))),
                "only 10 minutes of overlap");
        assertFalse(PickupCompatibility.isCompatible(slot, List.of(new AvailabilityWindow(3, LocalTime.of(9, 0), LocalTime.of(20, 0)))),
                "wrong weekday");
        assertTrue(PickupCompatibility.isCompatible(slot, List.of()), "no published hours means always available");
    }

    @Test
    void rulesNeverExceedTheirMaximumAndTotalIsAtMost100() {
        MatchCandidate best = ngo(1, Urgency.HIGH, 100, 1, Set.of(1), daily(0, 23));
        ScoredCandidate s = service.rank(ctx(10, false), List.of(best)).get(0);
        assertEquals(100, s.total());
        assertTrue(s.parts().stream().allMatch(p -> p.points() >= 0 && p.points() <= p.max()));
        assertEquals(LocalDateTime.of(2026, 11, 10, 15, 0), s.bestSlot().start());
    }
}

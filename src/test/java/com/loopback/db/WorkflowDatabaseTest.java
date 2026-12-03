package com.loopback.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.loopback.exception.BusinessException;
import com.loopback.exception.ValidationException;
import com.loopback.model.AccountStatus;
import com.loopback.model.DonationStatus;
import com.loopback.model.EventType;
import com.loopback.model.QuantitySnapshot;
import com.loopback.model.RecordStatus;
import com.loopback.model.RequestStatus;
import com.loopback.repository.RequestRepository.RequestRow;
import com.loopback.security.AuthUser;
import com.loopback.web.dto.AcceptRequestsInput;
import com.loopback.web.dto.CreateRequestInput;
import com.loopback.web.dto.UpdateDonationRequest;

/**
 * Whole workflows against the real MySQL database. Every test runs inside ONE transaction that is rolled back at
 * the end, so the demo data is never changed.
 */
@Tag("db")
class WorkflowDatabaseTest {

    private TestApp app;

    @BeforeEach
    void setUp() {
        app = new TestApp();
    }

    private void inRollback(Runnable body) {
        app.tx.runAndRollback(body);
    }

    private DonationStatus status(long donationId) {
        return app.donations.findById(donationId).orElseThrow().getStatus();
    }

    private QuantitySnapshot qty(long donationId) {
        return app.donations.quantities(donationId);
    }

    private long request(AuthUser ngo, long donationId, int quantity) {
        return app.requestService.create(ngo, donationId, new CreateRequestInput(quantity, null));
    }

    private BusinessException failure(Runnable r) {
        return assertThrows(BusinessException.class, r::run);
    }

    // ---- creating and requesting -----------------------------------------------------------------------------

    @Test
    void newDonationIsAvailableAndAudited() {
        inRollback(() -> {
            long id = app.newDonation(20, false);
            assertEquals(DonationStatus.AVAILABLE, status(id));
            assertEquals(20, qty(id).available());
            assertEquals(1, app.events.countByType(id, EventType.DONATION_CREATED));
            assertEquals(2, app.donations.findSlots(id).size());
        });
    }

    @Test
    void invalidDonationIsReportedFieldByField() {
        inRollback(() -> {
            var bad = new com.loopback.web.dto.CreateDonationRequest(null, "", null, "BROKEN", 0, null, 999, "", null, List.of());
            ValidationException v = assertThrows(ValidationException.class, () -> app.donationService.create(app.donor(), bad));
            assertTrue(v.getErrors().size() >= 5, "got " + v.getErrors());
        });
    }

    @Test
    void requestReservesStockAndMovesDonationToRequested() {
        inRollback(() -> {
            long id = app.newDonation(20, true);
            request(app.ngo(1), id, 8);
            assertEquals(DonationStatus.REQUESTED, status(id));
            QuantitySnapshot q = qty(id);
            assertEquals(8, q.held());
            assertEquals(12, q.available());
        });
    }

    @Test
    void cannotRequestMoreThanAvailableAcrossNgos() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            request(app.ngo(1), id, 6);
            BusinessException e = failure(() -> request(app.ngo(2), id, 5));
            assertEquals("OVER_ALLOCATION", e.getCode());
            request(app.ngo(2), id, 4);
            assertEquals(0, qty(id).available());
            assertEquals("OVER_ALLOCATION", failure(() -> request(app.ngo(3), id, 1)).getCode());
        });
    }

    @Test
    void singleNgoDonationRefusesASecondOrganisation() {
        inRollback(() -> {
            long id = app.newDonation(10, false);
            request(app.ngo(1), id, 3);
            assertEquals("SINGLE_NGO_ONLY", failure(() -> request(app.ngo(2), id, 3)).getCode());
        });
    }

    @Test
    void sameNgoCannotHoldTwoRequestsForOneDonation() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            request(app.ngo(1), id, 3);
            assertEquals("ALREADY_REQUESTED", failure(() -> request(app.ngo(1), id, 2)).getCode());
        });
    }

    @Test
    void rejectionReleasesStockAndReopensDonation() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 10);
            assertEquals(0, qty(id).available());
            app.requestService.reject(app.donor(), r, "Not suitable");
            assertEquals(10, qty(id).available());
            assertEquals(DonationStatus.AVAILABLE, status(id));
            assertEquals(1, app.events.countByType(id, EventType.RESERVATION_RELEASED));
        });
    }

    @Test
    void ngoCancelsOwnPendingRequestOnly() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 5);
            assertEquals("NOT_FOUND", failure(() -> app.requestService.cancel(app.ngo(2), r)).getCode());
            app.requestService.cancel(app.ngo(1), r);
            assertEquals(10, qty(id).available());
            assertEquals("ILLEGAL_STATE", failure(() -> app.requestService.cancel(app.ngo(1), r)).getCode());
        });
    }

    @Test
    void expiredRequestReleasesStockAndExpiryIsIdempotent() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 10);
            app.clock.advance(Duration.ofHours(71));
            assertEquals(0, app.requestService.expireDue());
            app.clock.advance(Duration.ofHours(2));
            assertTrue(app.requestService.expireDue() >= 1);
            assertEquals(RequestStatus.EXPIRED, app.requests.findById(r).orElseThrow().getStatus());
            assertEquals(10, qty(id).available());
            assertEquals(DonationStatus.AVAILABLE, status(id));
            assertEquals(0, app.requestService.expireDue(), "second run must do nothing");
            assertEquals(1, app.events.countByType(id, EventType.REQUEST_EXPIRED));
        });
    }

    // ---- editing / withdrawing -------------------------------------------------------------------------------

    @Test
    void donorCannotLowerQuantityBelowRequested() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            request(app.ngo(1), id, 6);
            var low = new UpdateDonationRequest("d", null, "addr", 5);
            assertEquals("QUANTITY_BELOW_COMMITTED", failure(() -> app.donationService.update(app.donor(), id, low)).getCode());
            app.donationService.update(app.donor(), id, new UpdateDonationRequest("d", null, "addr", 6));
            assertEquals(6, app.donations.findById(id).orElseThrow().getTotalQuantity());
        });
    }

    @Test
    void withdrawalNeedsNoActiveRequestsAndOwnership() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 4);
            assertEquals("NOT_FOUND", failure(() -> app.donationService.withdraw(app.otherDonor(), id)).getCode());
            assertEquals("WITHDRAWAL_NOT_ALLOWED", failure(() -> app.donationService.withdraw(app.donor(), id)).getCode());
            app.requestService.reject(app.donor(), r, null);
            app.donationService.withdraw(app.donor(), id);
            assertEquals(DonationStatus.WITHDRAWN, status(id));
            assertEquals("DONATION_CLOSED", failure(() -> request(app.ngo(2), id, 1)).getCode());
        });
    }

    // ---- direct plan, delivery ---------------------------------------------------------------------------------

    @Test
    void directPlanHappyPathEndsFullyDistributed() {
        inRollback(() -> {
            long id = app.newDonation(10, false);
            long r = request(app.ngo(1), id, 10);
            List<Long> planIds = app.planService.acceptRequests(app.donor(), id,
                    new AcceptRequestsInput(List.of(r), app.firstSlot(id), false));
            assertEquals(1, planIds.size());
            assertEquals(DonationStatus.COLLECTION_SCHEDULED, status(id));
            assertEquals(RequestStatus.ACCEPTED, app.requests.findById(r).orElseThrow().getStatus());

            long record = app.deliveryService.handoverDirect(app.donor(), planIds.get(0), 10);
            assertEquals(DonationStatus.COLLECTED, status(id));
            assertEquals(0, qty(id).delivered(), "nothing is delivered until the NGO confirms");

            assertEquals(RecordStatus.CONFIRMED, app.deliveryService.confirmReceipt(app.ngo(1), record, 10));
            assertEquals(DonationStatus.FULLY_DISTRIBUTED, status(id));
            assertEquals(RequestStatus.COMPLETED, app.requests.findById(r).orElseThrow().getStatus());
            assertEquals(com.loopback.model.PlanStatus.COMPLETED, app.plans.findById(planIds.get(0)).orElseThrow().getStatus());
            assertEquals(1, app.events.countByType(id, EventType.DONATION_FULLY_DISTRIBUTED));
        });
    }

    @Test
    void shortDeliveryReleasesTheDifference() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 10);
            long plan = app.planService.acceptRequests(app.donor(), id, new AcceptRequestsInput(List.of(r), app.firstSlot(id), false)).get(0);
            long record = app.deliveryService.handoverDirect(app.donor(), plan, 6);
            app.deliveryService.confirmReceipt(app.ngo(1), record, 6);
            assertEquals(RequestStatus.PARTIALLY_DELIVERED, app.requests.findById(r).orElseThrow().getStatus());
            QuantitySnapshot q = qty(id);
            assertEquals(6, q.delivered());
            // The 4 missing items are not lost: a recovery case opened and either they are free again or an
            // organisation has been offered them (held by a PENDING proposal). Never both, never neither.
            assertEquals(4, q.available() + q.held(), "the 4 missing items are free or offered again");
            assertEquals(1, app.recoveryRepo.findByDonation(id).size(), "one recovery case for the short delivery");
            assertEquals(com.loopback.model.RecoveryReason.SHORT_DELIVERY, app.recoveryRepo.findByDonation(id).get(0).reason());
            assertEquals(1, app.events.countByType(id, EventType.RECOVERY_OPENED));
        });
    }

    @Test
    void mismatchBecomesDisputeAndAdminSettlesIt() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 10);
            long plan = app.planService.acceptRequests(app.donor(), id, new AcceptRequestsInput(List.of(r), app.firstSlot(id), false)).get(0);
            long record = app.deliveryService.handoverDirect(app.donor(), plan, 10);
            assertEquals(RecordStatus.DISPUTED, app.deliveryService.confirmReceipt(app.ngo(1), record, 8));
            assertEquals(RequestStatus.ACCEPTED, app.requests.findById(r).orElseThrow().getStatus(), "stays held until settled");
            assertEquals(0, qty(id).delivered());
            assertEquals(1, app.deliveryService.listDisputes(true).stream().filter(d -> d.recordId() == record).count());

            assertEquals("NOT_FOUND",
                    failure(() -> app.deliveryService.confirmReceipt(app.ngo(2), record, 10)).getCode());
            app.deliveryService.resolveDispute(app.admin(), record, 9, "counted again");
            assertEquals(9, qty(id).delivered());
            assertEquals(RequestStatus.PARTIALLY_DELIVERED, app.requests.findById(r).orElseThrow().getStatus());
            assertEquals(0, app.deliveryService.listDisputes(true).stream().filter(d -> d.recordId() == record).count());
            assertEquals("ILLEGAL_STATE", failure(() -> app.deliveryService.resolveDispute(app.admin(), record, 9, null)).getCode());
        });
    }

    @Test
    void ngoCannotReceiveMoreThanAgreed() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 5);
            long plan = app.planService.acceptRequests(app.donor(), id, new AcceptRequestsInput(List.of(r), app.firstSlot(id), false)).get(0);
            long record = app.deliveryService.handoverDirect(app.donor(), plan, 5);
            assertEquals("INVALID_QUANTITY", failure(() -> app.deliveryService.confirmReceipt(app.ngo(1), record, 6)).getCode());
            // the same handover cannot be recorded twice
            assertEquals("ILLEGAL_STATE", failure(() -> app.deliveryService.handoverDirect(app.donor(), plan, 5)).getCode());
        });
    }

    // ---- volunteer plan ---------------------------------------------------------------------------------------

    @Test
    void volunteerConsolidatedPlanDeliversToTwoNgos() {
        inRollback(() -> {
            long id = app.newDonation(20, true);
            long r1 = request(app.ngo(1), id, 12);
            long r2 = request(app.ngo(2), id, 8);
            long plan = app.planService.acceptRequests(app.donor(), id,
                    new AcceptRequestsInput(List.of(r1, r2), app.firstSlot(id), true)).get(0);
            assertEquals(DonationStatus.ACCEPTED, status(id), "accepted but no volunteer yet");
            assertEquals(1, app.planService.openPlans().stream().filter(p -> p.planId() == plan).count());

            AuthUser vol = app.volunteer();
            app.planService.claim(vol, plan);
            assertEquals(DonationStatus.COLLECTION_SCHEDULED, status(id));
            assertEquals("ALREADY_ASSIGNED", failure(() -> app.planService.claim(app.as("divya.vol@demo.loopback.test"), plan)).getCode());
            assertEquals(0, app.planService.openPlans().stream().filter(p -> p.planId() == plan).count());

            app.planService.pickup(vol, plan, 18); // the volunteer found only 18 of the 20 agreed items
            assertEquals(DonationStatus.COLLECTED, status(id));
            app.planService.donorConfirmPickup(app.donor(), plan);
            app.planService.donorConfirmPickup(app.donor(), plan); // repeating is harmless

            long rec1 = app.deliveryService.handoverByVolunteer(vol, r1, 12);
            assertEquals("NOT_ENOUGH_CARRIED", failure(() -> app.deliveryService.handoverByVolunteer(vol, r2, 8)).getCode());
            long rec2 = app.deliveryService.handoverByVolunteer(vol, r2, 6);
            app.deliveryService.confirmReceipt(app.ngo(1), rec1, 12);
            assertEquals(DonationStatus.PARTIALLY_DISTRIBUTED, status(id));
            app.deliveryService.confirmReceipt(app.ngo(2), rec2, 6);
            assertEquals(RequestStatus.PARTIALLY_DELIVERED, app.requests.findById(r2).orElseThrow().getStatus());
            assertEquals(com.loopback.model.PlanStatus.COMPLETED, app.plans.findById(plan).orElseThrow().getStatus());
            assertTrue(app.plans.findActiveAssignment(plan).isEmpty());
            QuantitySnapshot q = qty(id);
            assertEquals(18, q.delivered());
            assertEquals(2, q.available() + q.held(), "the 2 items nobody received are free or offered again");
            assertEquals(1, app.recoveryRepo.findByDonation(id).size());
        });
    }

    @Test
    void volunteerRulesAreEnforced() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 10);
            long direct = app.planService.acceptRequests(app.donor(), id, new AcceptRequestsInput(List.of(r), app.firstSlot(id), false)).get(0);
            assertEquals("PLAN_NEEDS_VOLUNTEER_TYPE", failure(() -> app.planService.claim(app.volunteer(), direct)).getCode());

            long id2 = app.newDonation(40, true);
            long big = request(app.ngo(1), id2, 40);
            long plan2 = app.planService.acceptRequests(app.donor(), id2, new AcceptRequestsInput(List.of(big), app.firstSlot(id2), true)).get(0);
            assertEquals("TOO_MUCH_TO_CARRY", failure(() -> app.planService.claim(app.as("divya.vol@demo.loopback.test"), plan2)).getCode());
            app.planService.claim(app.volunteer(), plan2);
            // releasing before pickup makes it claimable again
            app.planService.release(app.volunteer(), plan2);
            assertEquals(1, app.planService.openPlans().stream().filter(p -> p.planId() == plan2).count());
            // an unrelated volunteer cannot report pickup
            assertEquals("NOT_FOUND", failure(() -> app.planService.pickup(app.as("divya.vol@demo.loopback.test"), plan2, 1)).getCode());
        });
    }

    // ---- access and privacy --------------------------------------------------------------------------------

    @Test
    void privateAddressIsHiddenUntilAccepted() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            assertTrue(app.donationService.browse(null, null).stream().allMatch(o -> o.pickupAddress() == null));
            assertNotNull(app.donationService.detail(app.donor(), id).donation().pickupAddress());
            long r = request(app.ngo(1), id, 5);
            assertEquals(null, app.donationService.detail(app.ngo(1), id).donation().pickupAddress());
            // another organisation browsing the open donation never sees the address
            assertEquals(null, app.donationService.detail(app.ngo(2), id).donation().pickupAddress());
            app.planService.acceptRequests(app.donor(), id, new AcceptRequestsInput(List.of(r), app.firstSlot(id), false));
            assertNotNull(app.donationService.detail(app.ngo(1), id).donation().pickupAddress());
            // once the donation is closed to new requests, an organisation with no request of its own sees nothing
            assertEquals("NOT_FOUND", failure(() -> app.donationService.detail(app.ngo(2), id)).getCode());
            assertEquals("NOT_FOUND", failure(() -> app.donationService.detail(app.otherDonor(), id)).getCode());
            assertEquals("NOT_FOUND", failure(() -> app.donationService.timeline(app.otherDonor(), id)).getCode());
        });
    }

    @Test
    void donorCannotAcceptSomeoneElsesDonation() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 5);
            assertEquals("NOT_FOUND", failure(() -> app.planService.acceptRequests(app.otherDonor(), id,
                    new AcceptRequestsInput(List.of(r), app.firstSlot(id), false))).getCode());
            assertEquals("NOT_FOUND", failure(() -> app.requestService.reject(app.otherDonor(), r, null)).getCode());
        });
    }

    @Test
    void cannotAcceptAnExpiredRequestOrAPastSlot() {
        inRollback(() -> {
            long id = app.newDonation(10, true);
            long r = request(app.ngo(1), id, 5);
            long slot = app.firstSlot(id);
            app.clock.advance(Duration.ofHours(27)); // the first pickup window (ends after 26 h) is over
            assertEquals("SLOT_PAST", failure(() -> app.planService.acceptRequests(app.donor(), id,
                    new AcceptRequestsInput(List.of(r), slot, false))).getCode());

            // a donation whose pickup window is far away: the request itself runs out after 72 h
            var start = java.time.LocalDateTime.now(app.clock).plusDays(6).withNano(0);
            long far = app.donationService.create(app.donor(), new com.loopback.web.dto.CreateDonationRequest(1, "Far", null,
                    "GOOD", 10, true, 1, "Street 1", null, List.of(new com.loopback.web.dto.SlotInput(start, start.plusHours(2)))));
            long r2 = request(app.ngo(2), far, 5);
            long farSlot = app.firstSlot(far);
            app.clock.advance(Duration.ofHours(73)); // more than 72 h after the request was made
            assertEquals("REQUEST_EXPIRED", failure(() -> app.planService.acceptRequests(app.donor(), far,
                    new AcceptRequestsInput(List.of(r2), farSlot, false))).getCode());
        });
    }

    // ---- accounts, needs --------------------------------------------------------------------------------------

    @Test
    void adminApprovesAndSuspendsAccounts() {
        inRollback(() -> {
            long pendingId = app.users.findAuthRow("newhorizon.ngo@demo.loopback.test").orElseThrow().userId();
            assertTrue(app.adminService.listByStatus("PENDING").stream().anyMatch(a -> a.userId() == pendingId));
            app.adminService.decide(app.admin(), pendingId, "approve");
            assertEquals(AccountStatus.ACTIVE, app.users.findAuthRow("newhorizon.ngo@demo.loopback.test").orElseThrow().status());
            assertEquals("ILLEGAL_STATE", failure(() -> app.adminService.decide(app.admin(), pendingId, "approve")).getCode());
            app.adminService.decide(app.admin(), pendingId, "suspend");
            assertEquals(AccountStatus.SUSPENDED, app.users.findStatus(pendingId).orElseThrow());
            app.adminService.decide(app.admin(), pendingId, "reactivate");
            assertEquals(AccountStatus.ACTIVE, app.users.findStatus(pendingId).orElseThrow());
            assertEquals("ADMIN_PROTECTED", failure(() -> app.adminService.decide(app.admin(), app.admin().userId(), "suspend")).getCode());
            assertEquals("INVALID_ACTION", failure(() -> app.adminService.decide(app.admin(), pendingId, "explode")).getCode());
        });
    }

    @Test
    void needsAreTrackedAndLinkedToRequests() {
        inRollback(() -> {
            long id = app.newDonation(30, true);
            long need = app.needService.create(app.ngo(1), new com.loopback.web.dto.CreateNeedRequest(1, "notebooks", 10, "HIGH",
                    java.time.LocalDate.now().plusDays(10)));
            assertEquals("MORE_THAN_NEEDED", failure(() -> app.requestService.create(app.ngo(1), id, new CreateRequestInput(11, need))).getCode());
            app.requestService.create(app.ngo(1), id, new CreateRequestInput(10, need));
            assertEquals(0, app.needs.findById(need).orElseThrow().remainingQuantity());
            assertEquals("INVALID_NEED", failure(() -> app.requestService.create(app.ngo(2), id, new CreateRequestInput(1, need))).getCode());
        });
    }

    @Test
    void timelineTellsTheWholeStory() {
        inRollback(() -> {
            long id = app.newDonation(10, false);
            long r = request(app.ngo(1), id, 10);
            long plan = app.planService.acceptRequests(app.donor(), id, new AcceptRequestsInput(List.of(r), app.firstSlot(id), false)).get(0);
            long rec = app.deliveryService.handoverDirect(app.donor(), plan, 10);
            app.deliveryService.confirmReceipt(app.ngo(1), rec, 10);
            List<String> types = app.donationService.timeline(app.donor(), id).stream().map(e -> e.type()).toList();
            for (String t : List.of("DONATION_CREATED", "REQUEST_CREATED", "PLAN_PROPOSED", "REQUEST_ACCEPTED", "PLAN_APPROVED",
                    "DELIVERY_RECORDED", "DELIVERY_CONFIRMED", "STATUS_CHANGED", "DONATION_FULLY_DISTRIBUTED")) {
                assertTrue(types.contains(t), "timeline is missing " + t + ": " + types);
            }
            assertFalse(types.isEmpty());
        });
    }
}

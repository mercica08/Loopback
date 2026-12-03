package com.loopback.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.loopback.exception.BusinessException;
import com.loopback.model.CaseStatus;
import com.loopback.model.DonationStatus;
import com.loopback.model.EventType;
import com.loopback.model.PickupPlan;
import com.loopback.model.PickupSource;
import com.loopback.model.PlanStatus;
import com.loopback.model.PlanType;
import com.loopback.model.QuantitySnapshot;
import com.loopback.model.RecoveryCase;
import com.loopback.model.RecoveryReason;
import com.loopback.model.RequestOrigin;
import com.loopback.model.RequestStatus;
import com.loopback.security.AuthUser;
import com.loopback.service.RecoveryEngine;
import com.loopback.web.dto.AcceptRequestsInput;
import com.loopback.web.dto.CreateDonationRequest;
import com.loopback.web.dto.CreateNeedRequest;
import com.loopback.web.dto.CreateRequestInput;
import com.loopback.web.dto.SlotInput;

/**
 * The Recovery Engine against the real MySQL database. Category 6 ("Other Reusable Supplies") has no needs in the demo
 * data, so each test creates exactly the needs it wants and the outcome is predictable. Everything is rolled back.
 */
@Tag("db")
class RecoveryDatabaseTest {

    private static final int CATEGORY = 6;
    private TestApp app;

    @BeforeEach
    void setUp() {
        app = new TestApp();
    }

    private void inRollback(Runnable body) {
        app.tx.runAndRollback(body);
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    /** Pickup times at 15:00 and 11:00 on the next days: inside every demo organisation's opening hours. */
    private long donation(int quantity, boolean split) {
        LocalDate tomorrow = LocalDate.now(app.clock).plusDays(1);
        return app.donationService.create(app.donor(), new CreateDonationRequest(CATEGORY, "Recovery test items", "test", "GOOD",
                quantity, split, 1, "12 Test Street, Adyar", "Keep dry",
                List.of(new SlotInput(tomorrow.atTime(15, 0), tomorrow.atTime(17, 0)),
                        new SlotInput(tomorrow.plusDays(1).atTime(11, 0), tomorrow.plusDays(1).atTime(13, 0)))));
    }

    private long need(AuthUser ngo, int quantity, String urgency) {
        return app.needService.create(ngo, new CreateNeedRequest(CATEGORY, "test need", quantity, urgency,
                LocalDate.now(app.clock).plusDays(30)));
    }

    private long request(AuthUser ngo, long donationId, int quantity) {
        return app.requestService.create(ngo, donationId, new CreateRequestInput(quantity, null));
    }

    /** NGO 1 asks for everything and the donor accepts: a DIRECT plan. Returns {requestId, planId}. */
    private long[] acceptedDirect(long donationId, AuthUser ngo, int quantity) {
        long r = request(ngo, donationId, quantity);
        long plan = app.planService.acceptRequests(app.donor(), donationId,
                new AcceptRequestsInput(List.of(r), app.firstSlot(donationId), false)).get(0);
        return new long[] {r, plan};
    }

    private DonationStatus status(long id) {
        return app.donations.findById(id).orElseThrow().getStatus();
    }

    private QuantitySnapshot qty(long id) {
        return app.donations.quantities(id);
    }

    private RecoveryCase theCase(long donationId) {
        List<RecoveryCase> cases = app.recoveryRepo.findByDonation(donationId);
        assertEquals(1, cases.size(), "exactly one recovery case");
        return cases.get(0);
    }

    private BusinessException failure(Runnable r) {
        return assertThrows(BusinessException.class, r::run);
    }

    private List<com.loopback.model.DonationRequest> recoveryRequests(long donationId) {
        return app.requests.findByDonationAndStatus(donationId, RequestStatus.PENDING).stream()
                .filter(r -> r.getOrigin() == RequestOrigin.RECOVERY_PROPOSAL).toList();
    }

    // ---- scenario 3: the original NGO fails to collect and the donation is recovered -----------------------

    @Test
    void failedCollectionIsRecoveredByAnotherOrganisation() {
        inRollback(() -> {
            long id = donation(10, false);
            need(app.ngo(2), 10, "HIGH");
            long[] rp = acceptedDirect(id, app.ngo(1), 10);

            app.recoveryEngine.reportFailure(app.donor(), rp[0], "Organisation never came");

            // the donation is NOT cancelled; the failure is recorded and a proposal exists
            assertEquals(RequestStatus.COLLECTION_FAILED, app.requests.findById(rp[0]).orElseThrow().getStatus());
            assertEquals(PlanStatus.FAILED, app.plans.findById(rp[1]).orElseThrow().getStatus());
            assertEquals(DonationStatus.REQUESTED, status(id), "a proposal is waiting for answers");
            RecoveryCase c = theCase(id);
            assertEquals(RecoveryReason.COLLECTION_FAILED, c.reason());
            assertEquals(CaseStatus.PLAN_PROPOSED, c.status());
            List<com.loopback.model.DonationRequest> offers = recoveryRequests(id);
            assertEquals(1, offers.size());
            assertEquals(2, offers.get(0).getNgoId());
            assertEquals(10, offers.get(0).getQuantity());
            assertEquals(10, qty(id).held(), "the offered quantity is reserved, so it cannot be offered twice");
            assertEquals(0, qty(id).available());

            // nothing about the donor's arrangements changed yet: the proposal is only PROPOSED
            PickupPlan proposed = app.plans.findById(offers.get(0).getPlanId()).orElseThrow();
            assertEquals(PlanStatus.PROPOSED, proposed.getStatus());
            assertEquals(PlanType.DIRECT, proposed.getType());

            // the donor cannot approve before the organisation agreed
            assertEquals("NGO_NOT_AGREED", failure(() -> app.proposalService.donorApprove(app.donor(), proposed.getId())).getCode());
            app.proposalService.ngoAgree(app.ngo(2), offers.get(0).getId());
            app.proposalService.donorApprove(app.donor(), proposed.getId());
            app.proposalService.donorApprove(app.donor(), proposed.getId()); // repeating is harmless

            assertEquals(CaseStatus.RESOLVED, theCase(id).status());
            assertEquals(DonationStatus.COLLECTION_SCHEDULED, status(id), "a direct plan is scheduled as soon as it is approved");

            // and the donation finishes normally
            long record = app.deliveryService.handoverDirect(app.donor(), proposed.getId(), 10);
            app.deliveryService.confirmReceipt(app.ngo(2), record, 10);
            assertEquals(DonationStatus.FULLY_DISTRIBUTED, status(id));

            // the history tells the whole story, in order
            assertEquals(1, app.events.countByType(id, EventType.COLLECTION_FAILED));
            assertEquals(1, app.events.countByType(id, EventType.RECOVERY_OPENED));
            assertEquals(1, app.events.countByType(id, EventType.RECOVERY_ATTEMPTED));
            assertEquals(1, app.events.countByType(id, EventType.RECOVERY_RESOLVED));
        });
    }

    // ---- scenario 12: no immediate match keeps the donation active ------------------------------------------

    @Test
    void noMatchKeepsTheDonationActiveAndEligibleForLaterMatching() {
        inRollback(() -> {
            long id = donation(10, false);
            long[] rp = acceptedDirect(id, app.ngo(1), 10);

            app.recoveryEngine.reportFailure(app.donor(), rp[0], "No answer");

            assertEquals(DonationStatus.RECOVERY_PENDING, status(id));
            assertEquals(10, qty(id).available(), "the released stock is free again");
            RecoveryCase c = theCase(id);
            assertEquals(CaseStatus.OPEN, c.status());
            var attempts = app.recoveryRepo.findAttempts(c.id());
            assertEquals(1, attempts.size());
            assertEquals("NO_MATCH", attempts.get(0).outcome());
            assertEquals(1, app.events.countByType(id, EventType.RECOVERY_NO_MATCH));

            // other organisations can still ask for it (the donation is open for requests)
            long r2 = request(app.ngo(3), id, 10);
            assertEquals(DonationStatus.REQUESTED, status(id));
            assertEquals(10, qty(id).held());
            assertEquals(RequestStatus.PENDING, app.requests.findById(r2).orElseThrow().getStatus());
        });
    }

    @Test
    void aNewNeedAutomaticallyReMatchesAWaitingCase() {
        inRollback(() -> {
            long id = donation(10, false);
            long[] rp = acceptedDirect(id, app.ngo(1), 10);
            app.recoveryEngine.reportFailure(app.donor(), rp[0], "No answer");
            assertEquals(CaseStatus.OPEN, theCase(id).status());

            need(app.ngo(3), 10, "MEDIUM"); // posting the need triggers a new attempt

            RecoveryCase c = theCase(id);
            assertEquals(CaseStatus.PLAN_PROPOSED, c.status());
            var attempts = app.recoveryRepo.findAttempts(c.id());
            assertEquals(2, attempts.size());
            assertEquals("NEW_NEED_POSTED", attempts.get(1).triggeredBy());
            assertEquals("PLAN_PROPOSED", attempts.get(1).outcome());
            assertNotNull(attempts.get(1).rankingDetails(), "the ranking is stored so the decision can be explained");
            assertTrue(attempts.get(1).rankingDetails().contains("explanation"));
        });
    }

    // ---- scenario 10: duplicate events create no duplicate records ------------------------------------------

    @Test
    void reportingTheSameFailureTwiceCreatesNothingNew() {
        inRollback(() -> {
            long id = donation(10, false);
            need(app.ngo(2), 10, "HIGH");
            long[] rp = acceptedDirect(id, app.ngo(1), 10);

            long first = app.recoveryEngine.reportFailure(app.donor(), rp[0], "Not collected");
            long second = app.recoveryEngine.reportFailure(app.donor(), rp[0], "Not collected");
            long third = app.recoveryEngine.reportFailure(app.admin(), rp[0], "Not collected");

            assertEquals(first, second);
            assertEquals(first, third);
            assertEquals(1, app.recoveryRepo.findByDonation(id).size());
            assertEquals(1, app.events.countByType(id, EventType.COLLECTION_FAILED));
            assertEquals(1, app.events.countByType(id, EventType.RECOVERY_OPENED));
            assertEquals(1, recoveryRequests(id).size(), "still exactly one offer");
            assertEquals(10, qty(id).held());

            // asking the engine to attempt again while a proposal is waiting does nothing
            assertFalse(app.recoveryEngine.attempt(first, com.loopback.model.RecoveryTrigger.ADMIN_MANUAL));
            assertEquals(1, app.recoveryRepo.findAttempts(first).size());
            assertEquals(1, recoveryRequests(id).size());
        });
    }

    // ---- split plan: several organisations, one volunteer ---------------------------------------------------

    @Test
    void splitRecoveryUsesOneVolunteerAndNeverExceedsTheQuantity() {
        inRollback(() -> {
            long id = donation(10, true);
            need(app.ngo(2), 6, "HIGH");
            need(app.ngo(3), 6, "MEDIUM");
            long[] rp = acceptedDirect(id, app.ngo(1), 10);

            app.recoveryEngine.reportFailure(app.donor(), rp[0], "Not collected");

            List<com.loopback.model.DonationRequest> offers = recoveryRequests(id);
            assertEquals(2, offers.size(), "no single organisation needs 10, so the donation is split");
            assertEquals(10, offers.stream().mapToInt(com.loopback.model.DonationRequest::getQuantity).sum());
            // Organisation 3 serves the donation's own area (location 30/30), so it ranks first and takes 6;
            // organisation 2 is in another area and takes the remaining 4.
            assertEquals(4, offers.stream().filter(o -> o.getNgoId() == 2).findFirst().orElseThrow().getQuantity());
            assertEquals(6, offers.stream().filter(o -> o.getNgoId() == 3).findFirst().orElseThrow().getQuantity());
            long planId = offers.get(0).getPlanId();
            PickupPlan plan = app.plans.findById(planId).orElseThrow();
            assertEquals(PlanType.VOLUNTEER_CONSOLIDATED, plan.getType());
            assertEquals(0, qty(id).available());

            app.proposalService.ngoAgree(app.ngo(2), offers.stream().filter(o -> o.getNgoId() == 2).findFirst().orElseThrow().getId());
            assertEquals("NGO_NOT_AGREED", failure(() -> app.proposalService.donorApprove(app.donor(), planId)).getCode(),
                    "the donor can approve only when every organisation has agreed");
            app.proposalService.ngoAgree(app.ngo(3), offers.stream().filter(o -> o.getNgoId() == 3).findFirst().orElseThrow().getId());
            app.proposalService.donorApprove(app.donor(), planId);

            AuthUser vol = app.volunteer();
            app.planService.claim(vol, planId);
            app.planService.pickup(vol, planId, 10);
            for (var o : offers) {
                long rec = app.deliveryService.handoverByVolunteer(vol, o.getId(), o.getQuantity());
                app.deliveryService.confirmReceipt(app.ngo((int) o.getNgoId()), rec, o.getQuantity());
            }
            assertEquals(DonationStatus.FULLY_DISTRIBUTED, status(id));
        });
    }

    // ---- refusals --------------------------------------------------------------------------------------------

    @Test
    void donorDeclinesAndNothingChanges() {
        inRollback(() -> {
            long id = donation(10, false);
            need(app.ngo(2), 10, "HIGH");
            long[] rp = acceptedDirect(id, app.ngo(1), 10);
            app.recoveryEngine.reportFailure(app.donor(), rp[0], "Not collected");
            long offer = recoveryRequests(id).get(0).getId();
            long planId = recoveryRequests(id).get(0).getPlanId();
            app.proposalService.ngoAgree(app.ngo(2), offer);

            app.proposalService.donorDecline(app.donor(), planId, "I prefer to wait");
            app.proposalService.donorDecline(app.donor(), planId, null); // repeating is harmless

            assertEquals(PlanStatus.CANCELLED, app.plans.findById(planId).orElseThrow().getStatus());
            assertEquals(RequestStatus.REJECTED, app.requests.findById(offer).orElseThrow().getStatus());
            assertEquals(10, qty(id).available());
            assertEquals(0, qty(id).held());
            assertEquals(DonationStatus.RECOVERY_PENDING, status(id), "the donation stays active");
            assertEquals(CaseStatus.OPEN, theCase(id).status());
            // the organisation the donor refused is not offered the same donation again
            app.recoveryEngine.attempt(theCase(id).id(), com.loopback.model.RecoveryTrigger.ADMIN_MANUAL);
            assertEquals(0, recoveryRequests(id).size());
        });
    }

    @Test
    void organisationDeclinesAndTheNextOneIsOffered() {
        inRollback(() -> {
            long id = donation(10, false);
            need(app.ngo(2), 10, "HIGH");
            need(app.ngo(3), 10, "LOW");
            long[] rp = acceptedDirect(id, app.ngo(1), 10);
            app.recoveryEngine.reportFailure(app.donor(), rp[0], "Not collected");
            var first = recoveryRequests(id).get(0);
            assertEquals(2, first.getNgoId(), "the more urgent need ranks first");

            app.proposalService.ngoDecline(app.ngo(2), first.getId(), "We cannot take it");

            var next = recoveryRequests(id);
            assertEquals(1, next.size());
            assertEquals(3, next.get(0).getNgoId());
            assertEquals(10, qty(id).held(), "never more than the quantity is held");
            assertEquals(2, app.recoveryRepo.findAttempts(theCase(id).id()).size());
        });
    }

    // ---- scenario 4 (recovery side): an expired offer releases its quantity --------------------------------

    @Test
    void anOfferNobodyAnswersExpiresAndReleasesItsQuantity() {
        inRollback(() -> {
            long id = donation(10, false);
            need(app.ngo(2), 10, "HIGH");
            long[] rp = acceptedDirect(id, app.ngo(1), 10);
            app.recoveryEngine.reportFailure(app.donor(), rp[0], "Not collected");
            var offer = recoveryRequests(id).get(0);

            app.clock.advance(Duration.ofHours(73));
            app.recoveryEngine.sweep(false);
            app.recoveryEngine.sweep(false); // running it again changes nothing

            assertEquals(RequestStatus.EXPIRED, app.requests.findById(offer.getId()).orElseThrow().getStatus());
            assertEquals(PlanStatus.CANCELLED, app.plans.findById(offer.getPlanId()).orElseThrow().getStatus());
            assertEquals(10, qty(id).available() + qty(id).held());
            assertTrue(status(id) == DonationStatus.RECOVERY_PENDING || status(id) == DonationStatus.REQUESTED);
            assertFalse(app.recoveryRepo.findByDonation(id).stream().anyMatch(x -> x.status() == CaseStatus.CLOSED));
        });
    }

    // ---- automatic detection: an overdue plan fails and recovery starts ------------------------------------

    @Test
    void anOverduePlanFailsAutomaticallyAndStartsRecovery() {
        inRollback(() -> {
            long id = donation(10, false);
            long[] rp = acceptedDirect(id, app.ngo(1), 10);

            app.clock.advance(Duration.ofHours(100)); // well past the slot end plus the 24-hour grace period
            RecoveryEngine.SweepResult result = app.recoveryEngine.sweep(false);
            assertTrue(result.failedPlans() >= 1);

            assertEquals(PlanStatus.FAILED, app.plans.findById(rp[1]).orElseThrow().getStatus());
            assertEquals(RequestStatus.COLLECTION_FAILED, app.requests.findById(rp[0]).orElseThrow().getStatus());
            assertEquals(1, app.recoveryRepo.findByDonation(id).size());
            assertEquals(DonationStatus.RECOVERY_PENDING, status(id));
            app.recoveryEngine.sweep(false);
            assertEquals(1, app.recoveryRepo.findByDonation(id).size(), "a second sweep opens nothing new");
            assertEquals(1, app.events.countByType(id, EventType.COLLECTION_FAILED));
        });
    }

    // ---- short delivery with a volunteer holding the rest ---------------------------------------------------

    @Test
    void leftoverItemsHeldByAVolunteerAreRedistributed() {
        inRollback(() -> {
            long id = donation(10, true);
            need(app.ngo(2), 4, "HIGH");
            long r = request(app.ngo(1), id, 10);
            long plan = app.planService.acceptRequests(app.donor(), id,
                    new AcceptRequestsInput(List.of(r), app.firstSlot(id), true)).get(0);
            AuthUser vol = app.volunteer();
            app.planService.claim(vol, plan);
            app.planService.pickup(vol, plan, 10);
            long rec = app.deliveryService.handoverByVolunteer(vol, r, 6);
            app.deliveryService.confirmReceipt(app.ngo(1), rec, 6);

            RecoveryCase c = theCase(id);
            assertEquals(RecoveryReason.SHORT_DELIVERY, c.reason());
            assertEquals(4, c.quantityReleased());
            var offer = recoveryRequests(id).get(0);
            assertEquals(2, offer.getNgoId());
            PickupPlan leftover = app.plans.findById(offer.getPlanId()).orElseThrow();
            assertEquals(PlanType.LEFTOVER_REDISTRIBUTION, leftover.getType());
            assertEquals(PickupSource.VOLUNTEER_CUSTODY, leftover.getSource());

            app.proposalService.ngoAgree(app.ngo(2), offer.getId());
            app.proposalService.donorApprove(app.donor(), leftover.getId());
            assertEquals(PlanStatus.COLLECTED, app.plans.findById(leftover.getId()).orElseThrow().getStatus());
            app.planService.claim(vol, leftover.getId());
            long rec2 = app.deliveryService.handoverByVolunteer(vol, offer.getId(), 4);
            app.deliveryService.confirmReceipt(app.ngo(2), rec2, 4);
            assertEquals(DonationStatus.FULLY_DISTRIBUTED, status(id));
        });
    }

    // ---- never offered twice ---------------------------------------------------------------------------------

    @Test
    void quantityOfferedToOneOrganisationCannotBeRequestedByAnother() {
        inRollback(() -> {
            long id = donation(10, true);
            need(app.ngo(2), 10, "HIGH");
            long[] rp = acceptedDirect(id, app.ngo(1), 10);
            app.recoveryEngine.reportFailure(app.donor(), rp[0], "Not collected");
            assertEquals(0, qty(id).available());
            assertEquals("OVER_ALLOCATION", failure(() -> request(app.ngo(3), id, 4)).getCode());
        });
    }

    // ---- scenario 9: withdrawing while in recovery ----------------------------------------------------------

    @Test
    void donorMayWithdrawWhileWaitingInRecovery() {
        inRollback(() -> {
            long id = donation(10, false);
            long[] rp = acceptedDirect(id, app.ngo(1), 10);
            app.recoveryEngine.reportFailure(app.donor(), rp[0], "Not collected");
            assertEquals(DonationStatus.RECOVERY_PENDING, status(id));

            app.donationService.withdraw(app.donor(), id);

            assertEquals(DonationStatus.WITHDRAWN, status(id));
            assertEquals(CaseStatus.CLOSED, theCase(id).status());
        });
    }

    // ---- scenario 11: only the right people may act ---------------------------------------------------------

    @Test
    void unauthorisedUsersCannotTouchRecovery() {
        inRollback(() -> {
            long id = donation(10, false);
            need(app.ngo(2), 10, "HIGH");
            long[] rp = acceptedDirect(id, app.ngo(1), 10);

            assertEquals("NOT_FOUND", failure(() -> app.recoveryEngine.reportFailure(app.otherDonor(), rp[0], "x")).getCode());
            assertEquals("NOT_FOUND", failure(() -> app.recoveryEngine.reportFailure(app.ngo(3), rp[0], "x")).getCode());
            assertEquals("NOT_FOUND", failure(() -> app.recoveryEngine.reportFailure(app.volunteer(), rp[0], "x")).getCode());
            assertEquals(RequestStatus.ACCEPTED, app.requests.findById(rp[0]).orElseThrow().getStatus());

            app.recoveryEngine.reportFailure(app.ngo(1), rp[0], "We cannot collect"); // the organisation itself may
            var offer = recoveryRequests(id).get(0);
            assertEquals("NOT_FOUND", failure(() -> app.proposalService.ngoAgree(app.ngo(3), offer.getId())).getCode());
            assertEquals("NOT_FOUND", failure(() -> app.proposalService.donorApprove(app.otherDonor(), offer.getPlanId())).getCode());
            assertEquals("NOT_FOUND", failure(() -> app.proposalService.donorDecline(app.otherDonor(), offer.getPlanId(), null)).getCode());
            assertEquals("NOT_FOUND", failure(() -> app.recoveryEngine.casesForDonation(app.otherDonor(), id)).getCode());
        });
    }

    @Test
    void onlyAcceptedRequestsCanFail() {
        inRollback(() -> {
            long id = donation(10, false);
            long r = request(app.ngo(1), id, 10);
            assertEquals("ILLEGAL_STATE", failure(() -> app.recoveryEngine.reportFailure(app.donor(), r, "x")).getCode());
            assertEquals(0, app.recoveryRepo.findByDonation(id).size());
        });
    }
}

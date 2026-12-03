package com.loopback.db;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import com.loopback.config.TxRunner;
import com.loopback.model.Role;
import com.loopback.model.User;
import com.loopback.model.RecipientOrganization;
import com.loopback.model.Volunteer;
import com.loopback.repository.DeliveryRepository;
import com.loopback.repository.DonationRepository;
import com.loopback.repository.EventRepository;
import com.loopback.repository.NeedRepository;
import com.loopback.repository.NotificationRepository;
import com.loopback.repository.PlanRepository;
import com.loopback.repository.ReferenceRepository;
import com.loopback.repository.RecoveryRepository;
import com.loopback.repository.RequestRepository;
import com.loopback.repository.UserRepository;
import com.loopback.security.AuthUser;
import com.loopback.service.AdminService;
import com.loopback.service.DeliveryService;
import com.loopback.service.DonationService;
import com.loopback.service.DonationStatusService;
import com.loopback.service.InAppNotifier;
import com.loopback.service.NeedService;
import com.loopback.service.NotificationService;
import com.loopback.service.PlanService;
import com.loopback.matching.MatchingService;
import com.loopback.service.ProposalService;
import com.loopback.service.RecoveryEngine;
import com.loopback.service.RequestService;
import com.loopback.web.dto.CreateDonationRequest;
import com.loopback.web.dto.SlotInput;

/** Builds the real repositories and services by hand (no Spring Boot), for the database tests. */
final class TestApp {

    final DataSource ds = DbTestSupport.dataSource();
    final JdbcTemplate jdbc = new JdbcTemplate(ds);
    final MutableClock clock = new MutableClock(ZoneId.of("Asia/Kolkata"));
    final TxRunner tx = new TxRunner(new DataSourceTransactionManager(ds));

    final UserRepository users = new UserRepository(jdbc);
    final DonationRepository donations = new DonationRepository(jdbc);
    final RequestRepository requests = new RequestRepository(jdbc);
    final PlanRepository plans = new PlanRepository(jdbc);
    final DeliveryRepository deliveryRepo = new DeliveryRepository(jdbc);
    final EventRepository events = new EventRepository(jdbc);
    final NeedRepository needs = new NeedRepository(jdbc);
    final ReferenceRepository reference = new ReferenceRepository(jdbc);

    final NotificationService notifications = new NotificationService(
            List.of(new InAppNotifier(new NotificationRepository(jdbc))), new NotificationRepository(jdbc), users);
    final RecoveryRepository recoveryRepo = new RecoveryRepository(jdbc);
    final DonationStatusService statusService = new DonationStatusService(donations, requests, events, recoveryRepo);
    final RequestService requestService = new RequestService(donations, requests, needs, events, users, statusService,
            notifications, tx, clock, 72);
    final RecoveryEngine recoveryEngine = new RecoveryEngine(donations, requests, plans, recoveryRepo, events, users,
            statusService, notifications, requestService, new MatchingService(), tx, clock, 72, 60);
    final ProposalService proposalService = new ProposalService(donations, requests, plans, recoveryRepo, events, users,
            statusService, notifications, recoveryEngine, tx, clock);
    final DonationService donationService = new DonationService(donations, requests, plans, events, reference,
            statusService, tx, clock, recoveryEngine);
    final PlanService planService = new PlanService(donations, requests, plans, events, users, statusService,
            notifications, tx, clock, 24);
    final DeliveryService deliveryService = new DeliveryService(donations, requests, plans, deliveryRepo, events, users,
            statusService, notifications, tx, clock, recoveryEngine);
    final AdminService adminService = new AdminService(users, notifications, tx, clock);
    final NeedService needService = new NeedService(needs, reference, tx, clock, recoveryEngine);

    /** Signs in a demo account the way the login would (same data the token carries). */
    AuthUser as(String email) {
        long id = users.findAuthRow(email).orElseThrow().userId();
        User u = users.findById(id).orElseThrow();
        Long ngoId = u instanceof RecipientOrganization n ? n.getNgoId() : null;
        Long volId = u instanceof Volunteer v ? v.getVolunteerId() : null;
        return new AuthUser(u.getId(), u.getRole(), u.getFullName(), ngoId, volId);
    }

    AuthUser donor() {
        return as("priya.donor@demo.loopback.test");
    }

    AuthUser otherDonor() {
        return as("karthik.donor@demo.loopback.test");
    }

    AuthUser admin() {
        return as("admin@demo.loopback.test");
    }

    AuthUser ngo(int n) {
        return as(new String[] {"asha", "bright", "kalvi", "anbu"}[n - 1] + ".ngo@demo.loopback.test");
    }

    AuthUser volunteer() {
        return as("arun.vol@demo.loopback.test");
    }

    CreateDonationRequest donationInput(int quantity, boolean split) {
        LocalDateTime start = LocalDateTime.now(clock).plusDays(1).withNano(0);
        return new CreateDonationRequest(1, "Test notebooks", "test", "GOOD", quantity, split, 1, "12 Test Street, Adyar",
                "Keep dry", List.of(new SlotInput(start, start.plusHours(2)), new SlotInput(start.plusDays(1), start.plusDays(1).plusHours(2))));
    }

    /** Creates a donation for the demo donor and returns its id. */
    long newDonation(int quantity, boolean split) {
        return donationService.create(donor(), donationInput(quantity, split));
    }

    long firstSlot(long donationId) {
        return donations.findSlots(donationId).get(0).id();
    }

    static boolean isRole(AuthUser u, Role r) {
        return u.role() == r;
    }
}

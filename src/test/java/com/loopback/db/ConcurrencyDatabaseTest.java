package com.loopback.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.loopback.exception.BusinessException;
import com.loopback.model.EventType;
import com.loopback.model.QuantitySnapshot;
import com.loopback.model.RequestStatus;
import com.loopback.web.dto.CreateRequestInput;

/**
 * Real races: several threads hit the same donation at the same instant, each with its own database connection.
 *
 * These tests COMMIT their data (a race cannot be rolled back), so they leave extra rows behind. They only run when
 * you set the environment variable LOOPBACK_ALLOW_COMMIT_TESTS=yes. Afterwards re-run sql/01_schema.sql and
 * sql/02_sample_data.sql to get a clean demo database again.
 */
@Tag("db")
@EnabledIfEnvironmentVariable(named = "LOOPBACK_ALLOW_COMMIT_TESTS", matches = "yes")
class ConcurrencyDatabaseTest {

    private final TestApp app = new TestApp();

    /** Runs all tasks at the same moment; returns for each one null (success) or the exception it threw. */
    private List<Throwable> race(List<Callable<?>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Throwable>> futures = new ArrayList<>();
        for (Callable<?> t : tasks) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    t.call();
                    return null;
                } catch (Throwable e) {
                    return e;
                }
            }));
        }
        ready.await();
        go.countDown();
        List<Throwable> results = new ArrayList<>();
        for (Future<Throwable> f : futures) {
            results.add(f.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return results;
    }

    private static long successes(List<Throwable> results) {
        return results.stream().filter(r -> r == null).count();
    }

    private static void assertOnlyBusinessFailures(List<Throwable> results) {
        for (Throwable t : results) {
            if (t != null) {
                assertTrue(t instanceof BusinessException, "unexpected failure: " + t);
            }
        }
    }

    @Test
    void fourOrganisationsRaceForTenItemsNeverOverbook() throws Exception {
        for (int round = 1; round <= 15; round++) {
            long id = app.newDonation(10, true);
            List<Callable<?>> tasks = new ArrayList<>();
            for (int n = 1; n <= 4; n++) {
                final int ngoNumber = n;
                tasks.add(() -> app.requestService.create(app.ngo(ngoNumber), id, new CreateRequestInput(4, null)));
            }
            List<Throwable> results = race(tasks);
            assertOnlyBusinessFailures(results);
            QuantitySnapshot q = app.donations.quantities(id);
            assertEquals(2, successes(results), "round " + round + ": exactly two requests of 4 fit into 10");
            assertEquals(8, q.held(), "round " + round);
            assertEquals(2, q.available(), "round " + round);
            for (Throwable t : results) {
                if (t != null) {
                    assertEquals("OVER_ALLOCATION", ((BusinessException) t).getCode());
                }
            }
        }
    }

    @Test
    void doubleClickByTheSameOrganisationCreatesOneRequest() throws Exception {
        long id = app.newDonation(10, true);
        List<Callable<?>> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> app.requestService.create(app.ngo(1), id, new CreateRequestInput(3, null)));
        }
        List<Throwable> results = race(tasks);
        assertOnlyBusinessFailures(results);
        assertEquals(1, successes(results));
        assertEquals(3, app.donations.quantities(id).held());
    }

    @Test
    void donorRejectAndNgoCancelAtTheSameTimeReleaseStockOnce() throws Exception {
        for (int round = 1; round <= 10; round++) {
            long id = app.newDonation(10, true);
            long r = app.requestService.create(app.ngo(1), id, new CreateRequestInput(10, null));
            List<Throwable> results = race(List.of(
                    () -> {
                        app.requestService.reject(app.donor(), r, "no");
                        return null;
                    },
                    () -> {
                        app.requestService.cancel(app.ngo(1), r);
                        return null;
                    }));
            assertOnlyBusinessFailures(results);
            assertEquals(1, successes(results), "round " + round + ": exactly one action wins");
            assertEquals(10, app.donations.quantities(id).available());
            assertEquals(1, app.events.countByType(id, EventType.RESERVATION_RELEASED), "stock released exactly once");
            RequestStatus s = app.requests.findById(r).orElseThrow().getStatus();
            assertTrue(s == RequestStatus.REJECTED || s == RequestStatus.CANCELLED);
        }
    }

    @Test
    void donorAcceptAndNgoCancelAtTheSameTimeEndConsistently() throws Exception {
        for (int round = 1; round <= 10; round++) {
            long id = app.newDonation(10, true);
            long r = app.requestService.create(app.ngo(1), id, new CreateRequestInput(10, null));
            long slot = app.firstSlot(id);
            List<Throwable> results = race(List.of(
                    () -> app.planService.acceptRequests(app.donor(), id,
                            new com.loopback.web.dto.AcceptRequestsInput(List.of(r), slot, false)),
                    () -> {
                        app.requestService.cancel(app.ngo(1), r);
                        return null;
                    }));
            assertOnlyBusinessFailures(results);
            assertEquals(1, successes(results), "round " + round + ": the request is either accepted or cancelled, not both");
            RequestStatus s = app.requests.findById(r).orElseThrow().getStatus();
            QuantitySnapshot q = app.donations.quantities(id);
            if (s == RequestStatus.ACCEPTED) {
                assertEquals(10, q.held());
            } else {
                assertEquals(RequestStatus.CANCELLED, s);
                assertEquals(10, q.available());
            }
        }
    }

    @Test
    void expirySweepsRunningTogetherExpireEachRequestOnce() throws Exception {
        long id = app.newDonation(10, true);
        long r = app.requestService.create(app.ngo(1), id, new CreateRequestInput(10, null));
        app.clock.advance(java.time.Duration.ofHours(73));
        List<Callable<?>> sweeps = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            sweeps.add(() -> app.requestService.expireDue());
        }
        List<Throwable> results = race(sweeps);
        assertOnlyBusinessFailures(results);
        assertEquals(RequestStatus.EXPIRED, app.requests.findById(r).orElseThrow().getStatus());
        assertEquals(1, app.events.countByType(id, EventType.REQUEST_EXPIRED));
        assertEquals(10, app.donations.quantities(id).available());
        assertEquals(Collections.emptyList(), results.stream().filter(t -> t != null).toList());
    }
}

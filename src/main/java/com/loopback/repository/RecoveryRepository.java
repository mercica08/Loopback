package com.loopback.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.loopback.matching.AvailabilityWindow;
import com.loopback.matching.MatchCandidate;
import com.loopback.model.CaseStatus;
import com.loopback.model.RecoveryCase;
import com.loopback.model.RecoveryReason;
import com.loopback.model.RecoveryTrigger;
import com.loopback.model.Urgency;

/** Recovery cases, attempts, and the read-only queries the matching step needs. Prepared statements only. */
@Repository
public class RecoveryRepository {

    public record AttemptRow(long attemptId, int attemptNo, String triggeredBy, String outcome, int quantityToPlace,
                             int candidatesEvaluated, Long proposedPlanId, String rankingDetails,
                             LocalDateTime attemptedAt) {
    }

    private static final String CASE_COLUMNS = "case_id, donation_id, trigger_request_id, trigger_reason,"
            + " quantity_released, status, opened_at, resolved_at";

    /** The same columns with the table alias "rc" (for queries that join other tables). */
    private static final String RC_COLUMNS = "rc.case_id, rc.donation_id, rc.trigger_request_id, rc.trigger_reason,"
            + " rc.quantity_released, rc.status, rc.opened_at, rc.resolved_at";

    private static final RowMapper<RecoveryCase> CASE_MAPPER = (rs, i) -> new RecoveryCase(rs.getLong("case_id"),
            rs.getLong("donation_id"), rs.getLong("trigger_request_id"),
            RecoveryReason.valueOf(rs.getString("trigger_reason")), rs.getInt("quantity_released"),
            CaseStatus.valueOf(rs.getString("status")), JdbcSupport.ts(rs, "opened_at"),
            JdbcSupport.ts(rs, "resolved_at"));

    private final JdbcTemplate jdbc;

    public RecoveryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---- cases ----------------------------------------------------------------------------------------------

    /** Opens a case. Returns empty when this request already has one (the same failure processed twice). */
    public Optional<Long> insertCase(long donationId, long triggerRequestId, RecoveryReason reason, int quantity,
                                     LocalDateTime openedAt) {
        try {
            return Optional.of(JdbcSupport.insertAndGetId(jdbc,
                    "INSERT INTO recovery_cases (donation_id, trigger_request_id, trigger_reason, quantity_released,"
                            + " opened_at) VALUES (?,?,?,?,?)",
                    donationId, triggerRequestId, reason.name(), quantity, openedAt));
        } catch (DuplicateKeyException e) {
            return Optional.empty();
        }
    }

    public Optional<RecoveryCase> findCase(long caseId) {
        return jdbc.query("SELECT " + CASE_COLUMNS + " FROM recovery_cases WHERE case_id = ?", CASE_MAPPER, caseId)
                .stream().findFirst();
    }

    public Optional<RecoveryCase> findCaseByTrigger(long requestId) {
        return jdbc.query("SELECT " + CASE_COLUMNS + " FROM recovery_cases WHERE trigger_request_id = ?", CASE_MAPPER,
                requestId).stream().findFirst();
    }

    public List<RecoveryCase> findByDonation(long donationId) {
        return jdbc.query("SELECT " + CASE_COLUMNS + " FROM recovery_cases WHERE donation_id = ? ORDER BY case_id",
                CASE_MAPPER, donationId);
    }

    public List<RecoveryCase> findUnfinished() {
        return jdbc.query("SELECT " + CASE_COLUMNS + " FROM recovery_cases WHERE status IN ('OPEN','PLAN_PROPOSED')"
                + " ORDER BY case_id", CASE_MAPPER);
    }

    public List<RecoveryCase> findByStatus(CaseStatus status) {
        return jdbc.query("SELECT " + CASE_COLUMNS + " FROM recovery_cases WHERE status = ? ORDER BY case_id",
                CASE_MAPPER, status.name());
    }

    /** Open cases of donations of one category (used when a new need is posted). */
    public List<RecoveryCase> findOpenByCategory(int categoryId) {
        return jdbc.query("SELECT " + RC_COLUMNS + " FROM recovery_cases rc JOIN donations d ON d.donation_id = rc.donation_id"
                + " WHERE rc.status = 'OPEN' AND d.category_id = ? ORDER BY rc.case_id", CASE_MAPPER, categoryId);
    }

    public boolean hasUnfinishedCase(long donationId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM recovery_cases WHERE donation_id = ?"
                + " AND status IN ('OPEN','PLAN_PROPOSED')", Integer.class, donationId);
        return n != null && n > 0;
    }

    /** Moves a case to a new status (RESOLVED and CLOSED also record when). */
    public void updateStatus(long caseId, CaseStatus status, LocalDateTime now) {
        jdbc.update("UPDATE recovery_cases SET status = ?, resolved_at = ? WHERE case_id = ?", status.name(),
                status.isFinished() ? now : null, caseId);
    }

    // ---- attempts -------------------------------------------------------------------------------------------

    public int nextAttemptNo(long caseId) {
        Integer n = jdbc.queryForObject("SELECT COALESCE(MAX(attempt_no), 0) + 1 FROM recovery_attempts WHERE case_id = ?",
                Integer.class, caseId);
        return n == null ? 1 : n;
    }

    public void insertAttempt(long caseId, int attemptNo, RecoveryTrigger trigger, boolean planProposed, int quantityToPlace,
                              int candidatesEvaluated, Long proposedPlanId, String rankingJson, LocalDateTime now) {
        jdbc.update("INSERT INTO recovery_attempts (case_id, attempt_no, triggered_by, outcome, quantity_to_place,"
                        + " candidates_evaluated, proposed_plan_id, ranking_details, attempted_at) VALUES (?,?,?,?,?,?,?,?,?)",
                caseId, attemptNo, trigger.name(), planProposed ? "PLAN_PROPOSED" : "NO_MATCH", quantityToPlace,
                candidatesEvaluated, proposedPlanId, rankingJson, now);
    }

    public List<AttemptRow> findAttempts(long caseId) {
        return jdbc.query("SELECT attempt_id, attempt_no, triggered_by, outcome, quantity_to_place, candidates_evaluated,"
                        + " proposed_plan_id, CAST(ranking_details AS CHAR) AS ranking, attempted_at"
                        + " FROM recovery_attempts WHERE case_id = ? ORDER BY attempt_no",
                (rs, i) -> new AttemptRow(rs.getLong("attempt_id"), rs.getInt("attempt_no"), rs.getString("triggered_by"),
                        rs.getString("outcome"), rs.getInt("quantity_to_place"), rs.getInt("candidates_evaluated"),
                        JdbcSupport.longOrNull(rs, "proposed_plan_id"), rs.getString("ranking"),
                        JdbcSupport.ts(rs, "attempted_at")), caseId);
    }

    public Optional<LocalDateTime> lastAttemptTime(long caseId) {
        List<LocalDateTime> r = jdbc.query("SELECT MAX(attempted_at) AS t FROM recovery_attempts WHERE case_id = ?",
                (rs, i) -> JdbcSupport.ts(rs, "t"), caseId);
        return r.stream().filter(t -> t != null).findFirst();
    }

    /** The case that proposed this plan (only plans created by the engine have one). */
    public Optional<RecoveryCase> findCaseByProposedPlan(long planId) {
        return jdbc.query("SELECT " + RC_COLUMNS + " FROM recovery_cases rc JOIN recovery_attempts ra ON ra.case_id = rc.case_id"
                + " WHERE ra.proposed_plan_id = ? LIMIT 1", CASE_MAPPER, planId).stream().findFirst();
    }

    /** Plan ids of PROPOSED recovery plans of unfinished cases (the scheduler checks each for dead requests). */
    public List<Long> findProposedPlanIds() {
        return jdbc.queryForList("SELECT DISTINCT p.plan_id FROM pickup_plans p"
                + " JOIN recovery_attempts ra ON ra.proposed_plan_id = p.plan_id"
                + " JOIN recovery_cases rc ON rc.case_id = ra.case_id"
                + " WHERE p.status = 'PROPOSED' AND rc.status = 'PLAN_PROPOSED' ORDER BY p.plan_id", Long.class);
    }

    // ---- matching input -------------------------------------------------------------------------------------

    /** NGOs that must not be offered this donation again, with the reason (kept for the explanation). */
    public Map<Long, String> findExcludedNgos(long donationId) {
        Map<Long, String> out = new LinkedHashMap<>();
        jdbc.query("SELECT ngo_id, status, origin FROM donation_requests WHERE donation_id = ?"
                        + " AND (status IN ('PENDING','ACCEPTED','COLLECTION_FAILED')"
                        + " OR (origin = 'RECOVERY_PROPOSAL' AND status IN ('REJECTED','CANCELLED'))) ORDER BY request_id",
                rs -> {
                    String status = rs.getString("status");
                    out.putIfAbsent(rs.getLong("ngo_id"), switch (status) {
                        case "PENDING", "ACCEPTED" -> "already holds a request for this donation";
                        case "COLLECTION_FAILED" -> "did not collect this donation earlier";
                        default -> "already declined an offer for this donation";
                    });
                }, donationId);
        return out;
    }

    /** One candidate per open need of an ACTIVE organisation, for one category. */
    public List<MatchCandidate> findCandidates(int categoryId, LocalDate today) {
        record NeedRow(long needId, long ngoId, long userId, String org, Urgency urgency, LocalDate neededBy,
                       int remaining, int homeArea) {
        }
        List<NeedRow> rows = jdbc.query(
                "SELECT n.need_id, n.ngo_id, g.user_id, g.org_name, n.urgency, n.needed_by, b.remaining_quantity,"
                        + " g.home_area_id FROM recipient_needs n"
                        + " JOIN v_need_balance b ON b.need_id = n.need_id"
                        + " JOIN ngo_profiles g ON g.ngo_id = n.ngo_id JOIN users u ON u.user_id = g.user_id"
                        + " WHERE n.status = 'OPEN' AND n.category_id = ? AND n.needed_by >= ? AND b.remaining_quantity > 0"
                        + " AND u.status = 'ACTIVE' ORDER BY n.need_id",
                (rs, i) -> new NeedRow(rs.getLong("need_id"), rs.getLong("ngo_id"), rs.getLong("user_id"),
                        rs.getString("org_name"), Urgency.valueOf(rs.getString("urgency")),
                        rs.getDate("needed_by").toLocalDate(), rs.getInt("remaining_quantity"), rs.getInt("home_area_id")),
                categoryId, today);
        Map<Long, Set<Integer>> areas = new HashMap<>();
        jdbc.query("SELECT ngo_id, area_id FROM ngo_service_areas",
                rs -> {
                    areas.computeIfAbsent(rs.getLong("ngo_id"), k -> new TreeSet<>()).add(rs.getInt("area_id"));
                });
        Map<Long, List<AvailabilityWindow>> windows = new HashMap<>();
        jdbc.query("SELECT ngo_id, weekday, start_time, end_time FROM ngo_availability ORDER BY ngo_id, weekday, start_time",
                rs -> {
                    windows.computeIfAbsent(rs.getLong("ngo_id"), k -> new ArrayList<>()).add(new AvailabilityWindow(
                            rs.getInt("weekday"), rs.getTime("start_time").toLocalTime(), rs.getTime("end_time").toLocalTime()));
                });
        List<MatchCandidate> out = new ArrayList<>();
        for (NeedRow r : rows) {
            out.add(new MatchCandidate(r.needId(), r.ngoId(), r.userId(), r.org(), r.urgency(), r.neededBy(), r.remaining(),
                    r.homeArea(), areas.getOrDefault(r.ngoId(), Set.of()), windows.getOrDefault(r.ngoId(), List.of())));
        }
        return out;
    }

    public Map<Integer, String> zoneByArea() {
        Map<Integer, String> zones = new HashMap<>();
        jdbc.query("SELECT area_id, zone FROM areas", rs -> {
            zones.put(rs.getInt("area_id"), rs.getString("zone"));
        });
        return zones;
    }
}

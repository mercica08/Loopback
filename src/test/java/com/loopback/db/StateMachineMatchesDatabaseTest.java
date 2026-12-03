package com.loopback.db;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import com.loopback.model.DonationStatus;
import com.loopback.model.PlanStatus;
import com.loopback.model.RequestStatus;

/** The Java enums and the database table status_transitions must describe exactly the same state machine. */
@Tag("db")
class StateMachineMatchesDatabaseTest {

    private final JdbcTemplate jdbc = DbTestSupport.jdbc();

    private Set<String> dbPairs(String entity) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT from_status, to_status FROM status_transitions WHERE entity = ?", entity);
        Set<String> s = new HashSet<>();
        for (Map<String, Object> r : rows) {
            s.add(r.get("from_status") + ">" + r.get("to_status"));
        }
        return s;
    }

    @Test
    void donation() {
        Set<String> java = new HashSet<>();
        for (DonationStatus f : DonationStatus.values()) {
            f.allowedNext().forEach(t -> java.add(f + ">" + t));
        }
        assertEquals(dbPairs("DONATION"), java);
    }

    @Test
    void request() {
        Set<String> java = new HashSet<>();
        for (RequestStatus f : RequestStatus.values()) {
            f.allowedNext().forEach(t -> java.add(f + ">" + t));
        }
        assertEquals(dbPairs("REQUEST"), java);
    }

    @Test
    void plan() {
        Set<String> java = new HashSet<>();
        for (PlanStatus f : PlanStatus.values()) {
            f.allowedNext().forEach(t -> java.add(f + ">" + t));
        }
        assertEquals(dbPairs("PLAN"), java);
    }
}

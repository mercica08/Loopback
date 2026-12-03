package com.loopback.web;

import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.loopback.security.PublicEndpoint;

@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final JdbcTemplate jdbc;

    public HealthController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Open http://localhost:8080/api/health : "UP" with "database":"UP" means Java can talk to MySQL. */
    @PublicEndpoint
    @GetMapping
    public Map<String, Object> health() {
        Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
        Integer users = jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
        return Map.of("app", "LoopBack", "status", "UP", "database", one != null && one == 1 ? "UP" : "DOWN",
                "users", users == null ? 0 : users);
    }
}

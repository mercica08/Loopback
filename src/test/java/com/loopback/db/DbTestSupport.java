package com.loopback.db;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Connection for the @Tag("db") tests. Override with environment variables LOOPBACK_DB_URL / _USER / _PASSWORD. */
final class DbTestSupport {

    private DbTestSupport() {
    }

    static DataSource dataSource() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setUrl(env("LOOPBACK_DB_URL",
                "jdbc:mysql://localhost:3306/loopback?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Kolkata"));
        ds.setUsername(env("LOOPBACK_DB_USER", "loopback_app"));
        ds.setPassword(env("LOOPBACK_DB_PASSWORD", ""));
        return ds;
    }

    static JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource());
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return v == null ? fallback : v;
    }
}

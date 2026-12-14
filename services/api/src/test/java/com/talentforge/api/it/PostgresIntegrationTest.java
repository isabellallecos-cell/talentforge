package com.talentforge.api.it;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Runs the whole API on a random port against a real PostgreSQL database, so
 * row locks, advisory locks, unique keys and triggers take part in the test.
 *
 * <p>Subclasses carry {@code @EnabledIfEnvironmentVariable(named = "TALENTFORGE_IT_DB_URL", ...)}
 * and are skipped without it. Settings:
 * <ul>
 * <li>{@code TALENTFORGE_IT_DB_URL} — JDBC URL of an empty or previously used test database
 * (Flyway migrates it; every test creates its own organization, so reruns are fine)</li>
 * <li>{@code TALENTFORGE_IT_DB_USER} / {@code TALENTFORGE_IT_DB_PASSWORD}</li>
 * <li>{@code TALENTFORGE_IT_FLYWAY_LOCATIONS} — optional, e.g. a copy of the migrations
 * for a server without pgvector</li>
 * </ul>
 * Redis is not needed: nothing on these paths uses it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "talentforge.privacy.retention-cron=-",
        "spring.datasource.hikari.maximum-pool-size=24"})
abstract class PostgresIntegrationTest {

    static final String DB_URL_VARIABLE = "TALENTFORGE_IT_DB_URL";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv(DB_URL_VARIABLE));
        registry.add("spring.datasource.username", () -> env("TALENTFORGE_IT_DB_USER", "talentforge"));
        registry.add("spring.datasource.password", () -> env("TALENTFORGE_IT_DB_PASSWORD", ""));
        String locations = System.getenv("TALENTFORGE_IT_FLYWAY_LOCATIONS");
        if (locations != null && !locations.isBlank()) {
            registry.add("spring.flyway.locations", () -> locations);
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? fallback : value;
    }

    TestOrganization newOrganization() {
        return TestOrganization.create(jdbc, passwordEncoder);
    }

    ApiClient client() {
        return new ApiClient(port);
    }

    ApiClient signedIn(String email) {
        return client().signIn(email, TestOrganization.PASSWORD);
    }

    long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}

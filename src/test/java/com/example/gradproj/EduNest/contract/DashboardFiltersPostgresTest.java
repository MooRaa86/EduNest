package com.example.gradproj.EduNest.contract;

import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * P4-11 — the same dashboard optional-filter assertions against real
 * PostgreSQL (D-27: skipped when Docker is unavailable).
 *
 * <p>This is the suite that pins the production defect: on PostgreSQL a
 * nullable LIKE parameter inside {@code LOWER(CONCAT('%', :param, '%'))} is
 * bound as {@code bytea}, so the statement fails with
 * {@code 42883 function lower(bytea) does not exist}. H2 (MySQL mode) does not
 * reproduce it, which is why the H2 base class alone is not enough.</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DashboardFiltersPostgresTest extends DashboardFiltersContractTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
    }
}

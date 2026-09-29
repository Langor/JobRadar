package dev.jobradar.testing;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The throwaway Postgres behind every database test. Declared as a bean rather than a static field per class,
 * so the test classes share one cached context and one container (ADR-0012) instead of starting one each.
 * Use it through {@link DatabaseTest}, which keeps the context key identical for every class.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestDatabase {

    // The image compose.yaml runs, so the schema is tested against the database it meets locally.
    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:18.6-alpine");
    }
}

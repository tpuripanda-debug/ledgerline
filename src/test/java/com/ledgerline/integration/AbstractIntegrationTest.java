package com.ledgerline.integration;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class for every real-infrastructure integration test: spins up
 * actual PostgreSQL and Kafka containers via Testcontainers (not H2, not
 * an embedded broker), lets Flyway run the real migrations against the
 * real database, and wires Spring's datasource/Kafka properties to point
 * at them. Containers are started once per JVM (static, shared across all
 * subclasses) to keep the suite's wall-clock time reasonable.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AbstractIntegrationTest {

    static {
        // Docker Engine 29 refuses API versions below 1.40, while the docker-java
        // client bundled with Testcontainers still negotiates 1.32 by default, so every
        // container start fails with "client version 1.32 is too old". Pinning it here
        // means the fix travels with the repository rather than one developer's shell.
        // Set as a system property because docker-java reads its config keys from system
        // properties as well as the environment, and never overridden if the developer has
        // already been explicit.
        //
        // The socket location is the other half of this and cannot be fixed from here:
        // Testcontainers' strategy selection reads DOCKER_HOST from the environment only.
        // On Colima, Rancher or rootless Docker, export DOCKER_HOST before running the
        // integration tests, or just use scripts/it.sh, which detects it.
        if (System.getProperty("api.version") == null && System.getenv("API_VERSION") == null) {
            System.setProperty("api.version", "1.44");
        }
    }

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("ledgerline")
            .withUsername("ledgerline")
            .withPassword("ledgerline");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.7.0"));

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }
}

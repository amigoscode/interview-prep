package com.amigoscode.sqsdlq.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One ElasticMQ and one Postgres for the whole test run, started by Testcontainers (Docker must be
 * running). A real SQS-compatible server, because redrive policies, receive counts and FIFO groups are
 * exactly what a fake would get wrong.
 */
public final class Containers {

    private static final GenericContainer<?> ELASTICMQ =
            new GenericContainer<>(DockerImageName.parse("softwaremill/elasticmq-native:1.7.1"))
                    .withExposedPorts(9324)
                    .waitingFor(Wait.forLogMessage(".*ElasticMQ server.*started.*\\n", 1));
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        Startables.deepStart(ELASTICMQ, POSTGRES).join();
    }

    private Containers() {
    }

    public static void sqs(DynamicPropertyRegistry registry) {
        registry.add("sqs.endpoint", () -> "http://" + ELASTICMQ.getHost() + ":" + ELASTICMQ.getMappedPort(9324));
    }

    public static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }
}

package com.amigoscode.realdb.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.realdb.check.support.CheckPostgres;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Task 3. Passes from the start: Spring Boot 4 does not replace a @ServiceConnection container. */
@Tag("task3")
@DataJpaTest(properties = "spring.main.banner-mode=off")
class DataJpaTestKeepsAServiceConnectionIT {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = CheckPostgres.container();

    @Autowired
    DataSource dataSource;

    @Test
    @DisplayName("@DataJpaTest: a @ServiceConnection container is kept, with no extra annotation: the test runs on Postgres")
    void keptPostgres() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
        }
    }
}

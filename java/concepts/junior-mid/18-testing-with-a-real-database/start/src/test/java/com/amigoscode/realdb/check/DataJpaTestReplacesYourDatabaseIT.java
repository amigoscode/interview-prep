package com.amigoscode.realdb.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.realdb.check.support.UrlFromProperties;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ContextConfiguration;

/**
 * Task 3. Passes from the start: it documents what Spring Boot 4 does. The URL points at a real
 * Postgres, but it comes from an ordinary property source, and H2 is on the classpath, so
 * @DataJpaTest swaps the DataSource for an embedded H2. (Flyway is off because the real migrations
 * cannot run on H2.)
 */
@Tag("task3")
@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.main.banner-mode=off"})
@ContextConfiguration(initializers = UrlFromProperties.class)
class DataJpaTestReplacesYourDatabaseIT {

    @Autowired
    DataSource dataSource;

    @Test
    @DisplayName("@DataJpaTest: a datasource URL from application.properties is swapped for an embedded H2")
    void swappedForH2() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("H2");
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:");
        }
    }
}

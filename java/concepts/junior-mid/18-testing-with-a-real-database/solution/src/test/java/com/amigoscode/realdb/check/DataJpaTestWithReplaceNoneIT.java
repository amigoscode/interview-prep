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
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ContextConfiguration;

/** Task 3. Passes from the start: the same URL as DataJpaTestReplacesYourDatabaseIT, kept this time. */
@Tag("task3")
@DataJpaTest(properties = "spring.main.banner-mode=off")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(initializers = UrlFromProperties.class)
class DataJpaTestWithReplaceNoneIT {

    @Autowired
    DataSource dataSource;

    @Test
    @DisplayName("@DataJpaTest: with @AutoConfigureTestDatabase(replace = NONE) the same URL is kept: the test runs on Postgres")
    void keptPostgres() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
        }
    }
}

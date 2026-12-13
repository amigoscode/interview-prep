package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.money.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 1. Passes on purpose: the database has the same problem as Java when the column is a float type. */
@Tag("task1")
class PostgresColumnTypesIT extends IntegrationTest {

    @Test
    @DisplayName("Postgres: sum() of 1,000 rows of 0.10 is 99.9999999999986 in a double precision column, 100.00 in numeric(19,2) (this documents the problem)")
    void sumDependsOnTheColumnType() {
        String asDouble = jdbc.queryForObject(
                "select sum(x)::text from (select 0.10::double precision as x from generate_series(1, 1000)) t", String.class);
        String asNumeric = jdbc.queryForObject(
                "select sum(x)::text from (select 0.10::numeric(19,2) as x from generate_series(1, 1000)) t", String.class);

        assertThat(asDouble).as("double precision").isEqualTo("99.9999999999986");
        assertThat(asNumeric).as("numeric(19,2)").isEqualTo("100.00");
    }
}

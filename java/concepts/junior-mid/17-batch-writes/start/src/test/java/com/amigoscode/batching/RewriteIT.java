package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.batching.support.IntegrationTest;
import com.amigoscode.batching.support.Rows;
import com.amigoscode.batching.support.ServerSide;
import java.math.BigDecimal;
import java.sql.Connection;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.core.BaseConnection;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("task4")
class RewriteIT extends IntegrationTest {

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("Driver: the connections of the pool have reWriteBatchedInserts switched on")
    void theDriverRewritesBatches() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            boolean rewrite = connection.unwrap(BaseConnection.class).getQueryExecutor().isReWriteBatchedInsertsEnabled();

            assertThat(rewrite).as("reWriteBatchedInserts, as the Postgres driver sees it").isTrue();
        }
    }

    @Test
    @DisplayName("Postgres: 2,000 products arrive as multi-row INSERTs, at most 200 INSERT executions instead of 2,000")
    void postgresExecutesMultiRowInserts() {
        ServerSide.Executed executed = onTheServer(() -> productImporter.importBatched(Rows.products(2_000)));

        assertThat(executed.rows("insert into product")).as("rows inserted\n" + executed.describe()).isEqualTo(2_000);
        assertThat(executed.executions("insert into product")).as("INSERT statements Postgres executed\n" + executed.describe())
                .isLessThanOrEqualTo(200);
    }

    @Test
    @DisplayName("Postgres: every row still arrives exactly once (2,000 rows, and the prices add up)")
    void everyRowArrivesOnce() {
        productImporter.importBatched(Rows.products(2_000));

        assertThat(count("product")).as("products stored").isEqualTo(2_000);
        assertThat(jdbc.queryForObject("select count(distinct sku) from product", Long.class)).as("distinct SKUs").isEqualTo(2_000);
        // 1.01 + 1.02 + ... + 21.00
        assertThat(jdbc.queryForObject("select sum(price) from product", BigDecimal.class)).as("sum of the prices")
                .isEqualByComparingTo("22010.00");
    }
}

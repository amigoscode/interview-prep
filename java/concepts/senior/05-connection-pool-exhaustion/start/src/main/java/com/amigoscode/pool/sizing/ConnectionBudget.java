package com.amigoscode.pool.sizing;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Should refuse to start when every instance filling its pool would need more connections than
 * Postgres allows.
 */
@Component
public class ConnectionBudget implements InitializingBean {

    private final JdbcTemplate jdbc;
    private final HikariDataSource dataSource;
    private final int instances;

    public ConnectionBudget(JdbcTemplate jdbc, HikariDataSource dataSource, @Value("${shop.instances:1}") int instances) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.instances = instances;
    }

    @Override
    public void afterPropertiesSet() {
        // TODO Task 4: read max_connections and the reserved slots from Postgres, compare with
        // instances x dataSource.getMaximumPoolSize(), and throw IllegalStateException if it does not fit.
    }
}

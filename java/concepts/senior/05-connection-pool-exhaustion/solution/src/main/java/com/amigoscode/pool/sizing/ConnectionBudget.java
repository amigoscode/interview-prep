package com.amigoscode.pool.sizing;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Refuses to start when every instance filling its pool would need more connections than Postgres
 * allows. Better to fail at deploy time with a clear message than at the busiest hour of the year with
 * "FATAL: sorry, too many clients already".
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
        int maxConnections = setting("max_connections");
        int superuserReserved = setting("superuser_reserved_connections");
        int reserved = setting("reserved_connections");
        int available = PoolSizing.availableToApplication(maxConnections, superuserReserved, reserved);
        int poolSize = dataSource.getMaximumPoolSize();
        int needed = instances * poolSize;
        if (needed > available) {
            throw new IllegalStateException("Connection budget exceeded: " + instances + " instance(s) x maximum-pool-size "
                    + poolSize + " = " + needed + " connections, but Postgres allows " + available
                    + " (max_connections " + maxConnections + " - " + superuserReserved + " superuser_reserved_connections - "
                    + reserved + " reserved_connections). Set spring.datasource.hikari.maximum-pool-size to "
                    + PoolSizing.maxPoolSizePerInstance(available, instances) + " or less, or raise max_connections.");
        }
    }

    private int setting(String name) {
        Integer value = jdbc.queryForObject("select setting::int from pg_settings where name = ?", Integer.class, name);
        return value == null ? 0 : value;
    }
}

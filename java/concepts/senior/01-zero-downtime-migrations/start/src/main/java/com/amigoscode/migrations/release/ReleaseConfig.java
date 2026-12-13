package com.amigoscode.migrations.release;

import com.amigoscode.migrations.backfill.V3__Backfill_full_name;
import com.amigoscode.migrations.customer.CustomerStore;
import java.time.Duration;
import org.flywaydb.core.api.migration.JavaMigration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Turns app.plan and app.release into a running version: its code and its migrations. */
@Configuration(proxyBeanMethods = false)
class ReleaseConfig {

    @Bean
    Release release(@Value("${app.plan}") String plan, @Value("${app.release}") int number) {
        return Plan.from(plan).release(number);
    }

    @Bean
    CustomerStore customerStore(Release release, JdbcClient jdbc) {
        return release.code().create(jdbc);
    }

    /** V1 from db/baseline, then this plan's own migrations, up to this release's number. */
    @Bean
    FlywayConfigurationCustomizer migrationsOfThisRelease(Release release) {
        return configuration -> configuration
                .locations("classpath:db/baseline", release.plan().flywayLocation())
                .target(release.flywayTarget());
    }

    /** Spring Boot calls this instead of flyway.migrate() when the app starts. */
    @Bean
    FlywayMigrationStrategy migrateWithRetryOnLockTimeout(ObjectProvider<LockTimeoutRetry.Listener> listener) {
        return new LockTimeoutRetry(5, listener.getIfAvailable(() -> LockTimeoutRetry.waitBeforeRetrying(Duration.ofSeconds(1))));
    }

    /** V3 of expand and contract is Java, not SQL: a batched backfill. Spring Boot hands JavaMigration beans to Flyway. */
    @Bean
    @ConditionalOnProperty(name = "app.plan", havingValue = "expand-contract")
    JavaMigration backfillFullName(@Value("${app.backfill.batch-size}") int batchSize) {
        return new V3__Backfill_full_name(batchSize);
    }
}

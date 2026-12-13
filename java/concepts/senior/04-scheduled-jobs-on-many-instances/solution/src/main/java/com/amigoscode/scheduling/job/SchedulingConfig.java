package com.amigoscode.scheduling.job;

import java.time.Clock;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.ClockProvider;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@EnableScheduling
// Task 2. Turns on @SchedulerLock. The default is only used by a @SchedulerLock that sets no lockAtMostFor.
@EnableSchedulerLock(defaultLockAtMostFor = "50m")
public class SchedulingConfig {

    /**
     * Every "what time is it" in the app goes through this clock. In production it is the real one.
     * ./demo and the tests register their own, shared by all three instances, so they can say "it is now
     * 09:00 on Monday" and move time forward without waiting.
     */
    @Bean
    @ConditionalOnMissingBean(Clock.class)
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * The scheduler that fires the cron. It works out how long to wait for the next tick from the same
     * clock, so with the frozen clock of ./demo and the tests it never fires by itself.
     */
    @Bean
    ThreadPoolTaskScheduler taskScheduler(Clock clock, @Value("${app.instance}") String instance) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setClock(clock);
        scheduler.setThreadNamePrefix(instance + "-scheduling-");
        return scheduler;
    }

    /**
     * ShedLock does not ask Spring what time it is: it has its own static ClockProvider. Point it at the
     * same clock, so moving time in ./demo and the tests moves it for ShedLock too.
     */
    @Bean
    InitializingBean shedLockReadsTheSameClock(Clock clock) {
        return () -> ClockProvider.setClock(clock);
    }

    /**
     * Task 2. Where ShedLock keeps its locks: the shedlock table, through JdbcTemplate.
     *
     * <ul>
     *   <li>withLockedByValue: what goes in locked_by. The default is the host name, and all three instances
     *       of this project run on one host. In Kubernetes the host name is the pod name, which is fine.</li>
     *   <li>forceUtcTimeZone: lock_until and locked_at are written in UTC whatever the JVM's zone is.</li>
     * </ul>
     *
     * <p>In production you would add {@code .usingDbTime()}, so every instance compares lock_until with the
     * database's clock instead of its own. This project leaves it out so ./demo and the tests can move time.
     */
    @Bean
    LockProvider lockProvider(DataSource dataSource, @Value("${app.instance}") String instance) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .withLockedByValue(instance)
                .forceUtcTimeZone()
                .build());
    }
}

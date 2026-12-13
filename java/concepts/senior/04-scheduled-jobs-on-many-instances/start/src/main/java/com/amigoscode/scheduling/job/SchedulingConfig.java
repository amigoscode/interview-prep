package com.amigoscode.scheduling.job;

import java.time.Clock;
import net.javacrumbs.shedlock.core.ClockProvider;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@EnableScheduling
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

    // Task 2: ShedLock's configuration goes here.
}

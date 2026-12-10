package com.amigoscode.interview;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class ClockConfig {

    // "Today" for overdue/upcoming comes from here, so tests can fix the date.
    @Bean
    public Clock clock() {
        return Clock.systemDefaultZone();
    }

}

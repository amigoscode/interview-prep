package com.amigoscode.ratelimit.demo;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Extra beans for the instances the demo starts. Deliberately not a @Configuration, so the normal
 * application never picks it up: the demo hands it to SpringApplication itself.
 */
class DemoBeans {

    static final DemoClock CLOCK = new DemoClock();

    @Bean
    @Primary
    Clock demoClock() {
        return CLOCK;
    }
}

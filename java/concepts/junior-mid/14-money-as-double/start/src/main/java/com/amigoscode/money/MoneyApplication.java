package com.amigoscode.money;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class MoneyApplication {

    public static void main(String[] args) {
        SpringApplication.run(MoneyApplication.class, args);
    }

    /** "Today", for the daily total. The tests replace it with a fixed date. */
    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }
}

package com.amigoscode.migrations;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * One version of the customer service. Which version it is comes from app.plan and app.release
 * (see release/ReleaseConfig). ./demo and the tests start several of these side by side against the
 * same database, the way a rolling deploy does.
 */
@SpringBootApplication
public class MigrationsApplication {

    public static void main(String[] args) {
        SpringApplication.run(MigrationsApplication.class, args);
    }
}

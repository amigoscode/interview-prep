package com.amigoscode.scheduling;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The billing service. Once an hour it emails a payment reminder to every customer with an overdue
 * invoice. In production it runs as three instances behind a load balancer; ./demo and the tests start
 * three of these side by side, in one JVM, against one database (see deploy/Instance.java).
 */
@SpringBootApplication
public class SchedulingApplication {

    public static void main(String[] args) {
        SpringApplication.run(SchedulingApplication.class, args);
    }
}

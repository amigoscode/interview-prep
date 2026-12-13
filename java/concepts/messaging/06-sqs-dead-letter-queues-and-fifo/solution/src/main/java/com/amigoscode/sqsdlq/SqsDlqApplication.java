package com.amigoscode.sqsdlq;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * An account ledger fed by a queue. Deposits and withdrawals arrive as JSON events on an SQS queue,
 * and several workers poll that queue and update the balances in Postgres. There is no web server:
 * ./demo starts the workers and ./check runs the tests.
 */
@SpringBootApplication
public class SqsDlqApplication {

    public static void main(String[] args) {
        SpringApplication.run(SqsDlqApplication.class, args);
    }
}

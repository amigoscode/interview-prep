package com.amigoscode.sqsvisibility;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * An invoice e-mail worker. Jobs ("send invoice INV-0007 to its customer") wait in an SQS queue,
 * and several workers poll that queue. There is no web server: ./demo starts the workers and
 * ./check runs the tests.
 */
@SpringBootApplication
public class SqsVisibilityApplication {

    public static void main(String[] args) {
        SpringApplication.run(SqsVisibilityApplication.class, args);
    }
}

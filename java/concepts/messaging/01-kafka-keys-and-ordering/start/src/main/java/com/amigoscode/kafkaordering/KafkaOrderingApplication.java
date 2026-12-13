package com.amigoscode.kafkaordering;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class KafkaOrderingApplication {

    public static void main(String[] args) {
        SpringApplication.run(KafkaOrderingApplication.class, args);
    }
}

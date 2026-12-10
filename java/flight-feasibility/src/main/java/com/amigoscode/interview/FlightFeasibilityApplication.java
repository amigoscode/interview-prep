package com.amigoscode.interview;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class FlightFeasibilityApplication {

    public static void main(String[] args) {
        SpringApplication.run(FlightFeasibilityApplication.class, args);
    }

}

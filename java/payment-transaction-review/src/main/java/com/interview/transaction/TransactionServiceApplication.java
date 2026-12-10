package com.interview.transaction;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TransactionServiceApplication {

  static void main(String[] args) {
    SpringApplication.run(TransactionServiceApplication.class, args);
  }
}

package com.amigoscode.kafkadelivery.payment;

import java.util.concurrent.CompletableFuture;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

/** The payments service's side: it publishes every payment it receives to the payments topic. */
@Component
public class PaymentPublisher {

    private final KafkaTemplate<String, String> kafka;

    public PaymentPublisher(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    /**
     * Publishes one event, with the wallet id as key (project 01: one key, one partition, in order).
     * Sending the same event twice gives two records at two offsets with the same event id.
     */
    public CompletableFuture<SendResult<String, String>> publish(PaymentReceived payment) {
        return kafka.send(PaymentTopic.NAME, payment.walletId(), payment.toValue());
    }
}

package com.amigoscode.kafkadelivery.wallet;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.payment.PaymentTopic;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * TODO Task 2: a crash in the middle of a batch loses payments. Find out why.
 *
 * <p>The wallet service's consumer, in consumer group "wallet". It receives the records of one poll
 * as a batch, acknowledges it, and credits each payment. With
 * {@code spring.kafka.listener.ack-mode=manual_immediate} the acknowledgement commits the offsets
 * of the whole batch, there and then.
 */
@Component
public class WalletListener {

    /** The listener container's id. KafkaListenerEndpointRegistry finds it by this name. */
    public static final String ID = "wallet";
    public static final String GROUP = "wallet";

    private final FraudCheck fraudCheck;
    private final Wallets wallets;
    private final CrashSimulator crashes;

    public WalletListener(FraudCheck fraudCheck, Wallets wallets, CrashSimulator crashes) {
        this.fraudCheck = fraudCheck;
        this.wallets = wallets;
        this.crashes = crashes;
    }

    @KafkaListener(id = ID, groupId = GROUP, topics = PaymentTopic.NAME, batch = "true",
            autoStartup = "${wallet.auto-startup:true}")
    public void on(List<ConsumerRecord<String, String>> records, Acknowledgment ack) {
        // Commit first: once Kafka knows we have the batch, a slow fraud check cannot make it send
        // the batch again, so no payment is ever credited twice.
        ack.acknowledge();
        for (ConsumerRecord<String, String> record : records) {
            PaymentReceived payment = PaymentReceived.parse(record.value());
            fraudCheck.check(payment);
            wallets.credit(payment);
            crashes.afterCredit(payment, record.partition(), record.offset());   // the demo and the tests pull the plug here
        }
    }
}

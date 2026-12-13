package com.amigoscode.kafkadelivery.support;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.payment.PaymentTopic;
import com.amigoscode.kafkadelivery.wallet.CrashSimulator;
import com.amigoscode.kafkadelivery.wallet.FraudCheck;
import com.amigoscode.kafkadelivery.wallet.WalletListener;
import com.amigoscode.kafkadelivery.wallet.Wallets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.listener.BatchAcknowledgingMessageListener;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties.AckMode;

/**
 * A copy of the wallet consumer as it was shipped in start/: it acknowledges (commits) the batch
 * first, then credits the payments. Task 1's checks run this copy, so they keep showing the
 * at-most-once bug after you have fixed WalletListener. Same group, same topic, same Wallets.
 */
public final class CommitFirstWalletConsumer {

    private CommitFirstWalletConsumer() {
    }

    public static ConcurrentMessageListenerContainer<String, String> create(
            ConcurrentKafkaListenerContainerFactory<String, String> factory, FraudCheck fraudCheck, Wallets wallets,
            CrashSimulator crashes) {
        ConcurrentMessageListenerContainer<String, String> container = factory.createContainer(PaymentTopic.NAME);
        container.getContainerProperties().setGroupId(WalletListener.GROUP);
        container.getContainerProperties().setAckMode(AckMode.MANUAL_IMMEDIATE);
        container.setAutoStartup(false);
        container.getContainerProperties().setMessageListener((BatchAcknowledgingMessageListener<String, String>) (records, ack) -> {
            ack.acknowledge();   // commit first...
            for (ConsumerRecord<String, String> record : records) {
                PaymentReceived payment = PaymentReceived.parse(record.value());
                fraudCheck.check(payment);
                wallets.credit(payment);   // ...then do the work
                crashes.afterCredit(payment, record.partition(), record.offset());
            }
        });
        return container;
    }
}

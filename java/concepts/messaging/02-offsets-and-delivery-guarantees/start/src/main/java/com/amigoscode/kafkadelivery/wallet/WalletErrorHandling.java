package com.amigoscode.kafkadelivery.wallet;

import org.apache.kafka.clients.consumer.CommitFailedException;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonContainerStoppingErrorHandler;
import org.springframework.kafka.listener.CommonDelegatingErrorHandler;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * What happens when the listener throws. Spring Boot hands this bean to the listener container
 * factory on its own.
 *
 * <ul>
 *   <li>Anything else: the wallet consumer stops. For money, stopping and paging someone beats
 *       skipping a payment. It also makes SimulatedCrash behave like a real crash: the consumer
 *       stops on the spot, commits nothing more, and leaves the group. Whatever was committed
 *       before stays committed; everything after it is read again when the consumer starts.</li>
 *   <li>CommitFailedException: the commit was refused because this consumer was taken out of the
 *       group (it took longer than max.poll.interval.ms, Task 5) and its partitions belong to another
 *       consumer now, which reads them again from the last committed offset. Nothing to stop for:
 *       log it, poll again, and rejoin the group.</li>
 * </ul>
 */
@Configuration
public class WalletErrorHandling {

    private static final Logger log = LoggerFactory.getLogger(WalletErrorHandling.class);

    @Bean
    CommonErrorHandler walletErrorHandler() {
        CommonContainerStoppingErrorHandler stop = new CommonContainerStoppingErrorHandler();
        CommonDelegatingErrorHandler handler = new CommonDelegatingErrorHandler(stop);
        handler.setCauseChainTraversing(true);
        handler.addDelegate(CommitFailedException.class, new CommonErrorHandler() {

            @Override
            public void handleBatch(Exception thrownException, ConsumerRecords<?, ?> data, Consumer<?, ?> consumer,
                                    MessageListenerContainer container, Runnable invokeListener) {
                log.warn("Commit refused: this consumer was taken out of the group and has lost its partitions. "
                        + "Their new owner reads these {} records again.", data.count());
            }

            @Override
            public boolean seeksAfterHandling() {
                return stop.seeksAfterHandling();
            }

            @Override
            public boolean isAckAfterHandle() {
                return stop.isAckAfterHandle();
            }
        });
        return handler;
    }
}

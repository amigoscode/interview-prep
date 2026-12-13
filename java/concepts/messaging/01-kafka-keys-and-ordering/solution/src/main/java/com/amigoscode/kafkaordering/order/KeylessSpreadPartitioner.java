package com.amigoscode.kafkaordering.order;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.producer.Partitioner;
import org.apache.kafka.clients.producer.internals.BuiltInPartitioner;
import org.apache.kafka.common.Cluster;

/**
 * Decides which partition a record goes to. Configured in application.properties
 * ({@code partitioner.class}).
 *
 * <ul>
 *   <li><b>Record with a key:</b> exactly what Kafka's default partitioner does,
 *       {@code murmur2(key) % number of partitions}. Same key, same partition, every time.</li>
 *   <li><b>Record without a key:</b> the next partition, round robin. Kafka's default partitioner
 *       is "sticky": it fills a batch of about 16 KB for one partition, then moves on to the next.
 *       On a busy producer that also spreads keyless records over every partition, but only every
 *       few hundred records. This partitioner moves on after every record, so a demo with 100
 *       orders shows what a busy day in production shows.</li>
 * </ul>
 */
public class KeylessSpreadPartitioner implements Partitioner {

    private final AtomicInteger next = new AtomicInteger();

    @Override
    public int partition(String topic, Object key, byte[] keyBytes, Object value, byte[] valueBytes, Cluster cluster) {
        int partitions = cluster.partitionsForTopic(topic).size();
        if (keyBytes != null) {
            return BuiltInPartitioner.partitionForKey(keyBytes, partitions);
        }
        return Math.floorMod(next.getAndIncrement(), partitions);
    }

    @Override
    public void configure(Map<String, ?> configs) {
    }

    @Override
    public void close() {
    }
}

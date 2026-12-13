package com.amigoscode.kafkadelivery.lag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;

/**
 * Consumer lag, the way monitoring tools compute it: for every partition, the end offset (where the
 * next record will be written) minus the group's committed offset (the next record the group will
 * read). Both come from the broker through the AdminClient. Nothing here talks to the consumer.
 */
public final class ConsumerLag {

    /**
     * One partition, seen from one consumer group. {@code committed} is null when the group has
     * never committed an offset for this partition.
     */
    public record PartitionLag(TopicPartition partition, Long committed, long end) {

        /** Records written but not yet processed by the group. Counted from 0 when nothing was committed. */
        public long lag() {
            return end - (committed == null ? 0 : committed);
        }
    }

    private ConsumerLag() {
    }

    public static List<PartitionLag> of(Admin admin, String group, String topic) {
        try {
            TopicDescription description = admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic);
            Map<TopicPartition, OffsetSpec> latest = new HashMap<>();
            description.partitions().forEach(p -> latest.put(new TopicPartition(topic, p.partition()), OffsetSpec.latest()));

            Map<TopicPartition, ListOffsetsResultInfo> ends = admin.listOffsets(latest).all().get();
            Map<TopicPartition, OffsetAndMetadata> committed =
                    admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();

            List<PartitionLag> lags = new ArrayList<>();
            for (TopicPartition partition : latest.keySet()) {
                OffsetAndMetadata offset = committed.get(partition);
                lags.add(new PartitionLag(partition, offset == null ? null : offset.offset(), ends.get(partition).offset()));
            }
            lags.sort(Comparator.comparingInt(lag -> lag.partition().partition()));
            return lags;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Could not read the lag of group " + group + ": " + e.getCause().getMessage(), e.getCause());
        }
    }

    public static long total(List<PartitionLag> lags) {
        return lags.stream().mapToLong(PartitionLag::lag).sum();
    }
}

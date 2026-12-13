package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaordering.notification.NotificationListener;
import com.amigoscode.kafkaordering.order.OrderTopic;
import com.amigoscode.kafkaordering.shipping.ShippingListener;
import com.amigoscode.kafkaordering.support.IntegrationTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.common.GroupState;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;

@Tag("task4")
class ParallelismIT extends IntegrationTest {

    @Test
    @DisplayName("Parallelism: every shipping consumer owns at least one partition, so no consumer sits idle")
    void noIdleConsumers() {
        List<Set<TopicPartition>> assignments = shippingAssignmentsOnceEveryPartitionIsTaken();

        long idle = assignments.stream().filter(Set::isEmpty).count();
        assertThat(idle).as(idle + " of " + assignments.size() + " shipping consumers own no partition of "
                + OrderTopic.NAME + " (it has " + orderPartitions() + ")").isZero();
    }

    @Test
    @DisplayName("Parallelism: the broker sees one member in group shipping for every partition of orders")
    void oneMemberPerPartition() {
        shippingAssignmentsOnceEveryPartitionIsTaken();

        ConsumerGroupDescription group = stableGroup(ShippingListener.GROUP);

        assertThat(group.members()).as("members of group " + ShippingListener.GROUP + ", with their partitions")
                .extracting(m -> m.clientId() + " " + m.assignment().topicPartitions())
                .hasSize(orderPartitions());
    }

    @Test
    @DisplayName("Parallelism: each partition of orders belongs to exactly one shipping consumer")
    void eachPartitionHasOneOwner() {
        List<Set<TopicPartition>> assignments = shippingAssignmentsOnceEveryPartitionIsTaken();

        List<TopicPartition> all = new ArrayList<>();
        assignments.forEach(all::addAll);
        assertThat(all).as("partitions assigned across the group").doesNotHaveDuplicates().hasSize(orderPartitions());
    }

    @Test
    @DisplayName("Groups: shipping and notifications are two consumer groups, and each one gets all 30 events")
    void everyGroupGetsEveryEvent() {
        List<String> orderIds = newOrderIds("t4d", 10);

        publishAll(orderIds, true);

        int events = orderIds.size() * SHIPPED_ORDER.size();
        awaitShippingReceived(orderIds, events);
        await().atMost(Duration.ofSeconds(30))
                .until(() -> orderIds.stream().mapToInt(id -> emails.sentFor(id).size()).sum() >= events);
        assertThat(tracker.receivedCount(orderIds)).as("events received by group " + ShippingListener.GROUP).isEqualTo(events);
        assertThat(orderIds.stream().mapToInt(id -> emails.sentFor(id).size()).sum())
                .as("events received by group " + NotificationListener.GROUP).isEqualTo(events);
    }

    /** The partitions of each shipping consumer, read once the group has handed out every partition. */
    private List<Set<TopicPartition>> shippingAssignmentsOnceEveryPartitionIsTaken() {
        int partitions = orderPartitions();
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            Set<TopicPartition> taken = new HashSet<>();
            shippingAssignments().forEach(taken::addAll);
            return taken.size() == partitions;
        });
        return shippingAssignments();
    }

    private List<Set<TopicPartition>> shippingAssignments() {
        MessageListenerContainer container = registry.getListenerContainer(ShippingListener.ID);
        List<Set<TopicPartition>> assignments = new ArrayList<>();
        for (MessageListenerContainer child : ((ConcurrentMessageListenerContainer<?, ?>) container).getContainers()) {
            assignments.add(child.getAssignedPartitions() == null ? Set.of() : Set.copyOf(child.getAssignedPartitions()));
        }
        return assignments;
    }

    private ConsumerGroupDescription stableGroup(String group) {
        await().atMost(Duration.ofSeconds(30)).until(() -> describe(group).groupState() == GroupState.STABLE);
        return describe(group);
    }

    private ConsumerGroupDescription describe(String group) {
        try {
            return admin.describeConsumerGroups(List.of(group)).all().get().get(group);
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }
}

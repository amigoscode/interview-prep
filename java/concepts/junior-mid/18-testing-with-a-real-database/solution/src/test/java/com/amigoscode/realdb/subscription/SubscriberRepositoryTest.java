package com.amigoscode.realdb.subscription;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.realdb.support.PostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

/** The SQL that the fake in SubscriptionServiceTest only pretends to run, on real Postgres. */
@DataJpaTest
class SubscriberRepositoryTest extends PostgresTest {

    @Autowired
    SubscriberRepository subscribers;

    @Test
    void subscribesANewAddress() {
        assertThat(subscribers.subscribe("ann@example.com")).isEqualTo(1);
        assertThat(subscribers.count()).isEqualTo(1);
    }

    @Test
    void theSameAddressInAnyCapitalisationIsSubscribedOnlyOnce() {
        assertThat(subscribers.subscribe("ann@example.com")).isEqualTo(1);
        assertThat(subscribers.subscribe("Ann@Example.COM")).isEqualTo(0);

        assertThat(subscribers.count()).isEqualTo(1);
    }
}

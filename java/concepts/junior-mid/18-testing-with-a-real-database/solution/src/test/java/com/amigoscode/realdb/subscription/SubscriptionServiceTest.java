package com.amigoscode.realdb.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.realdb.subscription.SubscriptionService.Outcome;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the service's own logic, with a fake repository: no Spring, no database, a few
 * milliseconds. They say nothing about the SQL in SubscriberRepository.
 */
class SubscriptionServiceTest {

    private final FakeSubscriberRepository subscribers = new FakeSubscriberRepository();
    private final SubscriptionService service = new SubscriptionService(subscribers);

    @Test
    void aNewAddressIsSubscribed() {
        assertThat(service.subscribe("ann@example.com")).isEqualTo(Outcome.SUBSCRIBED);
    }

    @Test
    void whenTheRepositoryAddsNothingTheAddressWasAlreadySubscribed() {
        service.subscribe("ann@example.com");

        assertThat(service.subscribe("Ann@Example.com")).isEqualTo(Outcome.ALREADY_SUBSCRIBED);
        assertThat(subscribers.count()).isEqualTo(1);
    }

    @Test
    void rejectsSomethingThatIsNotAnEmailAddress() {
        assertThatThrownBy(() -> service.subscribe("ann at example dot com"))
                .isInstanceOf(InvalidEmailException.class);

        assertThat(subscribers.count()).isZero();
    }
}

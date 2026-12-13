package com.amigoscode.kafkaordering.notification;

import com.amigoscode.kafkaordering.order.OrderEvent;
import java.util.Locale;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/** Turns an order event into an email to the customer. */
@Component
public class CustomerNotifier {

    private final EmailGateway emails;

    public CustomerNotifier(EmailGateway emails) {
        this.emails = emails;
    }

    // Sending an email is slow. @Async hands it to a thread pool, so the Kafka consumer does not wait.
    @Async
    public void emailCustomer(OrderEvent event) {
        String subject = "Your order " + event.orderId() + " is " + event.type().name().toLowerCase(Locale.ROOT);
        emails.send(event, subject);
    }
}

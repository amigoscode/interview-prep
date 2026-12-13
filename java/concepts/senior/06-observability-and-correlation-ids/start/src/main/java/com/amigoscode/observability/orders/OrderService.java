package com.amigoscode.observability.orders;

import com.amigoscode.observability.metrics.OrderMetrics;
import com.amigoscode.observability.payment.PaymentClient;
import com.amigoscode.observability.payment.PaymentDeclinedException;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Places an order. One request uses five threads:
 *
 *   the request thread     this method, and the call to the payment service
 *   the pricing pool       PricingService, through CompletableFuture.supplyAsync
 *   a virtual thread       FraudCheck
 *   the payment service    its own threads, in "another service"
 *   an @Async thread       NotificationService, after the answer has gone out
 */
@Service
public class OrderService {

    public static final String ENDPOINT = "POST /api/orders";

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final PricingService pricing;
    private final FraudCheck fraudCheck;
    private final PaymentClient payments;
    private final NotificationService notifications;
    private final OrderMetrics metrics;
    private final ObservationRegistry observations;
    private final Executor pricingExecutor;
    private final Executor fraudCheckExecutor;
    private final AtomicLong ids = new AtomicLong();
    private final AtomicInteger confirmed = new AtomicInteger();

    public OrderService(PricingService pricing, FraudCheck fraudCheck, PaymentClient payments,
                        NotificationService notifications, OrderMetrics metrics, ObservationRegistry observations,
                        @Qualifier("pricingExecutor") Executor pricingExecutor,
                        @Qualifier("fraudCheckExecutor") Executor fraudCheckExecutor) {
        this.pricing = pricing;
        this.fraudCheck = fraudCheck;
        this.payments = payments;
        this.notifications = notifications;
        this.metrics = metrics;
        this.observations = observations;
        this.pricingExecutor = pricingExecutor;
        this.fraudCheckExecutor = fraudCheckExecutor;
    }

    public Order place(OrderRequest request) {
        long orderId = ids.incrementAndGet();
        // The order id is known from here on: put it in the MDC, and take it out again at the end.
        try (MDC.MDCCloseable ignored = MDC.putCloseable("orderId", String.valueOf(orderId))) {
            tagTheRequestSpan(orderId, request.userId());
            log.info("Placing order {}: {} x {} for {}", orderId, request.quantity(), request.sku(), request.userId());

            BigDecimal total = price(orderId, request);
            CompletableFuture.supplyAsync(() -> fraudCheck.passes(request.userId(), total), fraudCheckExecutor).join();

            String paymentId;
            try {
                paymentId = payments.charge(orderId, total, request.card());
            } catch (PaymentDeclinedException e) {
                log.error("Order {} failed: payment declined ({})", orderId, e.reason(), e);
                metrics.failed(ENDPOINT, FailureReason.PAYMENT_DECLINED, request.userId(), orderId);
                throw new OrderFailedException(orderId, FailureReason.PAYMENT_DECLINED,
                        "Payment for order " + orderId + " was declined: " + e.reason(), e);
            }

            log.info("Order {} confirmed, payment {}", orderId, paymentId);
            confirmed.incrementAndGet();
            notifications.sendConfirmation(orderId, request.userId());
            return new Order(orderId, "CONFIRMED", total, paymentId);
        }
    }

    private BigDecimal price(long orderId, OrderRequest request) {
        try {
            return CompletableFuture.supplyAsync(() -> pricing.price(request.sku(), request.quantity()), pricingExecutor)
                    .join();
        } catch (CompletionException e) {
            metrics.failed(ENDPOINT, FailureReason.UNKNOWN_PRODUCT, request.userId(), orderId);
            throw new OrderFailedException(orderId, FailureReason.UNKNOWN_PRODUCT,
                    "Order " + orderId + " failed: " + e.getCause().getMessage(), e.getCause());
        }
    }

    /**
     * The order and the user belong on the span of this request: one value per request is fine on a
     * span, because a span is one request. ("high cardinality": never a metric tag.)
     */
    private void tagTheRequestSpan(long orderId, String userId) {
        Observation current = observations.getCurrentObservation();
        if (current != null) {
            current.highCardinalityKeyValue("order.id", String.valueOf(orderId));
            current.highCardinalityKeyValue("user.id", userId);
        }
    }

    /** How many orders have been confirmed since the application started. */
    public int confirmed() {
        return confirmed.get();
    }
}

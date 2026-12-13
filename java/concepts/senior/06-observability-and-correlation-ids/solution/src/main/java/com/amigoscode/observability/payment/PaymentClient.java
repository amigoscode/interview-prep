package com.amigoscode.observability.payment;

import com.amigoscode.observability.web.CorrelationIdFilter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls the payment service over HTTP. */
@Component
public class PaymentClient {

    private static final Logger log = LoggerFactory.getLogger(PaymentClient.class);

    private static final Pattern ERROR = Pattern.compile("\"error\"\\s*:\\s*\"([^\"]*)\"");

    private final RestClient http;

    /**
     * The RestClient.Builder that Boot auto-configures, not RestClient.builder(): Boot's builder has
     * the observation customizer, so every call is a client span and carries a W3C traceparent
     * header. The interceptor passes our own request id on as well.
     */
    public PaymentClient(RestClient.Builder builder, PaymentServiceStub paymentService) {
        this.http = builder
                .baseUrl(paymentService.baseUrl())
                .requestInterceptor((request, body, execution) -> {
                    String requestId = MDC.get(CorrelationIdFilter.MDC_KEY);
                    if (requestId != null) {
                        request.getHeaders().set(CorrelationIdFilter.HEADER, requestId);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }

    record ChargeReply(String paymentId, String error) {
    }

    /** Charges the card and returns the payment id, or throws PaymentDeclinedException. */
    public String charge(long orderId, BigDecimal amount, String card) {
        log.info("Charging {} for order {}", amount, orderId);
        ChargeReply reply = http.post()
                .uri("/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderId", orderId, "amount", amount.toPlainString(), "card", card))
                .retrieve()
                .onStatus(status -> status.value() == HttpStatus.PAYMENT_REQUIRED.value(), (request, response) -> {
                    Matcher error = ERROR.matcher(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8));
                    throw new PaymentDeclinedException(orderId, error.find() ? error.group(1) : "declined");
                })
                .body(ChargeReply.class);
        return reply.paymentId();
    }
}

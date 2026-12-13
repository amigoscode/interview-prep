package com.amigoscode.money.payment;

import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    /** {"amount": "0.10"}. A JSON number (0.10) is accepted too. */
    public record PaymentRequest(double amount) {
    }

    public record PaymentResponse(long id, double amount, double refunded, String currency, PaymentStatus status) {

        static PaymentResponse from(Payment payment) {
            return new PaymentResponse(payment.getId(), payment.getAmount(), payment.getRefunded(),
                    Payment.CURRENCY.getCurrencyCode(), payment.getStatus());
        }
    }

    public record DailyTotalResponse(LocalDate date, int payments, double total, String currency, long payoutCents) {
    }

    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse capture(@RequestBody PaymentRequest request) {
        return PaymentResponse.from(service.capture(request.amount()));
    }

    @PostMapping("/{id}/refunds")
    public PaymentResponse refund(@PathVariable long id, @RequestBody PaymentRequest request) {
        return PaymentResponse.from(service.refund(id, request.amount()));
    }

    @GetMapping("/daily-total")
    public DailyTotalResponse dailyTotal(@RequestParam(required = false) LocalDate date) {
        PaymentService.DailyTotal total = service.dailyTotal(date == null ? service.today() : date);
        return new DailyTotalResponse(total.date(), total.payments(), total.total(),
                Payment.CURRENCY.getCurrencyCode(), total.payoutCents());
    }
}

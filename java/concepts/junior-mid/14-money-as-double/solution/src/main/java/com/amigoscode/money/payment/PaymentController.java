package com.amigoscode.money.payment;

import com.amigoscode.money.money.AmountFormat;
import java.math.BigDecimal;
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
    public record PaymentRequest(BigDecimal amount) {
    }

    /** Money goes out as a string with the currency's decimals: "0.10", never 0.1 or 1E+1. */
    public record PaymentResponse(long id, String amount, String refunded, String currency, PaymentStatus status) {

        static PaymentResponse from(Payment payment) {
            return new PaymentResponse(payment.getId(),
                    AmountFormat.format(payment.getAmount(), Payment.CURRENCY),
                    AmountFormat.format(payment.getRefunded(), Payment.CURRENCY),
                    Payment.CURRENCY.getCurrencyCode(), payment.getStatus());
        }
    }

    public record DailyTotalResponse(LocalDate date, int payments, String total, String currency, long payoutCents) {
    }

    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse capture(@RequestBody PaymentRequest request) {
        BigDecimal amount = AmountFormat.parse(request.amount(), Payment.CURRENCY, "amount");
        return PaymentResponse.from(service.capture(amount));
    }

    @PostMapping("/{id}/refunds")
    public PaymentResponse refund(@PathVariable long id, @RequestBody PaymentRequest request) {
        BigDecimal amount = AmountFormat.parse(request.amount(), Payment.CURRENCY, "amount");
        return PaymentResponse.from(service.refund(id, amount));
    }

    @GetMapping("/daily-total")
    public DailyTotalResponse dailyTotal(@RequestParam(required = false) LocalDate date) {
        PaymentService.DailyTotal total = service.dailyTotal(date == null ? service.today() : date);
        return new DailyTotalResponse(total.date(), total.payments(),
                AmountFormat.format(total.total(), Payment.CURRENCY), Payment.CURRENCY.getCurrencyCode(),
                total.payoutCents());
    }
}

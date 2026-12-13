package com.amigoscode.money.invoice;

import com.amigoscode.money.money.AmountFormat;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {

    private static final Currency EUR = Currency.getInstance("EUR");

    public record LineRequest(String description, BigDecimal unitPrice, int quantity) {
    }

    /** vatRate is a fraction: "0.20" is 20%. vatRounding and discountPercent are optional. */
    public record QuoteRequest(BigDecimal vatRate, VatRounding vatRounding, Integer discountPercent,
                               List<LineRequest> lines) {
    }

    public record LineResponse(String description, int quantity, String unitPrice, String net, String vat,
                               String gross) {
    }

    public record QuoteResponse(String currency, String vatRate, VatRounding vatRounding, RoundingMode roundingMode,
                                int discountPercent, List<LineResponse> lines, String net, String vat,
                                String gross) {
    }

    private final VatCalculator calculator;
    private final VatRounding defaultRounding;

    public InvoiceController(VatCalculator calculator, @Value("${billing.vat.rounding}") VatRounding defaultRounding) {
        this.calculator = calculator;
        this.defaultRounding = defaultRounding;
    }

    @PostMapping("/quote")
    public QuoteResponse quote(@RequestBody QuoteRequest request) {
        if (request.vatRate() == null || request.lines() == null || request.lines().isEmpty()) {
            throw new IllegalArgumentException("vatRate and at least one line are required");
        }
        VatRounding rounding = request.vatRounding() == null ? defaultRounding : request.vatRounding();
        int discount = request.discountPercent() == null ? 0 : request.discountPercent();
        List<VatCalculator.Line> lines = request.lines().stream()
                .map(line -> new VatCalculator.Line(line.description(),
                        AmountFormat.parse(line.unitPrice(), EUR, "unitPrice"), line.quantity()))
                .toList();

        VatCalculator.Quote quote = calculator.quote(lines, discount, request.vatRate(), rounding);

        List<LineResponse> quotedLines = quote.lines().stream()
                .map(line -> new LineResponse(line.description(), line.quantity(), money(line.unitPrice()),
                        money(line.net()), money(line.vat()), money(line.gross())))
                .toList();
        return new QuoteResponse(EUR.getCurrencyCode(), request.vatRate().toPlainString(), rounding,
                calculator.roundingMode(), discount, quotedLines, money(quote.net()), money(quote.vat()),
                money(quote.gross()));
    }

    private static String money(BigDecimal amount) {
        return AmountFormat.format(amount, EUR);
    }
}

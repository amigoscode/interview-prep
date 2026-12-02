package com.amigoscode.money.split;

import com.amigoscode.money.money.AmountFormat;
import com.amigoscode.money.money.MinorUnits;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/bills")
public class SplitController {

    /** {"amount": "100.00", "currency": "EUR", "people": 3} */
    public record SplitRequest(BigDecimal amount, String currency, int people) {
    }

    public record SplitResponse(String currency, String amount, int people, List<String> parts,
                                List<Long> partsInMinorUnits, String sumOfParts) {
    }

    @PostMapping("/split")
    public SplitResponse split(@RequestBody SplitRequest request) {
        if (request.currency() == null) {
            throw new IllegalArgumentException("currency is required");
        }
        Currency currency = Currency.getInstance(request.currency());
        BigDecimal amount = AmountFormat.parse(request.amount(), currency, "amount");

        List<BigDecimal> parts = BillSplitter.split(amount, currency, request.people());

        BigDecimal sum = parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return new SplitResponse(currency.getCurrencyCode(), AmountFormat.format(amount, currency), request.people(),
                parts.stream().map(part -> AmountFormat.format(part, currency)).toList(),
                parts.stream().map(part -> MinorUnits.toMinor(part, currency)).toList(),
                AmountFormat.format(sum, currency));
    }
}

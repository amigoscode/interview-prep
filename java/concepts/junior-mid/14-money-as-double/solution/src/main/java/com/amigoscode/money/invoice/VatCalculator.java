package com.amigoscode.money.invoice;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Works out the net, VAT and gross of an invoice. All amounts are in euros. */
@Component
public class VatCalculator {

    public record Line(String description, BigDecimal unitPrice, int quantity) {
    }

    /** {@code vat} and {@code gross} are null with ON_TOTAL: the VAT is not worked out per line. */
    public record QuotedLine(String description, BigDecimal unitPrice, int quantity,
                             BigDecimal net, BigDecimal vat, BigDecimal gross) {
    }

    public record Quote(List<QuotedLine> lines, BigDecimal net, BigDecimal vat, BigDecimal gross) {
    }

    private final RoundingMode roundingMode;

    public VatCalculator(@Value("${billing.vat.rounding-mode}") RoundingMode roundingMode) {
        this.roundingMode = roundingMode;
    }

    public RoundingMode roundingMode() {
        return roundingMode;
    }

    public Quote quote(List<Line> lines, int discountPercent, BigDecimal vatRate, VatRounding rounding) {
        List<QuotedLine> quoted = new ArrayList<>();
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal vatOfTheLines = BigDecimal.ZERO;
        for (Line line : lines) {
            BigDecimal lineNet = line.unitPrice().multiply(BigDecimal.valueOf(line.quantity()));
            lineNet = lineNet.subtract(InvoiceMath.percentOf(lineNet, discountPercent));
            net = net.add(lineNet);
            if (rounding == VatRounding.PER_LINE) {
                BigDecimal lineVat = vat(lineNet, vatRate);
                vatOfTheLines = vatOfTheLines.add(lineVat);
                quoted.add(new QuotedLine(line.description(), line.unitPrice(), line.quantity(),
                        lineNet, lineVat, lineNet.add(lineVat)));
            } else {
                quoted.add(new QuotedLine(line.description(), line.unitPrice(), line.quantity(), lineNet, null, null));
            }
        }
        // One rule for the whole invoice. With PER_LINE the invoice VAT IS the sum of the rounded lines,
        // so what the customer reads on the lines always adds up to the total.
        BigDecimal vat = rounding == VatRounding.PER_LINE ? vatOfTheLines : vat(net, vatRate);
        return new Quote(quoted, net, vat, net.add(vat));
    }

    /** The VAT on one amount, rounded to the cent with the configured rounding mode. No double anywhere. */
    public BigDecimal vat(BigDecimal net, BigDecimal vatRate) {
        return net.multiply(vatRate).setScale(2, roundingMode);
    }
}

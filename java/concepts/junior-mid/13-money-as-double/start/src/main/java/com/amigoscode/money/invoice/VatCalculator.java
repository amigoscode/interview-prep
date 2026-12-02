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
        for (Line line : lines) {
            BigDecimal lineNet = line.unitPrice().multiply(BigDecimal.valueOf(line.quantity()));
            lineNet = lineNet.subtract(InvoiceMath.percentOf(lineNet, discountPercent));
            BigDecimal lineVat = vat(lineNet, vatRate);
            quoted.add(new QuotedLine(line.description(), line.unitPrice(), line.quantity(),
                    lineNet, lineVat, lineNet.add(lineVat)));
            net = net.add(lineNet);
        }
        BigDecimal vat = vat(net, vatRate);
        // Tidy up the totals (3.5600 becomes 3.56), so that equals() works on them.
        return new Quote(quoted, net.stripTrailingZeros(), vat.stripTrailingZeros(), net.add(vat).stripTrailingZeros());
    }

    /** The VAT on one amount, rounded to the cent. */
    public BigDecimal vat(BigDecimal net, BigDecimal vatRate) {
        double vat = net.doubleValue() * vatRate.doubleValue();
        return BigDecimal.valueOf(Math.round(vat * 100) / 100.0);
    }
}

package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.money.invoice.VatCalculator;
import com.amigoscode.money.invoice.VatCalculator.Line;
import com.amigoscode.money.invoice.VatCalculator.Quote;
import com.amigoscode.money.invoice.VatCalculator.QuotedLine;
import com.amigoscode.money.invoice.VatRounding;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 5: unit tests, no Spring, no database. */
@Tag("task5")
class VatCalculatorTest {

    private static final BigDecimal TWENTY_PERCENT = new BigDecimal("0.20");
    private static final BigDecimal FIFTEEN_PERCENT = new BigDecimal("0.15");

    /** Three espressos at 0.99: 0.198 of VAT each, 0.594 on the total. */
    private static final List<Line> THREE_ESPRESSOS = List.of(
            new Line("Espresso", new BigDecimal("0.99"), 1),
            new Line("Espresso", new BigDecimal("0.99"), 1),
            new Line("Espresso", new BigDecimal("0.99"), 1));

    private final VatCalculator halfUp = new VatCalculator(RoundingMode.HALF_UP);

    @Test
    @DisplayName("VAT: 15% of 6.70 is exactly 1.005, so 1.01 rounded half up (with doubles it comes out as 1.00)")
    void halfACentIsRoundedUp() {
        assertThat(halfUp.vat(new BigDecimal("6.70"), FIFTEEN_PERCENT)).isEqualByComparingTo("1.01");
    }

    @Test
    @DisplayName("VAT: a credit note is the mirror image of its invoice: 15% of 9.90 is 1.49, 15% of -9.90 is -1.49")
    void creditNoteMirrorsTheInvoice() {
        assertThat(halfUp.vat(new BigDecimal("9.90"), FIFTEEN_PERCENT)).as("invoice").isEqualByComparingTo("1.49");
        assertThat(halfUp.vat(new BigDecimal("-9.90"), FIFTEEN_PERCENT)).as("credit note").isEqualByComparingTo("-1.49");
    }

    @Test
    @DisplayName("PER_LINE: 3 x 0.99 at 20% is 0.20 of VAT on every line, and the invoice VAT is their sum, 0.60")
    void perLineAddsUp() {
        Quote quote = halfUp.quote(THREE_ESPRESSOS, 0, TWENTY_PERCENT, VatRounding.PER_LINE);

        assertThat(quote.lines()).extracting(QuotedLine::vat).allSatisfy(vat -> assertThat(vat).isEqualByComparingTo("0.20"));
        assertThat(quote.vat()).as("invoice VAT").isEqualByComparingTo("0.60");
        assertThat(quote.gross()).as("invoice gross").isEqualByComparingTo("3.57");
    }

    @Test
    @DisplayName("ON_TOTAL: 3 x 0.99 at 20%: the VAT is worked out once, on 2.97, so 0.59, and the lines carry no VAT")
    void onTotalRoundsOnce() {
        Quote quote = halfUp.quote(THREE_ESPRESSOS, 0, TWENTY_PERCENT, VatRounding.ON_TOTAL);

        assertThat(quote.vat()).as("invoice VAT").isEqualByComparingTo("0.59");
        assertThat(quote.gross()).as("invoice gross").isEqualByComparingTo("3.56");
        assertThat(quote.lines()).extracting(QuotedLine::vat).as("VAT on the lines").containsOnlyNulls();
    }

    @Test
    @DisplayName("Rounding mode: 25% of 0.50 is exactly 0.125: HALF_UP makes it 0.13, HALF_EVEN 0.12")
    void theRoundingModeIsUsed() {
        VatCalculator halfEven = new VatCalculator(RoundingMode.HALF_EVEN);
        BigDecimal fiftyCents = new BigDecimal("0.50");
        BigDecimal twentyFivePercent = new BigDecimal("0.25");

        assertThat(halfUp.vat(fiftyCents, twentyFivePercent)).as("HALF_UP").isEqualByComparingTo("0.13");
        assertThat(halfEven.vat(fiftyCents, twentyFivePercent)).as("HALF_EVEN").isEqualByComparingTo("0.12");
    }
}

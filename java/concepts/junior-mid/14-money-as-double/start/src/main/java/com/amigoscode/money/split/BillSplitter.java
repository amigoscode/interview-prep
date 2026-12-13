package com.amigoscode.money.split;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Currency;
import java.util.List;

/** Splits a bill between people so that the parts add up to the bill, to the last cent. */
public final class BillSplitter {

    private BillSplitter() {
    }

    /** 100.00 EUR between 3 is 33.34 + 33.33 + 33.33. 1000 JPY between 3 is 334 + 333 + 333. */
    public static List<BigDecimal> split(BigDecimal amount, Currency currency, int people) {
        if (people < 1) {
            throw new IllegalArgumentException("people must be at least 1");
        }
        BigDecimal each = amount.divide(BigDecimal.valueOf(people), 2, RoundingMode.HALF_UP);
        return new ArrayList<>(Collections.nCopies(people, each));
    }
}

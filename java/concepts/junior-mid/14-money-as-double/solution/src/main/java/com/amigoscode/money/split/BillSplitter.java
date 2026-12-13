package com.amigoscode.money.split;

import com.amigoscode.money.money.MinorUnits;
import java.math.BigDecimal;
import java.util.ArrayList;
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
        // Work in whole minor units (cents, yen, fils): integers divide with a remainder, and the
        // remainder is exactly the number of parts that get one unit more.
        long total = MinorUnits.toMinor(amount, currency);
        long each = Math.floorDiv(total, people);
        long remainder = Math.floorMod(total, people);
        List<BigDecimal> parts = new ArrayList<>();
        for (int i = 0; i < people; i++) {
            long part = i < remainder ? each + 1 : each;
            parts.add(MinorUnits.fromMinor(part, currency));
        }
        return parts;
    }
}

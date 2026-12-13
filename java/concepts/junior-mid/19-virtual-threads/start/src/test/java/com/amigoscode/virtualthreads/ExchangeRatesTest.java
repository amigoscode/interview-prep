package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.virtualthreads.money.ExchangeRates;
import com.amigoscode.virtualthreads.money.UnknownCurrencyException;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 7. Unit tests: whatever you change about how the table is kept, the conversions stay right. */
@Tag("task7")
class ExchangeRatesTest {

    @Test
    @DisplayName("Rates: 100.00 US dollars is 79.00 pounds, 92.00 euros and 15100 yen, also from 100 virtual threads at once")
    void convertsFromAnyThread() throws Exception {
        ExchangeRates rates = new ExchangeRates();
        List<Future<List<BigDecimal>>> results;
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            results = threads.invokeAll(java.util.Collections.nCopies(100, () -> List.of(
                    rates.fromUsd(10_000, "GBP"), rates.fromUsd(10_000, "EUR"), rates.fromUsd(10_000, "JPY"))));
        }
        for (Future<List<BigDecimal>> result : results) {
            assertThat(result.get()).containsExactly(new BigDecimal("79.00"), new BigDecimal("92.00"), new BigDecimal("15100"));
        }
        assertThatThrownBy(() -> rates.fromUsd(10_000, "XYZ")).isInstanceOf(UnknownCurrencyException.class);
    }
}

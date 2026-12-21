package com.amigoscode.protection.quotes;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.protection.quotes.domain.Applicant;
import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Cover;
import com.amigoscode.protection.quotes.domain.CoverType;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Insurer;
import com.amigoscode.protection.quotes.domain.Outcome;
import com.amigoscode.protection.quotes.domain.QuoteComparison;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class QuoteServiceTest {

    private static final Insurer NORTHWIND = new Insurer("northwind", "Northwind Life");
    private static final Insurer SUMMIT = new Insurer("summit", "Summit Protect");
    private static final Clock TWENTY_FIRST_OF_DECEMBER =
            Clock.fixed(LocalDate.of(2026, 12, 21).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);

    private final FakeUnderwritingEngine engine = new FakeUnderwritingEngine();
    private final QuoteService service =
            new QuoteService(engine, new PlatformProperties(List.of(NORTHWIND, SUMMIT)), TWENTY_FIRST_OF_DECEMBER);

    private static Application bornOn(LocalDate dateOfBirth) {
        return new Application(
                new Applicant("Sam Taylor", dateOfBirth, false, 178, 76),
                new Cover(CoverType.LIFE, new BigDecimal("250000"), 25),
                List.of());
    }

    @Test
    void everyInsurerIsAskedWithTheAgeOnTodaysDate() {
        service.compare(bornOn(LocalDate.of(1996, 12, 22)));

        assertThat(engine.agesAsked).containsExactly(29, 29);
    }

    @Test
    void theAnswersComeBackCompared() {
        engine.decides(new Decision(SUMMIT, Outcome.ACCEPT, 0, new BigDecimal("9.00"), List.of()));

        QuoteComparison comparison = service.compare(bornOn(LocalDate.of(1990, 3, 15)));

        assertThat(comparison.quotes()).extracting(decision -> decision.insurer().id())
                .containsExactly("summit", "northwind");
    }

    @Test
    void anInsurerThatIsDownIsUnavailableAndTheOthersAreStillQuoted() {
        engine.isDown("summit");

        QuoteComparison comparison = service.compare(bornOn(LocalDate.of(1990, 3, 15)));

        assertThat(comparison.quotes()).extracting(decision -> decision.insurer().id()).containsExactly("northwind");
        assertThat(comparison.noQuote()).singleElement()
                .satisfies(decision -> assertThat(decision.outcome()).isEqualTo(Outcome.UNAVAILABLE));
    }
}

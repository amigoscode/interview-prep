package com.amigoscode.protection.quotes;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.amigoscode.protection.quotes.domain.Applicant;
import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Cover;
import com.amigoscode.protection.quotes.domain.CoverType;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Insurer;
import com.amigoscode.protection.quotes.domain.Outcome;
import com.amigoscode.protection.quotes.rulesengine.RulesEngineClient;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class QuoteServiceTest {

    @Test
    void quotes() {
        Insurer northwind = new Insurer("northwind", "Northwind Life");
        RulesEngineClient rulesEngine = mock(RulesEngineClient.class);
        when(rulesEngine.decide(any(), any(), anyInt()))
                .thenReturn(new Decision(northwind, Outcome.ACCEPT, 0, new BigDecimal("12.50"), List.of()));
        QuoteService service = new QuoteService(rulesEngine, new PlatformProperties(List.of(northwind)));

        Application application = new Application(
                new Applicant("Sam Taylor", LocalDate.of(1990, 3, 15), false, 178, 76),
                new Cover(CoverType.LIFE, new BigDecimal("250000"), 25),
                List.of());

        List<Decision> decisions = service.decide(application);

        System.out.println(decisions);
    }
}

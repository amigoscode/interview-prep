package com.amigoscode.protection.quotes.rulesengine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.amigoscode.protection.quotes.domain.Applicant;
import com.amigoscode.protection.quotes.domain.Application;
import com.amigoscode.protection.quotes.domain.Cover;
import com.amigoscode.protection.quotes.domain.CoverType;
import com.amigoscode.protection.quotes.domain.Decision;
import com.amigoscode.protection.quotes.domain.Insurer;
import com.amigoscode.protection.quotes.domain.Outcome;
import com.amigoscode.protection.quotes.domain.UnderwritingUnavailableException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** The adapter alone: what it sends, what it makes of the answer, and what it does on failure. */
class RulesEngineClientTest {

    private static final Insurer NORTHWIND = new Insurer("northwind", "Northwind Life");
    private static final Application APPLICATION = new Application(
            new Applicant("Sam Taylor", LocalDate.of(1990, 3, 15), true, 178, 76),
            new Cover(CoverType.CRITICAL_ILLNESS, new BigDecimal("100000"), 20),
            List.of("ASTHMA"));

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final RulesEngineClient client = new RulesEngineClient(builder, "http://rules-engine");

    @Test
    void sendsTheApplicationAndReadsTheDecision() {
        server.expect(requestTo("http://rules-engine/decisions"))
                .andExpect(jsonPath("$.insurerId").value("northwind"))
                .andExpect(jsonPath("$.age").value(36))
                .andExpect(jsonPath("$.smoker").value(true))
                .andExpect(jsonPath("$.coverType").value("CRITICAL_ILLNESS"))
                .andExpect(jsonPath("$.disclosures[0]").value("ASTHMA"))
                .andRespond(withSuccess("""
                        {"insurerId":"northwind","outcome":"ACCEPT","loadingPercent":25,
                         "standardMonthlyPremium":12.50,"reasons":["High blood pressure: +25%"]}
                        """, MediaType.APPLICATION_JSON));

        Decision decision = client.decide(NORTHWIND, APPLICATION, 36);

        assertThat(decision.outcome()).isEqualTo(Outcome.ACCEPT);
        assertThat(decision.loadingPercent()).isEqualTo(25);
        assertThat(decision.standardMonthlyPremium()).isEqualByComparingTo("12.50");
        assertThat(decision.reasons()).containsExactly("High blood pressure: +25%");
        server.verify();
    }

    @Test
    void aFailedCallBecomesUnavailableNotAnHttpError() {
        server.expect(requestTo("http://rules-engine/decisions")).andRespond(withServiceUnavailable());

        assertThatThrownBy(() -> client.decide(NORTHWIND, APPLICATION, 36))
                .isInstanceOf(UnderwritingUnavailableException.class);
    }
}

package com.amigoscode.interview.flight;

import com.amigoscode.interview.flight.rule.LongDistanceTakeOffWindowRule;
import com.amigoscode.interview.flight.rule.MaximumRangeRule;
import com.amigoscode.interview.flight.rule.NightCurfewRule;
import com.amigoscode.interview.flight.rule.WestboundRule;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.io.InputStreamReader;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 13: every code a rule can emit has a message in every language the API speaks. */
class Task13FeedbackMessagesTest {

    static final List<String> CODES = List.of(
            MaximumRangeRule.CODE,
            LongDistanceTakeOffWindowRule.CODE,
            WestboundRule.TAKE_OFF_TOO_LATE,
            WestboundRule.DISTANCE_EXCEEDED,
            NightCurfewRule.CODE);

    @ParameterizedTest
    @ValueSource(strings = {"messages.properties", "messages_es.properties"})
    void everyCodeHasAMessageAndNothingElseIsThere(String file) throws IOException {
        Properties messages = new Properties();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(file)) {
            assertThat(in).as(file).isNotNull();
            messages.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }

        assertThat(messages.stringPropertyNames()).containsExactlyInAnyOrderElementsOf(CODES);
        messages.values().forEach(message -> assertThat((String) message).isNotBlank().doesNotContain("'"));
    }
}

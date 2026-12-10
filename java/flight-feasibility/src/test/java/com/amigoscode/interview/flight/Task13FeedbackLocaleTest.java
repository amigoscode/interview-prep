package com.amigoscode.interview.flight;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.LocaleResolver;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 13: which language the feedback comes back in, whatever the server's own locale is. */
class Task13FeedbackLocaleTest {

    final LocaleResolver resolver = new FeedbackLocaleConfiguration().localeResolver();

    @ParameterizedTest(name = "Accept-Language \"{0}\" -> {1}")
    @CsvSource({
            "'',            en",
            "en,            en",
            "en-GB,         en",
            "es,            es",
            "es-ES,         es",
            "'fr, es;q=0.5', es",
            "fr,            en",
            "de-DE,         en"})
    void picksASupportedLanguageOrEnglish(String acceptLanguage, String expected) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (!acceptLanguage.isEmpty()) {
            request.addHeader("Accept-Language", acceptLanguage);
        }

        assertThat(resolver.resolveLocale(request).getLanguage()).isEqualTo(Locale.of(expected).getLanguage());
    }
}

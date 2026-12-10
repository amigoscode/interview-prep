package com.amigoscode.shortener;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 1: Shorten and Expand. Run with: ./mvnw test -Dcheck=1 */
class Task1ShortenAndExpandCheck {

    @Test
    void expandsWhatItShortened() {
        UrlShortener s = new UrlShortener();
        String code = s.shorten("https://amigoscode.com/courses");
        assertThat(code).isNotBlank();
        assertThat(s.expand(code)).contains("https://amigoscode.com/courses");
    }

    @Test
    void unknownCodeIsEmpty() {
        assertThat(new UrlShortener().expand("nope")).isEmpty();
        assertThat(new UrlShortener().expand(null)).isEmpty();
    }

    @Test
    void differentUrlsGetDifferentCodes() {
        UrlShortener s = new UrlShortener();
        assertThat(s.shorten("https://a.com")).isNotEqualTo(s.shorten("https://b.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "not a url", "ftp://files.example.com", "amigoscode.com", "http://",
                            "https:///no-host", "mailto:someone@example.com"})
    void rejectsInvalidInput(String input) {
        assertThatThrownBy(() -> new UrlShortener().shorten(input)).isInstanceOf(IllegalArgumentException.class);
    }

    /** Schemes are case-insensitive (RFC 3986): HTTPS://... is an https URL. */
    @Test
    void acceptsTheSchemeInAnyCase() {
        UrlShortener s = new UrlShortener();
        String code = s.shorten("HTTPS://amigoscode.com/courses");
        assertThat(s.expand(code)).contains("HTTPS://amigoscode.com/courses");
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> new UrlShortener().shorten(null)).isInstanceOf(IllegalArgumentException.class);
    }
}

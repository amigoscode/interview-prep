package com.amigoscode.shortener;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 2: Idempotent. Run with: ./mvnw test -Dcheck=2 */
class Task2IdempotentCheck {

    @Test
    void sameUrlSameCode() {
        UrlShortener s = new UrlShortener();
        assertThat(s.shorten("https://amigoscode.com")).isEqualTo(s.shorten("https://amigoscode.com"));
    }

    @Test
    void surroundingWhitespaceDoesNotCreateASecondCode() {
        UrlShortener s = new UrlShortener();
        assertThat(s.shorten("https://amigoscode.com")).isEqualTo(s.shorten("  https://amigoscode.com "));
    }
}

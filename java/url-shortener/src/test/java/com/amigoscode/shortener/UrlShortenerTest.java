package com.amigoscode.shortener;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UrlShortenerTest {

    @Nested
    class Story1ShortenAndExpand {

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

    @Nested
    class Story2Idempotent {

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

    @Nested
    class Story3Strategies {

        @Test
        void base62EncodesLikeAnOdometer() {
            assertThat(Base62CounterGenerator.encode(0)).isEqualTo("0");
            assertThat(Base62CounterGenerator.encode(61)).isEqualTo("Z");
            assertThat(Base62CounterGenerator.encode(62)).isEqualTo("10");
            assertThat(Base62CounterGenerator.encode(3_521_614_606_207L)).isEqualTo("ZZZZZZZ"); // 62^7 - 1
        }

        @Test
        void counterStrategyProducesSequentialCodes() {
            UrlShortener s = new UrlShortener(new Base62CounterGenerator(100));
            assertThat(s.shorten("https://a.com")).isEqualTo("1C");
            assertThat(s.shorten("https://b.com")).isEqualTo("1D");
        }

        @Test
        void randomStrategyProducesEightCharacterCodes() {
            UrlShortener s = new UrlShortener(new RandomCodeGenerator());
            assertThat(s.shorten("https://a.com")).hasSize(8).matches("[0-9a-zA-Z]+");
        }

        /** nextInt(bound) always picks the last index, so the code shows the alphabet's size and last letter. */
        @Test
        void randomCodesDrawFromAll62Characters() {
            Random alwaysLast = new Random() {
                @Override
                public int nextInt(int bound) {
                    return bound - 1;
                }
            };
            assertThat(new RandomCodeGenerator(alwaysLast, 8).next()).isEqualTo("ZZZZZZZZ");
        }

        @Test
        void generatorsRejectSettingsThatCannotMakeACode() {
            assertThatThrownBy(() -> new Base62CounterGenerator(-1)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new RandomCodeGenerator(new Random(), 0)).isInstanceOf(IllegalArgumentException.class);
        }

        /** Scripted collision: the second URL is offered "x" again, which is taken, so it gets "y". */
        @Test
        void aTakenCodeIsRetriedAndTheFirstOwnerKeepsIt() {
            Iterator<String> codes = List.of("x", "x", "y").iterator();
            UrlShortener s = new UrlShortener(codes::next);
            assertThat(s.shorten("https://a.com")).isEqualTo("x");
            assertThat(s.shorten("https://b.com")).isEqualTo("y");
            assertThat(s.expand("x")).contains("https://a.com");
            assertThat(s.expand("y")).contains("https://b.com");
        }

        /**
         * A generator that only returns taken codes must fail, not spin forever. The timeout runs the
         * test in a separate thread so that an endless loop fails the test instead of hanging the build.
         */
        @Test
        @Timeout(value = 5, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
        void retriesAreBounded() {
            UrlShortener s = new UrlShortener(() -> "x");
            s.shorten("https://a.com");
            assertThatThrownBy(() -> s.shorten("https://b.com"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no free code");
            assertThat(s.expand("x")).contains("https://a.com");
        }

        @Test
        void collidingRandomCodesAreRetriedNotOverwritten() {
            // One-character codes: only 62 exist, so 20 URLs collide often.
            UrlShortener s = new UrlShortener(new RandomCodeGenerator(new Random(42), 1));
            for (int i = 0; i < 20; i++) s.shorten("https://site" + i + ".com");
            for (int i = 0; i < 20; i++) {
                String code = s.shorten("https://site" + i + ".com");
                assertThat(s.expand(code)).contains("https://site" + i + ".com");
            }
        }
    }
}

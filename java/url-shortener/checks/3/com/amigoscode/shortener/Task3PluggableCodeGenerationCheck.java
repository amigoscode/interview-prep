package com.amigoscode.shortener;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 3: Pluggable Code Generation. Run with: ./mvnw test -Dcheck=3 */
class Task3PluggableCodeGenerationCheck {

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

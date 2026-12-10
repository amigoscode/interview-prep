package com.amigoscode.strings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static com.amigoscode.strings.StringDrills.isValidAbbreviation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 4: Valid Word Abbreviation. Run with: ./mvnw test -Dcheck=valid-word-abbreviation */
class ValidWordAbbreviationCheck {

    private static final String WORD = "substitution";

    @ParameterizedTest(name = "\"{0}\" abbreviates substitution")
    @ValueSource(strings = {"s10n", "su3i1u2on", "12", "substitution", "sub4u3n", "1ubstitutio1"})
    void reportedAndOtherValidAbbreviations(String abbr) {
        assertThat(isValidAbbreviation(WORD, abbr)).isTrue();
    }

    @Test
    void leadingZerosAreInvalid() {
        assertThat(isValidAbbreviation(WORD, "s010n")).isFalse();
        assertThat(isValidAbbreviation(WORD, "012")).isFalse();
    }

    @Test
    void aZeroLengthSkipIsInvalid() {
        assertThat(isValidAbbreviation(WORD, "s0ubstitution")).isFalse();
        assertThat(isValidAbbreviation(WORD, "substitution0")).isFalse();
        assertThat(isValidAbbreviation("", "0")).isFalse();
    }

    @Test
    void aCountThatOverrunsTheWordIsInvalid() {
        assertThat(isValidAbbreviation(WORD, "13")).isFalse();
        assertThat(isValidAbbreviation(WORD, "s11n")).isFalse();
        assertThat(isValidAbbreviation(WORD, "s11")).isTrue();
    }

    @Test
    void anAbbreviationThatStopsShortIsInvalid() {
        assertThat(isValidAbbreviation(WORD, "11")).isFalse();
        assertThat(isValidAbbreviation(WORD, "s9n")).isFalse();
        assertThat(isValidAbbreviation(WORD, "")).isFalse();
    }

    @Test
    void lettersMustMatchExactly() {
        assertThat(isValidAbbreviation(WORD, "s10m")).isFalse();
        assertThat(isValidAbbreviation(WORD, "S10n")).isFalse();
        assertThat(isValidAbbreviation(WORD, "substitutionx")).isFalse();
    }

    @Test
    void adjacentDigitsAreOneCount() {
        // "s55n" reads as s, 55, n, not s, 5, 5, n
        assertThat(isValidAbbreviation(WORD, "s55n")).isFalse();
        assertThat(isValidAbbreviation("a" + "x".repeat(55) + "b", "a55b")).isTrue();
    }

    @Test
    void emptyWord() {
        assertThat(isValidAbbreviation("", "")).isTrue();
        assertThat(isValidAbbreviation("", "1")).isFalse();
        assertThat(isValidAbbreviation("", "a")).isFalse();
    }

    @Test
    @Timeout(value = 1, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void hugeCountsDoNotOverflowOrLoop() {
        assertThat(isValidAbbreviation(WORD, "99999999999999999999")).isFalse();
        assertThat(isValidAbbreviation(WORD, "s4294967306n")).isFalse(); // 2^32 + 10 would wrap an int to 10
    }

    @Test
    void rejectsNullArguments() {
        assertThatThrownBy(() -> isValidAbbreviation(null, "a")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> isValidAbbreviation("a", null)).isInstanceOf(NullPointerException.class);
    }

    /**
     * Oracle: every valid abbreviation of a short word is found by choosing, for each maximal
     * run of characters, whether to keep it or replace it with its length. Random candidate
     * strings must be accepted exactly when they are in that set.
     */
    @Test
    void agreesWithTheEnumeratingOracleOnRandomSmallInputs() {
        Random random = new Random(408);
        int agreedTrue = 0;
        for (int i = 0; i < 2_000; i++) {
            String word = randomWord(random, random.nextInt(7));
            Set<String> valid = allAbbreviations(word);
            for (String abbr : valid) {
                assertThat(isValidAbbreviation(word, abbr)).as("\"%s\" abbreviates \"%s\"", abbr, word).isTrue();
            }
            for (int j = 0; j < 20; j++) {
                String abbr = randomAbbreviationLike(random);
                boolean expected = valid.contains(abbr);
                assertThat(isValidAbbreviation(word, abbr))
                        .as("isValidAbbreviation(\"%s\", \"%s\")", word, abbr)
                        .isEqualTo(expected);
                if (expected) agreedTrue++;
            }
        }
        assertThat(agreedTrue).as("the generator must also hit valid abbreviations").isGreaterThan(200);
    }

    /** Each character is either kept or hidden; each maximal hidden run becomes its length. */
    private static Set<String> allAbbreviations(String word) {
        Set<String> result = new HashSet<>();
        int n = word.length();
        for (int mask = 0; mask < (1 << n); mask++) {
            StringBuilder sb = new StringBuilder();
            int hidden = 0;
            for (int k = 0; k < n; k++) {
                if ((mask & (1 << k)) != 0) {
                    hidden++;
                } else {
                    if (hidden > 0) sb.append(hidden);
                    hidden = 0;
                    sb.append(word.charAt(k));
                }
            }
            if (hidden > 0) sb.append(hidden);
            result.add(sb.toString());
        }
        return result;
    }

    private static String randomWord(Random random, int length) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < length; k++) sb.append("ab".charAt(random.nextInt(2)));
        return sb.toString();
    }

    private static String randomAbbreviationLike(Random random) {
        StringBuilder sb = new StringBuilder();
        int length = random.nextInt(6);
        for (int k = 0; k < length; k++) {
            sb.append(random.nextInt(3) == 0 ? (char) ('0' + random.nextInt(5)) : "ab".charAt(random.nextInt(2)));
        }
        return sb.toString();
    }
}

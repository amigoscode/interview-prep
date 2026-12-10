package com.amigoscode.strings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Random;

import static com.amigoscode.strings.StringDrills.isPalindrome;
import static com.amigoscode.strings.StringDrills.isPalindromeWithStreams;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 5: Palindrome, Then Modern Java. Run with: ./mvnw test -Dcheck=palindrome */
class PalindromeCheck {

    @ParameterizedTest(name = "\"{0}\" is a palindrome")
    @ValueSource(strings = {
            "racecar", "A man, a plan, a canal: Panama", "No 'x' in Nixon", "Was it a car or a cat I saw?",
            "a", "aa", "abba", "12321", "1a2A1", "", " ", ".,!?", "Aa"
    })
    void palindromes(String text) {
        assertThat(isPalindrome(text)).isTrue();
        assertThat(isPalindromeWithStreams(text)).isTrue();
    }

    @ParameterizedTest(name = "\"{0}\" is not a palindrome")
    @ValueSource(strings = {"ab", "race a car", "abca", "0P", "12 3 1", "hello, olleh!x"})
    void notPalindromes(String text) {
        assertThat(isPalindrome(text)).isFalse();
        assertThat(isPalindromeWithStreams(text)).isFalse();
    }

    @Test
    void punctuationOnOneSideOnlyIsSkipped() {
        assertThat(isPalindrome("!!!abc,,cba")).isTrue();
        assertThat(isPalindrome("ab...A")).isTrue();
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> isPalindrome(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> isPalindromeWithStreams(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @Timeout(value = 2, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void longInput() {
        String half = "Ab1, ".repeat(200_000);
        String text = half + new StringBuilder(half).reverse();
        assertThat(isPalindrome(text)).isTrue();
        assertThat(isPalindromeWithStreams(text)).isTrue();
        assertThat(isPalindrome(text + "x")).isFalse();
    }

    /** Oracle: clean the text the slow, obvious way and compare it with its reverse. */
    @Test
    void bothVersionsAgreeWithTheReversingOracleOnRandomInputs() {
        Random random = new Random(125);
        int palindromes = 0;
        for (int i = 0; i < 20_000; i++) {
            String text = randomText(random);
            String cleaned = text.replaceAll("[^A-Za-z0-9]", "").toLowerCase();
            boolean expected = cleaned.equals(new StringBuilder(cleaned).reverse().toString());
            assertThat(isPalindrome(text)).as("isPalindrome(\"%s\")", text).isEqualTo(expected);
            assertThat(isPalindromeWithStreams(text)).as("isPalindromeWithStreams(\"%s\")", text).isEqualTo(expected);
            if (expected) palindromes++;
        }
        assertThat(palindromes).as("the generator must also produce palindromes").isGreaterThan(1_000);
    }

    private static String randomText(Random random) {
        String alphabet = "aAb1 ,!";
        StringBuilder sb = new StringBuilder();
        int length = random.nextInt(7);
        for (int k = 0; k < length; k++) sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return sb.toString();
    }
}

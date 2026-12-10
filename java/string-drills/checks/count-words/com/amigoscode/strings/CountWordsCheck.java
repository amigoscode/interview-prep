package com.amigoscode.strings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.amigoscode.strings.StringDrills.countWords;
import static org.assertj.core.api.Assertions.assertThat;

/** Task 1: Count the Words. Run with: ./mvnw test -Dcheck=count-words */
class CountWordsCheck {

    @Test
    void countsWordsSeparatedBySingleSpaces() {
        assertThat(countWords("the quick brown fox")).isEqualTo(4);
    }

    @Test
    void singleWord() {
        assertThat(countWords("hello")).isEqualTo(1);
        assertThat(countWords("a")).isEqualTo(1);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "     ", "\t", "\n", " \t\r\n "})
    void nullEmptyAndBlankHaveNoWords(String text) {
        assertThat(countWords(text)).isZero();
    }

    @Test
    void multipleSpacesBetweenWordsCountOnce() {
        assertThat(countWords("a   b")).isEqualTo(2);
        assertThat(countWords("one  two     three")).isEqualTo(3);
    }

    @Test
    void leadingAndTrailingWhitespaceIsIgnored() {
        assertThat(countWords("   padded words   ")).isEqualTo(2);
        assertThat(countWords("\n\tpadded\n")).isEqualTo(1);
    }

    @Test
    void tabsAndNewlinesSeparateWords() {
        assertThat(countWords("one\ttwo\nthree\r\nfour")).isEqualTo(4);
        assertThat(countWords("line one\n\nline two")).isEqualTo(4);
    }

    @Test
    void punctuationAttachedToAWordDoesNotSplitIt() {
        assertThat(countWords("Hello, world!")).isEqualTo(2);
        assertThat(countWords("don't stop")).isEqualTo(2);
    }

    @Test
    void standalonePunctuationIsNotAWord() {
        assertThat(countWords("a - b")).isEqualTo(2);
        assertThat(countWords("... !!! ?")).isZero();
        assertThat(countWords("wait ... what")).isEqualTo(2);
    }

    @Test
    void digitsCountAsWords() {
        assertThat(countWords("route 66")).isEqualTo(2);
    }
}

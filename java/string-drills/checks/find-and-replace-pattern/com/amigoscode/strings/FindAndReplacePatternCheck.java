package com.amigoscode.strings;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.amigoscode.strings.StringDrills.findAndReplacePattern;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 2: Find and Replace Pattern. Run with: ./mvnw test -Dcheck=find-and-replace-pattern */
class FindAndReplacePatternCheck {

    @Test
    void reportedExample() {
        List<String> words = List.of("aabbcc", "aakkff", "akkffkk", "tjjiijj", "deftg");
        assertThat(findAndReplacePattern(words, "mnnssnn")).containsExactly("akkffkk", "tjjiijj");
    }

    @Test
    void keepsInputOrder() {
        List<String> words = List.of("zyy", "abb", "mee", "xyz");
        assertThat(findAndReplacePattern(words, "abb")).containsExactly("zyy", "abb", "mee");
    }

    @Test
    void differentLengthsNeverMatch() {
        assertThat(findAndReplacePattern(List.of("ab", "abcd", "abc"), "xyz")).containsExactly("abc");
    }

    @Test
    void twoPatternLettersMayNotMapToTheSameWordLetter() {
        assertThat(findAndReplacePattern(List.of("xyy", "xxx"), "abb")).containsExactly("xyy");
        assertThat(findAndReplacePattern(List.of("xxx"), "abc")).isEmpty();
    }

    @Test
    void oneLetterMayNotMapToTwo() {
        assertThat(findAndReplacePattern(List.of("abc", "aaa"), "xxx")).containsExactly("aaa");
    }

    @Test
    void aWordMatchesItself() {
        assertThat(findAndReplacePattern(List.of("abcabc"), "abcabc")).containsExactly("abcabc");
    }

    @Test
    void emptyInputs() {
        assertThat(findAndReplacePattern(List.of(), "abb")).isEmpty();
        assertThat(findAndReplacePattern(List.of("", "a"), "")).containsExactly("");
    }

    @Test
    void duplicatesAreKept() {
        assertThat(findAndReplacePattern(List.of("mee", "mee"), "abb")).containsExactly("mee", "mee");
    }

    @Test
    void rejectsNullArguments() {
        assertThatThrownBy(() -> findAndReplacePattern(null, "a")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> findAndReplacePattern(List.of("a"), null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void resultIsNotAViewOfTheInput() {
        List<String> words = new ArrayList<>(List.of("abb"));
        List<String> result = findAndReplacePattern(words, "xyy");
        words.clear();
        assertThat(result).containsExactly("abb");
    }
}

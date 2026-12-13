package com.amigoscode.realdb.check;

import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.realdb.check.probe.StudentSuite;
import com.amigoscode.realdb.check.probe.StudentSuite.TestResult;
import com.amigoscode.realdb.check.probe.StudentSuite.Variant;
import com.amigoscode.realdb.check.support.YourSuite;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 6: every test owns its data. Order, company and the value of a generated id do not matter. */
@Tag("task6")
class IsolationIT {

    @Test
    @DisplayName("Your suite: every test that passes in the full run also passes when it runs on its own")
    void eachTestAlone() {
        List<String> broken = YourSuite.brokenBy(StudentSuite.eachAlone());
        if (!broken.isEmpty()) {
            fail("These tests pass in the full run and fail on their own. They depend on what ran before them:"
                    + " data another test created, or rows nobody cleaned up:\n"
                    + String.join("\n", broken));
        }
    }

    @Test
    @DisplayName("Your suite: every test gives the same result with classes and methods run from Z to A")
    void reverseOrder() {
        Map<String, TestResult> reversed = YourSuite.byName(StudentSuite.run(Variant.REVERSED));
        List<String> different = new ArrayList<>();
        for (TestResult test : StudentSuite.run(Variant.AS_IS).tests()) {
            TestResult other = reversed.get(test.name());
            if (other != null && other.passed() != test.passed()) {
                different.add(test.name() + (test.passed() ? " passes A to Z, fails Z to A: " + other.failure()
                        : " fails A to Z, passes Z to A: " + test.failure()));
            }
        }
        if (!different.isEmpty()) {
            fail("The order changes the result. Some test leaves data behind that another one trips over:\n"
                    + String.join("\n", different));
        }
    }

    @Test
    @DisplayName("Your suite: no test depends on the value of a generated id (every sequence moved on by 1000 before each test)")
    void noGeneratedIdValues() {
        List<String> broken = YourSuite.brokenBy(YourSuite.byName(StudentSuite.run(Variant.SHIFTED_IDS)));
        if (!broken.isEmpty()) {
            fail("These tests pass in the first run and fail in this one:\n" + String.join("\n", broken)
                    + "\nA test that expects a literal id fails here: assert on the id the code gave back."
                    + " So does a test that trips over rows earlier runs left behind.");
        }
    }
}

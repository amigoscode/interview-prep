package com.amigoscode.realdb.check;

import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.realdb.check.probe.StudentSuite;
import com.amigoscode.realdb.check.probe.StudentSuite.Run;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Baseline. Your suite must be green on the code as it is: start/ is, and solution/ is. */
@Tag("baseline")
class YourSuiteIT {

    @Test
    @DisplayName("Your suite: every test passes on the code as it is")
    void everyTestPasses() {
        Run run = StudentSuite.run(StudentSuite.Variant.AS_IS);
        if (!run.allPassed()) {
            fail(run.failed().size() + " of " + run.tests().size() + " tests fail:\n"
                    + String.join("\n", run.failed().stream().map(test -> test.name() + ": " + test.failure()).toList()));
        }
    }
}

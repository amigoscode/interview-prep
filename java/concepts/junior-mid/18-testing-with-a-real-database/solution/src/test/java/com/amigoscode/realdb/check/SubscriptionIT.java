package com.amigoscode.realdb.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.realdb.check.probe.Recording;
import com.amigoscode.realdb.check.probe.StudentSuite;
import com.amigoscode.realdb.check.probe.StudentSuite.TestResult;
import com.amigoscode.realdb.check.probe.StudentSuite.Variant;
import com.amigoscode.realdb.check.support.ProductionTest;
import com.amigoscode.realdb.check.support.YourSuite;
import com.amigoscode.realdb.subscription.SubscriptionService.Outcome;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/** Task 4: the SQL behind subscribe is tested on Postgres, the service's logic keeps its fake. */
@Tag("task4")
@TestMethodOrder(MethodOrderer.DisplayName.class)
class SubscriptionIT extends ProductionTest {

    @Test
    @DisplayName("Production: subscribing ann@example.com, then Ann@Example.COM, keeps one subscriber and answers ALREADY_SUBSCRIBED (on Postgres)")
    void subscribeTwice() {
        Outcome first = expectNoError("Subscribing ann@example.com", () -> subscriptions.subscribe("ann@example.com"));
        Outcome second = expectNoError("Subscribing Ann@Example.COM", () -> subscriptions.subscribe("Ann@Example.COM"));

        assertThat(first).isEqualTo(Outcome.SUBSCRIBED);
        assertThat(second).isEqualTo(Outcome.ALREADY_SUBSCRIBED);
        assertThat(jdbc.queryForObject("select count(*) from subscriber", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("Your suite: catches the ON CONFLICT bug (a test fails when subscribe uses ON CONFLICT (email))")
    void catchesTheOnConflictBug() {
        YourSuite.catches(Variant.ON_CONFLICT_BUG,
                "Call SubscriberRepository.subscribe in a test that runs on Postgres with the Flyway schema."
                        + " The fake in SubscriptionServiceTest never runs the SQL.");
    }

    @Test
    @DisplayName("Your suite: SubscriptionServiceTest still tests the service's logic with the fake, with no Spring and no database")
    void theFakeStaysForTheLogic() {
        List<TestResult> tests = StudentSuite.run(Variant.AS_IS).tests().stream()
                .filter(test -> test.simpleClassName().equals("SubscriptionServiceTest"))
                .toList();
        if (tests.isEmpty()) {
            fail("SubscriptionServiceTest is gone. Keep it: a fake is the right tool for the service's own logic"
                    + " (the email check, what 0 rows means). Only the SQL needs the database.");
        }
        assertThat(tests).as("SubscriptionServiceTest results").allMatch(TestResult::passed);
        boolean startedSpring = Recording.classes().keySet().stream()
                .anyMatch(type -> type.getSimpleName().equals("SubscriptionServiceTest"));
        assertThat(startedSpring).as("SubscriptionServiceTest started a Spring context").isFalse();
    }
}

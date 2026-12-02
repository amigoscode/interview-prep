package com.amigoscode.realdb.check;

import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.realdb.check.probe.Recording;
import com.amigoscode.realdb.check.probe.Recording.ContextInfo;
import com.amigoscode.realdb.check.probe.StudentSuite;
import com.amigoscode.realdb.check.probe.StudentSuite.Variant;
import com.amigoscode.realdb.check.support.YourSuite;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 5: one Postgres container and as few Spring contexts as possible for the whole suite. Counted,
 * not timed: the probe records every context your suite starts and the Postgres server behind it.
 */
@Tag("task5")
class OneContainerIT {

    @BeforeEach
    void runYourSuite() {
        StudentSuite.run(Variant.AS_IS);
    }

    @Test
    @DisplayName("Your suite: every Spring test runs on PostgreSQL (no H2 left)")
    void everySpringTestOnPostgres() {
        List<String> notPostgres = Recording.classes().entrySet().stream()
                .filter(entry -> !entry.getValue().database.isPostgres())
                .map(entry -> entry.getKey().getSimpleName() + ": " + entry.getValue().database.describe())
                .toList();
        if (Recording.classes().isEmpty()) {
            fail("None of your tests started Spring, so none of them ran on a database.");
        }
        if (!notPostgres.isEmpty()) {
            fail("These test classes do not run on PostgreSQL:\n" + String.join("\n", notPostgres));
        }
    }

    @Test
    @DisplayName("Your suite: one Postgres container for the whole run, shared by every test class")
    void oneContainer() {
        List<String> servers = Recording.contexts().stream()
                .map(context -> context.database.serverId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (servers.size() != 1) {
            fail("Your tests talked to " + servers.size() + " Postgres servers (containers). Expected exactly 1.\n"
                    + YourSuite.databases());
        }
    }

    @Test
    @DisplayName("Your suite: at most 2 Spring contexts, one per kind of test (@DataJpaTest, @SpringBootTest)")
    void fewContexts() {
        List<ContextInfo> contexts = Recording.contexts();
        if (contexts.size() > 2) {
            fail(contexts.size() + " Spring contexts were started. Test classes of the same kind should share one:\n"
                    + contexts.stream()
                            .map(context -> "context " + context.number + " " + context.kind + ": "
                                    + context.testClasses.stream().map(Class::getSimpleName).collect(Collectors.joining(", ")))
                            .collect(Collectors.joining("\n"))
                    + "\nLook for what differs: properties, @Import, @DirtiesContext, @MockitoBean, @ActiveProfiles, the container.");
        }
    }
}

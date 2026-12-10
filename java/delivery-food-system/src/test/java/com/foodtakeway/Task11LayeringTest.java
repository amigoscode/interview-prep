package com.foodtakeway;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 11: the layers only depend inwards. domain knows nobody; service knows domain (and the
 * repository interface); api and events are adapters around the service. A cheap stand-in for ArchUnit.
 */
class Task11LayeringTest {

    private static final Path ORDER = SourceFiles.ROOT.resolve("order");

    @Test
    void domainDependsOnNoOtherLayerAndNoWebOrKafka() {
        assertNoImports("domain", "com\\.foodtakeway\\.order\\.(api|service|persistence|events|config)\\b",
                "org\\.springframework\\.(web|kafka)\\b");
    }

    @Test
    void serviceDoesNotKnowAboutHttpOrKafka() {
        assertNoImports("service", "com\\.foodtakeway\\.order\\.(api|events)\\b",
                "org\\.springframework\\.(web|kafka)\\b");
    }

    @Test
    void controllerGoesThroughTheServiceNotTheRepository() {
        assertNoImports("api", "com\\.foodtakeway\\.order\\.(persistence|events)\\b", "org\\.springframework\\.kafka\\b");
    }

    @Test
    void kafkaAdapterDoesNotKnowAboutHttp() {
        assertNoImports("events", "com\\.foodtakeway\\.order\\.api\\b", "org\\.springframework\\.web\\b");
    }

    private static void assertNoImports(String layer, String... forbidden) {
        Pattern pattern = Pattern.compile("^import\\s+(static\\s+)?(" + String.join("|", forbidden) + ")", Pattern.MULTILINE);
        List<Path> offenders = SourceFiles.all().stream()
                .filter(file -> file.startsWith(ORDER.resolve(layer)))
                .filter(file -> pattern.matcher(SourceFiles.code(file)).find())
                .toList();
        assertThat(SourceFiles.all()).anyMatch(file -> file.startsWith(ORDER.resolve(layer)));
        assertThat(offenders).as("%s classes with forbidden imports", layer).isEmpty();
    }
}

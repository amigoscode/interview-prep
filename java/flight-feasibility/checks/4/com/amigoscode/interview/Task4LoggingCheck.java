package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 4: Replace System.out.println with Proper Logging. Run with: ./mvnw test -Dcheck=4 */
class Task4LoggingCheck {

    static final Path MAIN_SOURCES = Path.of("src/main/java");

    @Test
    void nothingInSrcMainPrintsToTheConsoleDirectly() throws IOException {
        assertThat(sourcesContaining("System.out.print")).isEmpty();
        assertThat(sourcesContaining("System.err.print")).isEmpty();
    }

    @Test
    void theCodeLogsThroughSlf4j() throws IOException {
        List<Path> withLogger = sourcesContaining("LoggerFactory.getLogger(");
        List<Path> withLombok = sourcesContaining("@Slf4j");

        assertThat(withLogger.size() + withLombok.size())
                .as("no class in src/main uses LoggerFactory.getLogger(...) or @Slf4j")
                .isPositive();
    }

    static List<Path> sourcesContaining(String text) throws IOException {
        try (Stream<Path> files = Files.walk(MAIN_SOURCES)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> read(file).contains(text))
                    .toList();
        }
    }

    static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

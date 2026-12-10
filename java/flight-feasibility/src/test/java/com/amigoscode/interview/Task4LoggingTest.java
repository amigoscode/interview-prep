package com.amigoscode.interview;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 4: SLF4J, not System.out. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class Task4LoggingTest {

    static final Path MAIN_SOURCES = Path.of("src/main/java");

    @Value("${local.server.port}")
    int port;

    @Test
    void nothingInSrcMainPrintsToTheConsoleDirectly() throws IOException {
        assertThat(sourcesContaining("System.out.print")).isEmpty();
        assertThat(sourcesContaining("System.err.print")).isEmpty();
        assertThat(sourcesContaining("printStackTrace(")).isEmpty();
    }

    @Test
    void theCodeLogsThroughSlf4j() throws IOException {
        assertThat(sourcesContaining("LoggerFactory.getLogger(")).isNotEmpty();
    }

    @Test
    void anAssessmentIsLoggedAtInfoWithTheFlightNumber(CapturedOutput output) {
        new FlightApi(port).assess(FlightApi.flight().set("flightNumber", "LOG4242"));

        assertThat(output.getOut().lines().filter(line -> line.contains("LOG4242")))
                .singleElement()
                .satisfies(line -> assertThat(line).contains("INFO").contains("Assessing flight LOG4242"));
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
            throw new java.io.UncheckedIOException(e);
        }
    }
}

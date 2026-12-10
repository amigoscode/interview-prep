package com.foodtakeway;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 2: Replace System.out.println with Proper Logging. Reads the source; no app needed.
 *
 * Run with: ./mvnw test -Dcheck=2
 */
class Task2LoggingCheck {

    private static final Pattern CONSOLE_PRINT = Pattern.compile("System\\s*\\.\\s*(out|err)\\b|\\.printStackTrace\\s*\\(");
    private static final Pattern SLF4J = Pattern.compile("@Slf4j\\b|LoggerFactory\\s*\\.\\s*getLogger\\s*\\(");

    @Test
    void noSystemOutOrErrInTheMainPackage() {
        List<Path> offenders = CheckSources.all().stream()
                .filter(file -> CONSOLE_PRINT.matcher(CheckSources.code(file)).find())
                .toList();
        assertThat(offenders).as("files under %s that print to the console", CheckSources.ROOT).isEmpty();
    }

    @Test
    void theOrderCodeUsesAnSlf4jLogger() {
        List<Path> withLogger = CheckSources.all().stream()
                .filter(file -> SLF4J.matcher(CheckSources.code(file)).find())
                .toList();
        assertThat(withLogger).as("files using @Slf4j or LoggerFactory.getLogger()").isNotEmpty();
    }
}

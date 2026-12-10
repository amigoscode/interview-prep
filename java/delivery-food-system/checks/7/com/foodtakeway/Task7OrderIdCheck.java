package com.foodtakeway;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 7: Fix Order ID Generation. Ids are unique, even for orders placed at the same moment.
 *
 * Run with: ./mvnw test -Dcheck=7
 */
class Task7OrderIdCheck extends CheckApplication {

    private static final Pattern JAVA_UTIL_RANDOM =
            Pattern.compile("java\\.util\\.Random\\b|\\bnew\\s+Random\\s*\\(|\\bThreadLocalRandom\\b");

    @Test
    void ordersPlacedAtTheSameTimeGetDifferentIds() {
        List<CompletableFuture<HttpResponse<String>>> calls = IntStream.range(0, 20)
                .mapToObj(i -> postAsync("/order", orderJson("task7-" + i + "@example.com", "10." + i)))
                .toList();

        List<String> orderIds = calls.stream().map(CheckApplication::await).map(CheckApplication::orderIdOf).toList();

        assertThat(orderIds).hasSize(20).doesNotHaveDuplicates();
    }

    @Test
    void noJavaUtilRandomInTheMainCode() {
        List<Path> offenders = CheckSources.all().stream()
                .filter(file -> JAVA_UTIL_RANDOM.matcher(CheckSources.code(file)).find())
                .toList();
        assertThat(offenders).as("files under %s using java.util.Random", CheckSources.ROOT).isEmpty();
    }
}

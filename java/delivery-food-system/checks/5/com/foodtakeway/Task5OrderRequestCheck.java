package com.foodtakeway;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 5: Separate OrderRequest DTO into Its Own File. Run with: ./mvnw test -Dcheck=5 */
class Task5OrderRequestCheck extends CheckApplication {

    private static final Pattern PUBLIC_ORDER_REQUEST =
            Pattern.compile("public\\s+(final\\s+)?(class|record)\\s+OrderRequest\\b");

    @Test
    void orderRequestIsAPublicTopLevelTypeInASubPackage() {
        List<Class<?>> requests = CheckTypes.named("OrderRequest");
        assertThat(requests).as("a class named OrderRequest under com.foodtakeway").hasSize(1);
        Class<?> request = requests.get(0);

        assertThat(request.isMemberClass()).as("OrderRequest is not nested in another class").isFalse();
        assertThat(Modifier.isPublic(request.getModifiers())).as("OrderRequest is public").isTrue();
        assertThat(request.getPackageName()).as("OrderRequest's package")
                .startsWith("com.foodtakeway.").isNotEqualTo("com.foodtakeway");
    }

    @Test
    void orderRequestHasItsOwnFile() {
        List<Path> files = CheckSources.all().stream()
                .filter(file -> file.getFileName().toString().equals("OrderRequest.java"))
                .toList();
        assertThat(files).as("OrderRequest.java under %s", CheckSources.ROOT).hasSize(1);
        assertThat(PUBLIC_ORDER_REQUEST.matcher(CheckSources.code(files.get(0))).find())
                .as("OrderRequest.java declares public class/record OrderRequest").isTrue();
        assertThat(Files.exists(CheckSources.ROOT.resolve("OrderRequest.java")))
                .as("OrderRequest.java sits in a sub-package, not directly in com/foodtakeway").isFalse();
    }

    @Test
    void orderRequestHasPrivateFieldsWithGetters() {
        CheckTypes.assertEncapsulated(CheckTypes.named("OrderRequest").get(0));
    }

    @Test
    void theControllerStillAcceptsAnOrder() {
        assertThat(placeOrder("task5@example.com", "30.0").statusCode()).isBetween(200, 299);
    }
}

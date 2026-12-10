package com.amigoscode.interview.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Task 2: Move the Secret Out of the Repository. Run with: ./mvnw test -Dcheck=2
 *
 * The app starts when it is given a hash, and needs no real secret to do so.
 */
@SpringBootTest(properties = "app.admin.password-hash=$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")
class Task2ContextLoadsCheck {

    @Test
    void contextLoads() {
    }

}

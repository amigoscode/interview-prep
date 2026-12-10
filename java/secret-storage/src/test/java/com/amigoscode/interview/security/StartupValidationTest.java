package com.amigoscode.interview.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;

import com.amigoscode.interview.SecretStorageApplication;

/**
 * The app must refuse to start without a usable secret, rather than start and fail later.
 */
class StartupValidationTest {

    // bcrypt hash of "test-password", cost 4
    private static final String HASH = "$2y$04$M9yAIlLg2mUCwlzLYs38Te/G7zrQO7OBRLdO2uSmYgOwD07htHS.e";

    @Test
    void refusesToStartWithoutAHash() {
        assertThatThrownBy(() -> start("--app.admin.password-hash="))
                .rootCause()
                .hasMessageContaining("passwordHash")
                .hasMessageContaining("ADMIN_PASSWORD_HASH");
    }

    @Test
    void refusesToStartWithAPlaintextPassword() {
        assertThatThrownBy(() -> start("--app.admin.password-hash=SuperSecretPassword123!"))
                .rootCause()
                .hasMessageContaining("must be a bcrypt hash");
    }

    // The tests above set app.admin.password-hash directly, so they pass whatever application.yml
    // says. These two go through ADMIN_PASSWORD_HASH, the variable the README tells people to set.

    @Test
    void readsTheHashFromAdminPasswordHash() {
        try (ConfigurableApplicationContext app = new SpringApplicationBuilder(SecretStorageApplication.class)
                .run("--ADMIN_PASSWORD_HASH=" + HASH, "--server.port=0")) {
            assertThat(app.getBean(AdminProperties.class).passwordHash()).isEqualTo(HASH);
        }
    }

    // Fails if application.yml ever holds a value or a default again. The machine's own
    // environment is left out, in case ADMIN_PASSWORD_HASH is set on it.
    @Test
    void refusesToStartWhenAdminPasswordHashIsNotSet() {
        StandardEnvironment noVariables = new StandardEnvironment();
        noVariables.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);

        assertThatThrownBy(() -> new SpringApplicationBuilder(SecretStorageApplication.class)
                .environment(noVariables)
                .run("--server.port=0")
                .close())
                .rootCause()
                .hasMessageContaining("ADMIN_PASSWORD_HASH");
    }

    // Passed as a command-line argument, which outranks application.yml and any
    // ADMIN_PASSWORD_HASH on the machine. Default properties would be overridden by both.
    private static void start(String argument) {
        new SpringApplicationBuilder(SecretStorageApplication.class)
                .run(argument, "--server.port=0")
                .close();
    }

}

package com.amigoscode.realdb.check.support;

import java.util.Map;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * Puts the checks' Postgres URL into the environment as an ordinary property source, the way
 * application.properties would. (A @DynamicPropertySource URL is treated differently by @DataJpaTest.)
 */
public class UrlFromProperties implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var postgres = CheckPostgres.container();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("like-application-properties", Map.of(
                "spring.datasource.url", postgres.getJdbcUrl(),
                "spring.datasource.username", postgres.getUsername(),
                "spring.datasource.password", postgres.getPassword())));
    }
}

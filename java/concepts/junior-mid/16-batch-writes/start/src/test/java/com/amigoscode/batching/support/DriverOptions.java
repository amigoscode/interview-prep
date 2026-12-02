package com.amigoscode.batching.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/**
 * The tests talk to a Postgres started by Testcontainers, on its own URL. Driver options you add to
 * spring.datasource.url in application.properties (everything after the "?") are copied onto that
 * URL, so they apply in the tests exactly as they do in ./demo.
 */
final class DriverOptions {

    /** "&amp;reWriteBatchedInserts=true", or "" when the URL in application.properties has no options. */
    static String fromApplicationProperties() {
        Properties properties = new Properties();
        try (InputStream in = DriverOptions.class.getResourceAsStream("/application.properties")) {
            if (in == null) {
                return "";
            }
            properties.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String url = properties.getProperty("spring.datasource.url", "");
        int query = url.indexOf('?');
        if (query < 0) {
            return "";
        }
        String options = url.substring(query + 1);
        if (options.endsWith("}")) {
            options = options.substring(0, options.length() - 1);
        }
        return options.isBlank() ? "" : "&" + options;
    }

    private DriverOptions() {
    }
}

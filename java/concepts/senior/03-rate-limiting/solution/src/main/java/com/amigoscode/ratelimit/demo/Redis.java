package com.amigoscode.ratelimit.demo;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Talks to Redis straight from Java with Lettuce, the client Spring uses, so nobody needs redis-cli.
 * Same defaults as application.properties.
 */
final class Redis implements AutoCloseable {

    static final String HOST = env("REDIS_HOST", "localhost");
    static final int PORT = Integer.parseInt(env("REDIS_PORT", "6391"));

    private final RedisClient client;
    private final StatefulRedisConnection<String, String> connection;

    private Redis() {
        quietLogging();
        RedisURI uri = RedisURI.builder().withHost(HOST).withPort(PORT).withTimeout(Duration.ofSeconds(2)).build();
        client = RedisClient.create(uri);
        try {
            connection = client.connect();
        } catch (RuntimeException e) {
            client.shutdown(Duration.ZERO, Duration.ofSeconds(1));
            throw e;
        }
    }

    /** Connects, or prints what to do and returns null when Redis is not reachable. */
    static Redis connectOrExplain() {
        try {
            return new Redis();
        } catch (RuntimeException e) {
            System.out.println();
            System.out.println("Cannot reach Redis at " + HOST + ":" + PORT);
            System.out.println("Start it first, from this folder:");
            System.out.println();
            System.out.println("    docker compose up -d");
            System.out.println();
            String error = e.getMessage() == null ? "" : e.getMessage().lines().findFirst().orElse("");
            System.out.println("(" + error + ")");
            return null;
        }
    }

    RedisCommands<String, String> commands() {
        return connection.sync();
    }

    @Override
    public void close() {
        connection.close();
        client.shutdown(Duration.ZERO, Duration.ofSeconds(1));
    }

    static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    /** Netty and Lettuce log at DEBUG when nothing else configures logging. Keep the output readable. */
    static void quietLogging() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(Level.WARN);
            context.getLogger("io.netty.resolver.dns").setLevel(Level.ERROR);
        }
    }
}

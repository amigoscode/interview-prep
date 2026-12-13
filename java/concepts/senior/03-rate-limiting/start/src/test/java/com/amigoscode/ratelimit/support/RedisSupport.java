package com.amigoscode.ratelimit.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * For tests that use the limiters directly, without Spring Boot. Each call to {@link #newInstance()}
 * is a separate connection to the same Redis: one per "instance" of the application.
 */
public final class RedisSupport implements AutoCloseable {

    private final List<LettuceConnectionFactory> factories = new ArrayList<>();
    private final StringRedisTemplate admin;

    public RedisSupport() {
        admin = newInstance();
    }

    public StringRedisTemplate newInstance() {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration(
                Containers.REDIS.getHost(), Containers.REDIS.getMappedPort(6379));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(config);
        factory.afterPropertiesSet();
        factory.start();
        factories.add(factory);
        return new StringRedisTemplate(factory);
    }

    public void flush() {
        admin.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushDb();
            connection.scriptingCommands().scriptFlush();
            return null;
        });
    }

    /** Seconds until {@code key} expires: -1 means never, -2 means there is no such key. */
    public long ttl(String key) {
        Long ttl = admin.getExpire(key);
        return ttl == null ? -2 : ttl;
    }

    public Set<String> keys(String pattern) {
        return admin.keys(pattern);
    }

    public String get(String key) {
        return admin.opsForValue().get(key);
    }

    public boolean scriptCached(String sha1) {
        List<Boolean> exists = admin.execute((RedisCallback<List<Boolean>>) connection ->
                connection.scriptingCommands().scriptExists(sha1));
        return exists != null && Boolean.TRUE.equals(exists.get(0));
    }

    public StringRedisTemplate admin() {
        return admin;
    }

    @Override
    public void close() {
        factories.forEach(LettuceConnectionFactory::destroy);
    }

    /** Lets a test talk to Redis directly when it needs a command this class does not wrap. */
    public <T> T execute(RedisCallback<T> callback) {
        return admin.execute(callback);
    }
}

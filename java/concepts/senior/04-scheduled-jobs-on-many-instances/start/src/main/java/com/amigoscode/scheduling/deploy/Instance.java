package com.amigoscode.scheduling.deploy;

import com.amigoscode.scheduling.SchedulingApplication;
import com.amigoscode.scheduling.job.ReminderJob;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.springframework.boot.Banner;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.SimpleTriggerContext;

/**
 * One running instance of the billing service: a real Spring Boot application with its own web server on
 * a random port, its own connection pool and its own scheduler, like one pod in Kubernetes. ./demo and the
 * tests start three of them side by side in one JVM, against one database.
 *
 * <p><b>How a tick is modelled.</b> In production Spring's scheduler calls the {@code @Scheduled} method
 * when the cron says so, on every instance, at (almost) the same second. Here the shared clock is frozen,
 * so the scheduler never fires by itself, and {@link #tick()} calls the same method on the same bean, at
 * the moment the cron would. Everything around the method (ShedLock's proxy, the advisory lock, the queue)
 * runs exactly as it would for a real tick.
 */
public final class Instance implements AutoCloseable {

    private final String name;
    private final ConfigurableApplicationContext context;
    private final Set<CompletableFuture<Void>> running = ConcurrentHashMap.newKeySet();

    private Instance(String name, ConfigurableApplicationContext context) {
        this.name = name;
        this.context = context;
    }

    /**
     * Starts an instance and returns once it is up. {@code properties} override application.properties,
     * and {@code beans} become singletons in its context (the shared clock, the gate).
     */
    public static Instance start(String name, Db db, Map<String, String> properties, Map<String, Object> beans) {
        Map<String, String> all = new LinkedHashMap<>();
        all.put("server.port", "0");
        all.put("app.instance", name);
        all.put("spring.datasource.url", db.url());
        all.put("spring.datasource.username", db.user());
        all.put("spring.datasource.password", db.password());
        all.put("spring.datasource.hikari.maximum-pool-size", "3");
        all.put("spring.datasource.hikari.pool-name", name);
        all.put("spring.datasource.hikari.data-source-properties.ApplicationName", name);
        all.put("logging.level.root", "ERROR");
        all.put("logging.level.org.springframework.boot.SpringApplication", "OFF");
        all.putAll(properties);
        List<String> args = new ArrayList<>();
        all.forEach((key, value) -> args.add("--" + key + "=" + value));
        SpringApplicationBuilder builder = new SpringApplicationBuilder(SchedulingApplication.class)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .initializers(context -> beans.forEach(context.getBeanFactory()::registerSingleton));
        return new Instance(name, builder.run(args.toArray(String[]::new)));
    }

    public String name() {
        return name;
    }

    public ConfigurableApplicationContext context() {
        return context;
    }

    /** What the scheduler would do on a tick: call the job, on a thread of its own. */
    public CompletableFuture<Void> tick() {
        CompletableFuture<Void> done = new CompletableFuture<>();
        running.add(done);
        done.whenComplete((result, error) -> running.remove(done));
        Thread.ofPlatform().name(name + "-scheduling-1").start(() -> {
            try {
                context.getBean(ReminderJob.class).run();
                done.complete(null);
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        });
        return done;
    }

    /**
     * When the scheduler of this instance will run the job next, if it starts counting at {@code from}.
     * Asks the trigger Spring built from the job's {@code @Scheduled} annotation, so the answer includes the
     * cron and the zone exactly as Spring read them. A freshly started instance counts from "now": it does
     * not know when the job last ran.
     */
    public Instant nextRun(Instant from) {
        for (ScheduledTaskHolder holder : context.getBeansOfType(ScheduledTaskHolder.class).values()) {
            for (ScheduledTask task : holder.getScheduledTasks()) {
                if (task.getTask() instanceof CronTask cron) {
                    return cron.getTrigger().nextExecution(new SimpleTriggerContext(Clock.fixed(from, ZoneOffset.UTC)));
                }
            }
        }
        throw new IllegalStateException(name + " has no cron job scheduled");
    }

    /** The cron expression of the scheduled job, as Spring read it. */
    public String cron() {
        for (ScheduledTaskHolder holder : context.getBeansOfType(ScheduledTaskHolder.class).values()) {
            for (ScheduledTask task : holder.getScheduledTasks()) {
                if (task.getTask() instanceof CronTask cron) {
                    return cron.getExpression();
                }
            }
        }
        throw new IllegalStateException(name + " has no cron job scheduled");
    }

    /**
     * Closes every idle connection in this instance's pool. HikariCP does the same to a connection that
     * reaches maxLifetime (30 minutes by default) or idleTimeout, and a network blip or a database
     * failover does it to all of them. A connection that is in use is left alone until it is returned.
     */
    public void retireIdleConnections() {
        try {
            HikariPoolMXBean pool = context.getBean(DataSource.class).unwrap(HikariDataSource.class).getHikariPoolMXBean();
            if (pool != null) {
                pool.softEvictConnections();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Stops the instance, like a pod being terminated. Runs still in progress get up to 30 seconds to
     * finish first, so a check that fails half-way does not leave job threads writing to a closed pool.
     */
    @Override
    public void close() {
        for (CompletableFuture<Void> run : List.copyOf(running)) {
            try {
                run.get(30, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // it failed or is stuck: close anyway
            }
        }
        context.close();
    }
}

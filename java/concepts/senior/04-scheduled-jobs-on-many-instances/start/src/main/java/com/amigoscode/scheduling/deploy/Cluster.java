package com.amigoscode.scheduling.deploy;

import com.amigoscode.scheduling.queue.QueueListener;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Several instances of the billing service against one database, sharing one clock and one {@link Gate}.
 * ./demo and the tests use it to make ticks happen in an exact order.
 */
public final class Cluster implements AutoCloseable {

    public static final ZoneId LONDON = ZoneId.of("Europe/London");

    private final List<Instance> instances;
    private final MutableClock clock;
    private final Gate gate;

    private Cluster(List<Instance> instances, MutableClock clock, Gate gate) {
        this.instances = instances;
        this.clock = clock;
        this.gate = gate;
    }

    /**
     * Starts {@code count} instances called instance-1, instance-2, ... with the given strategy. The clock
     * starts at {@code londonTime}. {@code queueListener} may be null.
     */
    public static Cluster start(Db db, int count, String strategy, Map<String, String> properties,
                                LocalDateTime londonTime, QueueListener queueListener) {
        MutableClock clock = new MutableClock(london(londonTime));
        Gate gate = new Gate();
        List<Instance> instances = new ArrayList<>();
        try {
            for (int i = 1; i <= count; i++) {
                Map<String, String> all = new HashMap<>(properties);
                all.put("app.reminders.strategy", strategy);
                Map<String, Object> beans = new HashMap<>();
                beans.put("clock", clock);
                beans.put("jobListener", gate);
                if (queueListener != null) {
                    beans.put("queueListener", queueListener);
                }
                instances.add(Instance.start("instance-" + i, db, all, beans));
            }
        } catch (RuntimeException e) {
            instances.forEach(Instance::close);
            throw e;
        }
        return new Cluster(instances, clock, gate);
    }

    public static Instant london(LocalDateTime londonTime) {
        return londonTime.atZone(LONDON).toInstant();
    }

    public List<Instance> instances() {
        return instances;
    }

    public Instance instance(int number) {
        return instances.get(number - 1);
    }

    public MutableClock clock() {
        return clock;
    }

    public Gate gate() {
        return gate;
    }

    /** Sets the shared clock. */
    public void at(LocalDateTime londonTime) {
        clock.set(london(londonTime));
    }

    /**
     * Every instance ticks, and their runs overlap: instance-1 ticks first and, if it gets into the job,
     * stays there until every other instance's tick has either got into the job too or given up. Then all
     * of them finish. Returns the names of the instances that got into the job.
     */
    public List<String> overlappingTicks() {
        gate.clear();
        CompletableFuture<Void> first = startHeld(instances.getFirst());
        List<CompletableFuture<Void>> runs = new ArrayList<>(List.of(first));
        for (Instance instance : instances.subList(1, instances.size())) {
            runs.add(tickWhileHeld(instance));
        }
        release(runs);
        return entered();
    }

    /** Every instance ticks, one after the other: each run has finished before the next tick. */
    public List<String> ticksOneByOne() {
        gate.clear();
        for (Instance instance : instances) {
            join(instance.tick());
        }
        return entered();
    }

    /**
     * Closes the gate and ticks this instance. Returns once its run is either held inside the job or has
     * finished because it did not get in.
     */
    public CompletableFuture<Void> startHeld(Instance instance) {
        gate.close();
        return tickWhileHeld(instance);
    }

    /** Ticks this instance and returns once it is inside the job (and held there) or has finished. */
    public CompletableFuture<Void> tickWhileHeld(Instance instance) {
        CompletableFuture<Void> run = instance.tick();
        try {
            CompletableFuture.anyOf(gate.entered(instance.name()), run).get(60, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException(instance.name() + "'s tick neither got into the job nor finished within 60 seconds", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(instance.name() + "'s tick failed", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return run;
    }

    /** Opens the gate and waits for these runs to finish. */
    public void release(List<CompletableFuture<Void>> runs) {
        gate.open();
        runs.forEach(Cluster::join);
    }

    /** Every instance ticks at the same moment, and waits for all of them to finish. */
    public void ticksAtOnce() {
        gate.clear();
        List<CompletableFuture<Void>> runs = new ArrayList<>();
        for (Instance instance : instances) {
            runs.add(instance.tick());
        }
        runs.forEach(Cluster::join);
    }

    /** The instances that got into the job since the last clear, in instance order. */
    public List<String> entered() {
        return instances.stream().map(Instance::name).filter(gate::hasEntered).toList();
    }

    public static void join(CompletableFuture<Void> run) {
        try {
            run.get(120, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new IllegalStateException("a job run failed: " + e.getCause(), e.getCause());
        } catch (TimeoutException e) {
            throw new IllegalStateException("a job run did not finish within 120 seconds", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        gate.open();
        instances.forEach(Instance::close);
    }
}

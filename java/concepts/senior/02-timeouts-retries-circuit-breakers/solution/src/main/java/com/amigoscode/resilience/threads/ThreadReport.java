package com.amigoscode.resilience.threads;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A thread dump, summarised: for every Tomcat request thread, its state and what it is waiting for,
 * read from its stack. The same thing you would read in jstack output, done by code. Nothing to
 * change here.
 */
public final class ThreadReport {

    /** What a thread is doing, read from its stack. */
    public enum Activity {
        PROVIDER_READ("waiting for the provider to answer (in the socket read)"),
        CONCURRENCY_PERMIT("waiting for a permit at @ConcurrencyLimit"),
        RETRY_BACKOFF("sleeping before the next retry"),
        IDLE("idle: waiting for a request"),
        OTHER("working");

        private final String description;

        Activity(String description) {
            this.description = description;
        }

        public String description() {
            return description;
        }
    }

    /** One thread: name, state, activity and the frame that shows it. */
    public record Line(String thread, Thread.State state, Activity activity, String frame) {
    }

    private static final Pattern REQUEST_THREAD = Pattern.compile("http-nio-.+-exec-\\d+");

    private ThreadReport() {
    }

    /** Every Tomcat request thread of this JVM, right now: state and stack taken together, like jstack. */
    public static List<Line> requestThreads() {
        List<Line> lines = new ArrayList<>();
        for (ThreadInfo info : ManagementFactory.getThreadMXBean().dumpAllThreads(false, false)) {
            if (REQUEST_THREAD.matcher(info.getThreadName()).matches()) {
                lines.add(line(info.getThreadName(), info.getThreadState(), info.getStackTrace()));
            }
        }
        lines.sort((a, b) -> Integer.compare(number(a.thread()), number(b.thread())));
        return lines;
    }

    /** One platform thread, right now. */
    public static Line of(Thread thread) {
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(thread.threadId(), Integer.MAX_VALUE);
        return line(info.getThreadName(), info.getThreadState(), info.getStackTrace());
    }

    /** "10 x RUNNABLE, waiting for the provider to answer" style counts, most common first. */
    public static Map<String, Integer> summary(List<Line> lines) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Line line : lines) {
            counts.merge(line.state() + "|" + line.activity().name(), 1, Integer::sum);
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        Map<String, Integer> result = new LinkedHashMap<>();
        sorted.forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return result;
    }

    public static long count(List<Line> lines, Activity activity) {
        return lines.stream().filter(line -> line.activity() == activity).count();
    }

    private static Line line(String name, Thread.State state, StackTraceElement[] stack) {
        Activity activity = Activity.OTHER;
        String frame = stack.length == 0 ? "" : stack[0].toString();
        for (StackTraceElement element : stack) {
            String where = element.getClassName() + "." + element.getMethodName();
            if (where.startsWith("java.net.Socket$SocketInputStream.read") || where.startsWith("sun.nio.ch.NioSocketImpl.read")) {
                activity = Activity.PROVIDER_READ;
                break;
            }
            if (element.getClassName().startsWith("org.springframework.util.ConcurrencyThrottleSupport")) {
                activity = Activity.CONCURRENCY_PERMIT;
                break;
            }
            if (element.getClassName().startsWith("org.springframework.core.retry.RetryTemplate")
                    && frame.contains("sleep")) {
                activity = Activity.RETRY_BACKOFF;
                break;
            }
            if (element.getClassName().startsWith("org.apache.tomcat.util.threads.TaskQueue")) {
                activity = Activity.IDLE;
                break;
            }
        }
        return new Line(name.replaceFirst("^http-nio-.*-(exec-\\d+)$", "$1"), state, activity,
                shorten(frame));
    }

    private static String shorten(String frame) {
        return frame.replaceFirst("^java\\.base(@[^/]*)?/", "").replaceFirst("\\(.*\\)$", "");
    }

    private static int number(String thread) {
        String digits = thread.replaceAll("\\D", "");
        return digits.isEmpty() ? 0 : Integer.parseInt(digits.substring(Math.max(0, digits.length() - 6)));
    }
}

package com.amigoscode.batching.db;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Everything the application sent to Postgres between SqlRecorder.start() and stop(). */
public record Recording(List<SqlCall> calls, int commits, int rollbacks) {

    /** One statement and everything that was sent with it. */
    public record Shape(String sql, int roundTrips, int rows, Map<Integer, Integer> batchSizes) {

        /**
         * "40 x 50" or "39 x 50, 1 x 17": how many batches of each size, biggest first. With more than
         * three different sizes, "2,022 of 1 to 50 rows". Empty when nothing was batched.
         */
        public String describeBatches() {
            if (batchSizes.size() > 3) {
                int batches = batchSizes.values().stream().mapToInt(Integer::intValue).sum();
                return String.format("%,d of %,d to %,d rows", batches,
                        batchSizes.keySet().stream().min(Integer::compare).orElseThrow(),
                        batchSizes.keySet().stream().max(Integer::compare).orElseThrow());
            }
            List<String> parts = new ArrayList<>();
            batchSizes.entrySet().stream()
                    .sorted(Map.Entry.<Integer, Integer>comparingByKey().reversed())
                    .forEach(size -> parts.add(String.format("%,d x %,d", size.getValue(), size.getKey())));
            return String.join(", ", parts);
        }
    }

    public int roundTrips() {
        return calls.size();
    }

    public int roundTrips(String sqlPrefix) {
        return matching(sqlPrefix).size();
    }

    /** The number of rows (sets of values) sent with statements that start with the prefix. */
    public int rows(String sqlPrefix) {
        return matching(sqlPrefix).stream().mapToInt(SqlCall::rows).sum();
    }

    /** The biggest single round trip for statements that start with the prefix, in rows. */
    public int largestBatch(String sqlPrefix) {
        return matching(sqlPrefix).stream().mapToInt(SqlCall::rows).max().orElse(0);
    }

    public List<SqlCall> matching(String sqlPrefix) {
        return calls.stream().filter(call -> call.startsWith(sqlPrefix)).toList();
    }

    /** The calls grouped by statement, in the order each statement was first sent. */
    public List<Shape> shapes() {
        Map<String, List<SqlCall>> grouped = new LinkedHashMap<>();
        for (SqlCall call : calls) {
            grouped.computeIfAbsent(call.shape(), ignored -> new ArrayList<>()).add(call);
        }
        List<Shape> shapes = new ArrayList<>();
        grouped.forEach((sql, sameSql) -> {
            Map<Integer, Integer> batchSizes = new TreeMap<>();
            sameSql.stream()
                    .filter(call -> call.kind() != SqlCall.Kind.SINGLE)
                    .forEach(call -> batchSizes.merge(call.rows(), 1, Integer::sum));
            shapes.add(new Shape(sql, sameSql.size(), sameSql.stream().mapToInt(SqlCall::rows).sum(), batchSizes));
        });
        return shapes;
    }

    /** A few lines for a failure message: what was sent, grouped by statement. */
    public String describe() {
        StringBuilder text = new StringBuilder(String.format("%,d round trips:", roundTrips()));
        for (Shape shape : shapes()) {
            String sql = shape.sql().length() > 90 ? shape.sql().substring(0, 90) + "..." : shape.sql();
            text.append(String.format("%n%,d x %s", shape.roundTrips(), sql));
            if (!shape.batchSizes().isEmpty()) {
                text.append("   [batches: ").append(shape.describeBatches()).append("]");
            }
        }
        return text.toString();
    }
}

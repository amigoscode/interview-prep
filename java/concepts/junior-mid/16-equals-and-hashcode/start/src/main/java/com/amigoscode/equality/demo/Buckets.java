package com.amigoscode.equality.demo;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the bucket table inside a HashSet or HashMap, so ./inspect can show where each element
 * really sits. A HashSet is a HashMap whose keys are the elements. Each bucket is a chain of nodes,
 * and every node remembers the hash its key had WHEN IT WAS INSERTED. Nothing to change here.
 *
 * <p>The fields are private to java.util. The launchers open them with
 * --add-opens=java.base/java.util=ALL-UNNAMED (see .mvn/jvm.config).
 */
final class Buckets {

    /** One element in the table: the bucket it sits in and the hashCode it had when it was added. */
    record Entry(int bucket, Object key, int hashAtInsert) {
    }

    private Buckets() {
    }

    /** What HashMap does with a hashCode before it picks a bucket: it mixes the high bits into the low ones. */
    static int spread(int hashCode) {
        return hashCode ^ (hashCode >>> 16);
    }

    static int bucketOf(int hashCode, int tableSize) {
        return spread(hashCode) & (tableSize - 1);
    }

    static int tableSize(Object setOrMap) {
        Object[] table = table(setOrMap);
        return table == null ? 0 : table.length;
    }

    /** Every element, in table order. */
    static List<Entry> entries(Object setOrMap) {
        List<Entry> entries = new ArrayList<>();
        Object[] table = table(setOrMap);
        if (table == null) {
            return entries;
        }
        for (int bucket = 0; bucket < table.length; bucket++) {
            for (Object node = table[bucket]; node != null; node = read(node, "next")) {
                int stored = (int) read(node, "hash");
                // The node stores spread(hashCode). The top 16 bits are unchanged, so spread is its own inverse.
                entries.add(new Entry(bucket, read(node, "key"), spread(stored)));
            }
        }
        return entries;
    }

    /**
     * What contains(probe) does, step by step: pick the bucket from probe.hashCode(), then for each
     * node in that bucket compare the stored hash first, and call equals only when the hashes match.
     */
    static List<String> lookup(Object setOrMap, Object probe) {
        List<String> steps = new ArrayList<>();
        int hashCode = probe.hashCode();
        int size = tableSize(setOrMap);
        int bucket = bucketOf(hashCode, size);
        steps.add("hashCode() is " + hashCode + ", so look in bucket " + bucket);
        boolean any = false;
        for (Entry entry : entries(setOrMap)) {
            if (entry.bucket() != bucket) {
                continue;
            }
            any = true;
            if (entry.hashAtInsert() != hashCode) {
                steps.add("bucket " + bucket + " holds " + entry.key() + " with hash " + entry.hashAtInsert()
                        + ": different hash, equals is not called");
            } else {
                boolean same = entry.key() == probe;
                boolean equal = same || probe.equals(entry.key());
                steps.add("bucket " + bucket + " holds " + entry.key() + " with the same hash: "
                        + (same ? "the same object, found" : "equals() says " + equal));
            }
        }
        if (!any) {
            steps.add("bucket " + bucket + " is empty: equals is never called");
        }
        return steps;
    }

    private static Object[] table(Object setOrMap) {
        Object map = setOrMap;
        if (setOrMap instanceof HashSet<?>) {
            map = read(setOrMap, HashSet.class, "map");
        } else if (!(setOrMap instanceof HashMap<?, ?>)) {
            throw new IllegalArgumentException("Not a HashSet or HashMap: " + setOrMap.getClass().getName());
        }
        return (Object[]) read(map, HashMap.class, "table");
    }

    /** The HashSet inside a Hibernate PersistentSet, or the set itself. */
    static Set<?> unwrap(Set<?> set) {
        Class<?> type = set.getClass();
        while (type != null && !type.getName().equals("org.hibernate.collection.spi.PersistentSet")) {
            type = type.getSuperclass();
        }
        return type == null ? set : (Set<?>) read(set, type, "set");
    }

    static boolean isHibernateSet(Set<?> set) {
        return unwrap(set) != set;
    }

    static Map<?, ?> asMap(Object map) {
        return (Map<?, ?>) map;
    }

    private static Object read(Object target, String name) {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                return read(target, type, name);
            } catch (IllegalStateException e) {
                type = type.getSuperclass();
            }
        }
        throw new IllegalStateException("No field " + name + " in " + target.getClass().getName());
    }

    private static Object read(Object target, Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("No field " + name + " in " + type.getName(), e);
        } catch (IllegalAccessException | RuntimeException e) {
            if (e instanceof IllegalStateException ise) {
                throw ise;
            }
            throw new IllegalStateException("Cannot read the bucket table (" + Tool.describe(e) + "). Run this with ./inspect,"
                    + " which opens java.util for reading (see .mvn/jvm.config).", e);
        }
    }
}

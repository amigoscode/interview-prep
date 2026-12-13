package com.amigoscode.equality.demo;

import com.amigoscode.equality.cart.Cart;
import com.amigoscode.equality.cart.CartLine;
import com.amigoscode.equality.db.ShopData;
import com.amigoscode.equality.db.SqlRecorder;
import com.amigoscode.equality.order.LineItem;
import com.amigoscode.equality.order.Order;
import com.amigoscode.equality.product.Product;
import com.amigoscode.equality.product.ProductRepository;
import com.amigoscode.equality.value.Bundle;
import com.amigoscode.equality.value.Money;
import com.amigoscode.equality.value.Sku;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.hibernate.Hibernate;

/**
 * Shows what is inside: the buckets of a HashSet or HashMap (which bucket each element sits in, the
 * hash it had when it was added and the hash it has now), and for the database scenarios the rows
 * next to the objects in the Set and in the persistence context. Run it with ./inspect (or
 * .\inspect on Windows). ./inspect --help lists the scenarios.
 */
public final class Inspect {

    public static void main(String[] args) {
        Scenario scenario;
        try {
            scenario = parse(args);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
            System.out.println();
            printHelp();
            return;
        }
        if (scenario == null) {
            printHelp();
            return;
        }

        System.out.println();
        System.out.println("Inspect: " + scenario.flag() + " | " + scenario.summary());
        if (!scenario.needsDatabase()) {
            switch (scenario) {
                case NO_EQUALS -> twoEqualLooking(new Sku("KEYBOARD-01"), new Sku("KEYBOARD-01"), new Sku("KEYBOARD-01"),
                        "Sku a = new Sku(\"KEYBOARD-01\"), Sku b = new Sku(\"KEYBOARD-01\")");
                case EQUALS_ONLY -> twoEqualLooking(new Money("89.00", "EUR"), new Money("89.00", "EUR"), new Money("89.00", "EUR"),
                        "Money a = new Money(\"89.00\", \"EUR\"), Money b = new Money(\"89.00\", \"EUR\")");
                case COLLISION -> collision();
                case MUTABLE -> mutable();
                case RECORD -> record();
                default -> throw new IllegalStateException(scenario.flag());
            }
            System.out.println();
            return;
        }
        if (!Db.isUp(scenario, true)) {
            return;
        }
        try (Shop shop = Shop.start()) {
            switch (scenario) {
                case NEW_ITEMS -> newItems(shop);
                case REMOVE_ITEM -> removeItem(shop);
                case LAZY -> lazy(shop);
                case PROXY -> proxy(shop);
                default -> throw new IllegalStateException(scenario.flag());
            }
        }
        System.out.println();
    }

    // ---- Plain Java ----

    private static void twoEqualLooking(Object a, Object b, Object probe, String made) {
        Set<Object> set = new HashSet<>();
        set.add(a);
        set.add(b);
        System.out.println();
        System.out.println("  " + made);
        System.out.println("  a.equals(b) is " + a.equals(b));
        System.out.println();
        printBuckets("after set.add(a); set.add(b)", set, named(a, "a", b, "b"));
        System.out.println();
        printLookup("set.contains(c), where c is one more object made from the same values", set, probe);
    }

    private static void collision() {
        Set<String> set = new HashSet<>();
        set.add("Aa");
        set.add("BB");
        set.add("KEYBOARD-01");
        System.out.println();
        System.out.println("  \"Aa\".hashCode() is " + "Aa".hashCode() + " and \"BB\".hashCode() is " + "BB".hashCode()
                + ". \"Aa\".equals(\"BB\") is false.");
        System.out.println();
        printBuckets("after set.add(\"Aa\"); set.add(\"BB\"); set.add(\"KEYBOARD-01\")", set, named());
        System.out.println();
        printLookup("set.contains(\"BB\")", set, "BB");
    }

    private static void mutable() {
        Cart cart = new Cart();
        CartLine keyboard = new CartLine(new Sku("KEYBOARD-01"), 1);
        CartLine mouse = new CartLine(new Sku("MOUSE-01"), 2);
        cart.add(keyboard);
        cart.add(mouse);
        System.out.println();
        printBuckets("after cart.add(1 x KEYBOARD-01); cart.add(2 x MOUSE-01)", cart.backingSet(), named());
        System.out.println();
        keyboard.changeQuantity(3);
        printBuckets("after keyboard.changeQuantity(3). Nothing in the table moves by itself", cart.backingSet(), named());
        System.out.println();
        printLookup("cart.contains(keyboard), the very same object", cart.backingSet(), keyboard);
    }

    private static void record() {
        List<Sku> skus = new ArrayList<>(List.of(new Sku("KEYBOARD-01"), new Sku("MOUSE-01")));
        Bundle desk = new Bundle("Desk set", skus);
        Map<Bundle, Money> prices = new HashMap<>();
        prices.put(desk, new Money("119.00", "EUR"));
        System.out.println();
        printBuckets("after prices.put(desk, 119.00 EUR)", prices, named());
        System.out.println();
        skus.add(new Sku("HEADSET-01"));
        printBuckets("after skus.add(HEADSET-01), on the caller's list", prices, named());
        System.out.println();
        printLookup("prices.get(desk), the very same object", prices, desk);
    }

    // ---- JPA ----

    private static void newItems(Shop shop) {
        ProductRepository products = shop.bean(ProductRepository.class);
        shop.inTransaction(() -> {
            Product keyboard = products.findBySku(ShopData.KEYBOARD).orElseThrow();
            Product mouse = products.findBySku(ShopData.MOUSE).orElseThrow();
            Order order = new Order("ana");
            LineItem first = order.add(keyboard, 1);
            LineItem second = order.add(mouse, 2);
            Map<Object, String> names = named(first, "first (keyboard)", second, "second (mouse)");

            System.out.println();
            System.out.println("Step 1. LineItem first = order.add(keyboard, 1); LineItem second = order.add(mouse, 2)");
            System.out.println("        first.equals(second) is " + first.equals(second) + " (ids: " + first.getId() + ", " + second.getId() + ")");
            System.out.println();
            printBuckets("of order.items, before the save", order.backingSet(), names);
            System.out.println();

            shop.em.persist(order);
            shop.em.flush();
            System.out.println("Step 2. em.persist(order); em.flush()");
            System.out.println();
            printItems(order, List.of(first, second), names);
            System.out.println();
            System.out.println("ROWS IN line_item (this transaction's view)");
            shop.printLineItemRows();
            System.out.println();
            System.out.println("PERSISTENCE CONTEXT (one Java object per row, for this transaction)");
            shop.printPersistenceContext();
        });
    }

    private static void removeItem(Shop shop) {
        ProductRepository products = shop.bean(ProductRepository.class);
        shop.inTransaction(() -> {
            Product headset = products.findBySku(ShopData.HEADSET).orElseThrow();
            Order order = new Order("ana");
            LineItem item = order.add(headset, 1);
            Map<Object, String> names = named(item, "item (headset)");

            System.out.println();
            System.out.println("Step 1. LineItem item = order.add(headset, 1)        item.getId() is " + item.getId());
            System.out.println();
            printBuckets("of order.items, before the save", order.backingSet(), names);
            System.out.println();

            shop.em.persist(order);
            shop.em.flush();
            System.out.println("Step 2. em.persist(order); em.flush()                  item.getId() is " + item.getId());
            System.out.println();
            printItems(order, List.of(item), names);
            System.out.println();
            printLookup("order.remove(item) first looks for it", order.backingSet(), item);
            System.out.println();

            boolean removed = order.remove(item);
            SqlRecorder.start();
            shop.em.flush();
            List<String> sql = SqlRecorder.stop();
            System.out.println("Step 3. order.remove(item) returned " + removed + "; em.flush()");
            System.out.println();
            System.out.println("SQL SENT BY THE FLUSH");
            Tool.sql(sql);
            System.out.println();
            System.out.println("ROWS IN line_item (this transaction's view)");
            shop.printLineItemRows();
            System.out.println();
            System.out.println("PERSISTENCE CONTEXT (one Java object per row, for this transaction)");
            shop.printPersistenceContext();
        });
    }

    private static void lazy(Shop shop) {
        ProductRepository products = shop.bean(ProductRepository.class);
        shop.inTransaction(() -> {
            List<Product> all = products.findAll();
            System.out.println();
            System.out.println("Step 1. List<Product> all = products.findAll()");
            System.out.println();
            printProducts(all);
            System.out.println();

            SqlRecorder.start();
            Set<Product> set = new HashSet<>(all);
            List<String> sql = SqlRecorder.stop();
            System.out.println("Step 2. new HashSet<>(all)");
            System.out.println();
            System.out.println("SQL SENT");
            Tool.sql(sql);
            System.out.println();
            printProducts(all);
            System.out.println();
            printBuckets("of the HashSet", set, named());
        });
    }

    private static void proxy(Shop shop) {
        long orderId = ShopData.insertOrder(shop.jdbc, "ana", ShopData.KEYBOARD);
        shop.inTransaction(() -> {
            Order order = shop.em.find(Order.class, orderId);
            LineItem item = order.getItems().iterator().next();
            System.out.println();
            System.out.println("Step 1. Order order = em.find(Order.class, " + orderId + "); LineItem item = <its only item>");
            System.out.println();
            System.out.println("PERSISTENCE CONTEXT");
            shop.printPersistenceContext();
            System.out.println();

            Product proxy = item.getProduct();
            System.out.println("Step 2. Product proxy = item.getProduct(). Each line shows the SQL it sent, if any.");
            System.out.println();
            traced("proxy.getClass()", () -> proxy.getClass().getSimpleName());
            traced("proxy.getClass().getSuperclass()", () -> proxy.getClass().getSuperclass().getSimpleName());
            traced("Hibernate.isInitialized(proxy)", () -> Hibernate.isInitialized(proxy));
            traced("proxy.getId()", proxy::getId);
            traced("the field proxy.sku, read directly", () -> field(proxy, "sku"));
            traced("Hibernate.getClass(proxy)", () -> Hibernate.getClass(proxy).getSimpleName());
            traced("Hibernate.isInitialized(proxy)", () -> Hibernate.isInitialized(proxy));
            traced("the field proxy.sku, read directly", () -> field(proxy, "sku"));
            traced("proxy.getSku()", proxy::getSku);
            traced("Hibernate.unproxy(proxy)", () -> Tool.identity(Hibernate.unproxy(proxy)));
            System.out.println();
            System.out.println("PERSISTENCE CONTEXT");
            shop.printPersistenceContext();
        });
    }

    // ---- Printing ----

    /**
     * Labels for objects, looked up by identity. A normal Map would call the very equals and
     * hashCode this tool is inspecting, and Map.of refuses two keys that are equal.
     */
    private static Map<Object, String> named(Object... objectsAndLabels) {
        Map<Object, String> names = new IdentityHashMap<>();
        for (int i = 0; i < objectsAndLabels.length; i += 2) {
            names.put(objectsAndLabels[i], (String) objectsAndLabels[i + 1]);
        }
        return names;
    }

    /** Prints the table of a HashSet or HashMap: bucket, element, the hash it was added with, its hash now. */
    private static void printBuckets(String title, Object setOrMap, Map<Object, String> names) {
        Object table = setOrMap instanceof Set<?> set ? Buckets.unwrap(set) : setOrMap;
        int size = Buckets.tableSize(table);
        List<Buckets.Entry> entries = Buckets.entries(table);
        System.out.println("BUCKETS " + title);
        System.out.println("  " + entries.size() + (entries.size() == 1 ? " element" : " elements") + " in a table of "
                + size + " buckets (empty buckets not shown)"
                + (setOrMap instanceof Set<?> set && Buckets.isHibernateSet(set) ? "; the HashSet inside Hibernate's PersistentSet" : ""));
        List<String[]> rows = Tool.rows("bucket", "element", "Java object", "hash when added", "hashCode() now", "a lookup goes to");
        for (Buckets.Entry entry : entries) {
            Object key = entry.key();
            int now = key.hashCode();
            int bucketNow = Buckets.bucketOf(now, size);
            String label = names.getOrDefault(key, String.valueOf(key));
            rows.add(new String[] {String.valueOf(entry.bucket()), label, Tool.identity(key),
                    String.valueOf(entry.hashAtInsert()), String.valueOf(now),
                    now == entry.hashAtInsert() ? String.valueOf(bucketNow)
                            : bucketNow + (bucketNow == entry.bucket() ? "  <- HASH CHANGED" : "  <- WRONG BUCKET")});
        }
        Tool.table(rows);
    }

    private static void printLookup(String title, Object setOrMap, Object probe) {
        Object table = setOrMap instanceof Set<?> set ? Buckets.unwrap(set) : setOrMap;
        System.out.println("LOOKUP " + title);
        for (String step : Buckets.lookup(table, probe)) {
            System.out.println("  " + step);
        }
        boolean found = setOrMap instanceof Set<?> set ? set.contains(probe) : ((Map<?, ?>) setOrMap).containsKey(probe);
        System.out.println("  " + (setOrMap instanceof Set<?> ? "contains" : "containsKey") + " returns " + found);
    }

    private static void printItems(Order order, List<LineItem> items, Map<Object, String> names) {
        System.out.println("THE ITEMS YOU ADDED, AND WHAT order.items SAYS ABOUT THEM");
        List<String[]> rows = Tool.rows("item", "id", "in the Set's table?", "order.getItems().contains(item)");
        Set<Object> inTable = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        Buckets.entries(Buckets.unwrap(order.backingSet())).forEach(entry -> inTable.add(entry.key()));
        for (LineItem item : items) {
            rows.add(new String[] {names.get(item), String.valueOf(item.getId()), inTable.contains(item) ? "yes" : "no",
                    String.valueOf(order.getItems().contains(item))});
        }
        Tool.table(rows);
        System.out.println();
        printBuckets("of order.items, after the save", order.backingSet(), names);
    }

    private static void printProducts(List<Product> products) {
        List<String[]> rows = Tool.rows("product", "Java object", "tags loaded?");
        for (Product product : products) {
            rows.add(new String[] {product.getSku(), Tool.identity(product), Hibernate.isInitialized(product.getTags()) ? "yes" : "no"});
        }
        Tool.table(rows);
    }

    private static void traced(String call, java.util.function.Supplier<?> work) {
        SqlRecorder.start();
        Object result = Tool.attempt(work);
        List<String> sql = SqlRecorder.stop();
        Tool.line(call, result, sql.isEmpty() ? "no SQL" : "SQL: " + String.join("; ", sql));
    }

    private static Object field(Object target, String name) {
        try {
            Field field = Product.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- Options ----

    private static Scenario parse(String[] args) {
        Scenario scenario = Scenario.EQUALS_ONLY;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException("--scenario needs a value");
                    }
                    scenario = Scenario.from(args[++i], false);
                }
                default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
            }
        }
        return scenario;
    }

    private static void printHelp() {
        System.out.println("Usage: ./inspect [--scenario <name>]        (Windows: .\\inspect [--scenario <name>])");
        System.out.println();
        System.out.println("Scenarios (DB = needs the database: docker compose up -d):");
        Scenario.printList(false);
        System.out.println();
        System.out.println("Default: equals-only. Examples:");
        System.out.println("  ./inspect --scenario mutable");
        System.out.println("  ./inspect --scenario remove-item");
    }

    private Inspect() {
    }
}

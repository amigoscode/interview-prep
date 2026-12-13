package com.amigoscode.equality.demo;

import static com.amigoscode.equality.demo.Tool.attempt;
import static com.amigoscode.equality.demo.Tool.line;

import com.amigoscode.equality.cart.Cart;
import com.amigoscode.equality.cart.CartLine;
import com.amigoscode.equality.db.ShopData;
import com.amigoscode.equality.db.SqlRecorder;
import com.amigoscode.equality.order.LineItem;
import com.amigoscode.equality.order.Order;
import com.amigoscode.equality.order.OrderLine;
import com.amigoscode.equality.order.OrderService;
import com.amigoscode.equality.product.Product;
import com.amigoscode.equality.product.ProductRepository;
import com.amigoscode.equality.value.Bundle;
import com.amigoscode.equality.value.Money;
import com.amigoscode.equality.value.Sku;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.hibernate.Hibernate;

/**
 * Runs one scenario and prints the evidence: every call, what it returned, and a RESULT line. The
 * plain-Java scenarios need nothing but Java. The database scenarios start the real application
 * against the Postgres from compose.yaml. Run it with ./demo (or .\demo on Windows).
 */
public final class Demo {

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
        System.out.println("Scenario: " + scenario.flag() + " | " + scenario.summary());
        System.out.println();
        if (!scenario.needsDatabase()) {
            switch (scenario) {
                case NO_EQUALS -> noEquals();
                case EQUALS_ONLY -> equalsOnly();
                case MUTABLE -> mutable();
                case RECORD -> record();
                default -> throw new IllegalStateException(scenario.flag());
            }
            System.out.println();
            return;
        }
        if (!Db.isUp(scenario, false)) {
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

    private static void noEquals() {
        Sku a = new Sku("KEYBOARD-01");
        Sku b = new Sku("KEYBOARD-01");
        Map<Sku, Money> prices = new HashMap<>();
        prices.put(a, new Money("89.00", "EUR"));
        Set<Sku> set = new HashSet<>();
        set.add(a);
        set.add(b);

        System.out.println("Two Skus made from the same text, the way two requests or two rows would make them.");
        System.out.println();
        System.out.println("  Sku a = new Sku(\"KEYBOARD-01\")");
        System.out.println("  Sku b = new Sku(\"KEYBOARD-01\")");
        System.out.println("  prices.put(a, 89.00 EUR)");
        System.out.println();
        line("a.equals(b)", a.equals(b));
        line("a.hashCode()", a.hashCode());
        line("b.hashCode()", b.hashCode());
        line("List.of(a).contains(b)", List.of(a).contains(b));
        line("prices.get(b)", prices.get(b));
        line("set.add(a); set.add(b); size", set.size(), set.toString());
        System.out.println();

        if (prices.get(b) == null || set.size() > 1) {
            System.out.println("RESULT: NOT EQUAL. Two Skus with the same code are two different keys: the price of KEYBOARD-01 was not found.");
        } else {
            System.out.println("RESULT: OK. Two Skus with the same code are one key: the price was found and the set holds one.");
        }
    }

    private static void equalsOnly() {
        Money a = new Money("89.00", "EUR");
        Money b = new Money("89.00", "EUR");
        Set<Money> set = new HashSet<>();
        set.add(a);
        set.add(b);
        Map<Money, String> labels = new HashMap<>();
        labels.put(a, "keyboard price");

        System.out.println("  Money a = new Money(\"89.00\", \"EUR\")");
        System.out.println("  Money b = new Money(\"89.00\", \"EUR\")");
        System.out.println("  labels.put(a, \"keyboard price\")");
        System.out.println();
        line("a.equals(b)", a.equals(b));
        line("a.hashCode()", a.hashCode());
        line("b.hashCode()", b.hashCode());
        line("List.of(a).contains(b)", List.of(a).contains(b), "a List only calls equals");
        line("set.add(a); set.add(b); size", set.size(), set.toString());
        line("labels.get(b)", labels.get(b));
        System.out.println();

        if (a.equals(b) && set.size() > 1) {
            System.out.println("RESULT: DUPLICATE ITEM. a.equals(b) is true, and the HashSet holds both: equal objects need equal hash codes.");
        } else if (labels.get(b) == null) {
            System.out.println("RESULT: NOT FOUND. a.equals(b) is true, and HashMap.get(b) did not find the value put with a.");
        } else {
            System.out.println("RESULT: OK. Equal amounts have equal hash codes: the set holds one and the label was found.");
        }
    }

    private static void mutable() {
        Cart cart = new Cart();
        CartLine line = new CartLine(new Sku("KEYBOARD-01"), 1);
        int before = line.hashCode();

        System.out.println("  CartLine line = new CartLine(KEYBOARD-01, 1)");
        System.out.println();
        line("cart.add(line)", cart.add(line), "hashCode " + before);
        line.changeQuantity(3);
        int after = line.hashCode();
        line("line.changeQuantity(3)", "", "hashCode " + after + (after == before ? " (unchanged)" : " (was " + before + ")"));
        boolean contains = cart.contains(line);
        line("cart.contains(line)", contains);
        boolean removed = cart.remove(line);
        line("cart.remove(line)", removed, "the customer clicked \"remove\"");
        line("cart.size()", cart.size(), cart.lines().toString());
        boolean addedAgain = cart.add(line);
        line("cart.add(line) again", addedAgain, "size " + cart.size() + (cart.size() > 1 ? ": the same object is in the set twice" : ""));
        System.out.println();

        if (!contains || !removed) {
            System.out.println("RESULT: LOST IN SET. The line is still in the cart, and contains and remove cannot find it."
                    + " ./inspect --scenario mutable shows why.");
        } else {
            System.out.println("RESULT: OK. The line was found after the change and removed.");
        }
    }

    private static void record() {
        Sku keyboard = new Sku("KEYBOARD-01");
        Sku mouse = new Sku("MOUSE-01");
        List<Sku> skus = new ArrayList<>(List.of(keyboard, mouse));
        Bundle desk = new Bundle("Desk set", skus);
        Map<Bundle, Money> prices = new HashMap<>();
        prices.put(desk, new Money("119.00", "EUR"));
        int before = desk.hashCode();

        System.out.println("  List<Sku> skus = new ArrayList<>(List.of(KEYBOARD-01, MOUSE-01))");
        System.out.println("  Bundle desk = new Bundle(\"Desk set\", skus)");
        System.out.println("  prices.put(desk, 119.00 EUR)");
        System.out.println();
        line("desk.hashCode()", before);
        Object added = attempt(() -> skus.add(new Sku("HEADSET-01")));
        line("skus.add(HEADSET-01)", added, "the caller reuses its list for the next bundle");
        line("desk.skus()", desk.skus());
        int after = desk.hashCode();
        line("desk.hashCode()", after, after == before ? "(unchanged)" : "(was " + before + ")");
        line("prices.get(desk)", prices.get(desk));
        line("prices.size()", prices.size(), prices.keySet().stream().map(Bundle::name).toList().toString());
        System.out.println();

        if (prices.get(desk) == null) {
            System.out.println("RESULT: LOST IN MAP. The price of the desk set is in the Map, and the desk set cannot find it.");
        } else {
            System.out.println("RESULT: OK. Changing the caller's list did not change the bundle: its price was found.");
        }
    }

    // ---- JPA ----

    private static void newItems(Shop shop) {
        System.out.println("First, in memory: two new line items, before anything is saved.");
        System.out.println();
        Order draft = new Order("ana");
        LineItem a = draft.add(new Product(ShopData.KEYBOARD, "Mechanical keyboard", new BigDecimal("89.00"), 10), 1);
        LineItem b = draft.add(new Product(ShopData.MOUSE, "Wireless mouse", new BigDecimal("39.00"), 10), 2);
        line("a.getId(), b.getId()", a.getId() + ", " + b.getId());
        line("a.equals(b)", a.equals(b));
        line("order.getItems().size()", draft.getItems().size(), "after order.add(keyboard), order.add(mouse)");
        System.out.println();

        System.out.println("Now the real thing, saved to Postgres:");
        System.out.println();
        System.out.println("  orderService.placeOrder(\"ana\", [1 x KEYBOARD-01, 2 x MOUSE-01])");
        System.out.println();
        SqlRecorder.start();
        shop.bean(OrderService.class).placeOrder("ana",
                List.of(new OrderLine(ShopData.KEYBOARD, 1), new OrderLine(ShopData.MOUSE, 2)));
        List<String> sql = SqlRecorder.stop();
        System.out.println("SQL SENT");
        Tool.sql(sql);
        System.out.println();
        System.out.println("ROWS IN line_item");
        shop.printLineItemRows();
        System.out.println();

        int rows = shop.lineItemRows();
        if (rows < 2) {
            System.out.println("RESULT: MISSING ITEM. 2 lines were ordered and " + rows + " was saved. The second new item"
                    + " was equal to the first (both ids null), so the Set never took it.");
        } else {
            System.out.println("RESULT: OK. 2 lines were ordered and 2 were saved.");
        }
    }

    private static void removeItem(Shop shop) {
        System.out.println("  orderService.placeOrder(\"ana\", [1 x HEADSET-01])");
        System.out.println();
        System.out.println("HEADSET-01 has stock 0. placeOrder saves the order first (that gives every item its id),");
        System.out.println("then removes the lines that cannot be delivered: order.remove(item).");
        System.out.println();
        SqlRecorder.start();
        Order order = shop.bean(OrderService.class).placeOrder("ana", List.of(new OrderLine(ShopData.HEADSET, 1)));
        List<String> sql = SqlRecorder.stop();
        System.out.println("SQL SENT");
        Tool.sql(sql);
        System.out.println();
        line("order.getItems()", order.getItems());
        System.out.println();
        System.out.println("ROWS IN line_item");
        shop.printLineItemRows();
        System.out.println();

        if (shop.lineItemRows() > 0) {
            System.out.println("RESULT: LOST IN SET. The out-of-stock headset was removed from the order, the Set did not find it,"
                    + " and its row is still in line_item. ./inspect --scenario remove-item shows why.");
        } else {
            System.out.println("RESULT: OK. The out-of-stock line was removed from the Set, and orphanRemoval deleted its row.");
        }
    }

    private static void lazy(Shop shop) {
        ProductRepository products = shop.bean(ProductRepository.class);

        System.out.println("1. Inside a transaction: List<Product> all = products.findAll(); new HashSet<>(all)");
        System.out.println();
        List<String> sql = shop.inTransaction(() -> {
            List<Product> all = products.findAll();
            SqlRecorder.start();
            new HashSet<>(all);
            return SqlRecorder.stop();
        });
        System.out.println("SQL SENT WHILE ADDING 3 PRODUCTS TO A HashSet");
        Tool.sql(sql);
        System.out.println();

        System.out.println("2. The same, with products from a transaction that has already ended (a cache, a DTO mapper,");
        System.out.println("   a test, anything that runs after the @Transactional method returned):");
        System.out.println();
        List<Product> loadedEarlier = shop.inTransaction(() -> products.findAll());
        String exception = null;
        try {
            new HashSet<>(loadedEarlier);
            line("new HashSet<>(all)", "ok");
        } catch (RuntimeException e) {
            exception = Tool.describe(e);
            System.out.println("  new HashSet<>(all) threw");
            System.out.println("  " + exception);
        }
        System.out.println();

        if (!sql.isEmpty()) {
            System.out.println("RESULT: EXTRA QUERIES. Putting 3 products in a HashSet sent " + sql.size()
                    + " SELECTs: hashCode loaded each product's tags.");
        }
        if (exception != null) {
            System.out.println("RESULT: LAZY INITIALIZATION EXCEPTION. A product loaded earlier cannot even be put in a HashSet.");
        }
        if (sql.isEmpty() && exception == null) {
            System.out.println("RESULT: OK. No SQL and no exception: hashCode does not touch the tags.");
        }
    }

    private static void proxy(Shop shop) {
        ProductRepository products = shop.bean(ProductRepository.class);
        long orderId = ShopData.insertOrder(shop.jdbc, "ana", ShopData.KEYBOARD, ShopData.MOUSE);

        System.out.printf("  %-60s %s%n", "Product keyboard = products.findBySkuWithTags(\"KEYBOARD-01\")", "transaction 1: the catalogue");
        System.out.printf("  %-60s %s%n", "Order order = em.find(Order.class, " + orderId + ")", "transaction 2: an order");
        System.out.printf("  %-60s %s%n", "Product proxy = <its KEYBOARD-01 item>.getProduct()", "the same row, lazy");
        System.out.println();
        Product keyboard = shop.inTransaction(() -> products.findBySkuWithTags(ShopData.KEYBOARD).orElseThrow());
        boolean[] outcome = new boolean[2];
        shop.inTransaction(() -> {
            Order order = shop.em.find(Order.class, orderId);
            Product proxy = order.getItems().stream()
                    .map(LineItem::getProduct)
                    .filter(product -> product.getId().equals(keyboard.getId()))
                    .findFirst().orElseThrow();
            line("keyboard.getClass()", keyboard.getClass().getSimpleName());
            line("proxy.getClass()", proxy.getClass().getSimpleName());
            line("Hibernate.isInitialized(proxy)", Hibernate.isInitialized(proxy), "the row is not loaded yet");
            line("proxy.getId()", proxy.getId(), "known without loading the row");
            Object keyboardEqualsProxy = attempt(() -> keyboard.equals(proxy));
            line("keyboard.equals(proxy)", keyboardEqualsProxy);
            Object proxyEqualsKeyboard = attempt(() -> proxy.equals(keyboard));
            line("proxy.equals(keyboard)", proxyEqualsKeyboard);
            Object contains = attempt(() -> {
                Set<Product> inOrder = order.getItems().stream().map(LineItem::getProduct).collect(Collectors.toSet());
                return inOrder.contains(keyboard);
            });
            line("productsInOrder.contains(keyboard)", contains);
            outcome[0] = Boolean.TRUE.equals(keyboardEqualsProxy) && Boolean.TRUE.equals(proxyEqualsKeyboard);
            outcome[1] = Boolean.TRUE.equals(contains);
        });
        System.out.println();

        if (!outcome[0] || !outcome[1]) {
            System.out.println("RESULT: NOT EQUAL. KEYBOARD-01 and KEYBOARD-01, one row, and equals says they are different products.");
        } else {
            System.out.println("RESULT: OK. The catalogue's keyboard and the order's proxy are equal, both ways, and found in the Set.");
        }
    }

    // ---- Options ----

    private static Scenario parse(String[] args) {
        Scenario scenario = Scenario.NO_EQUALS;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException("--scenario needs a value");
                    }
                    scenario = Scenario.from(args[++i], true);
                }
                default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
            }
        }
        return scenario;
    }

    private static void printHelp() {
        System.out.println("Usage: ./demo [--scenario <name>]        (Windows: .\\demo [--scenario <name>])");
        System.out.println();
        System.out.println("Scenarios (DB = needs the database: docker compose up -d):");
        Scenario.printList(true);
        System.out.println();
        System.out.println("Default: no-equals. Examples:");
        System.out.println("  ./demo --scenario mutable");
        System.out.println("  ./demo --scenario new-items");
    }

    private Demo() {
    }
}

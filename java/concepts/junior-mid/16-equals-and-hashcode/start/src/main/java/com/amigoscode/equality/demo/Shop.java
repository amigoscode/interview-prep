package com.amigoscode.equality.demo;

import com.amigoscode.equality.EqualityApplication;
import com.amigoscode.equality.db.ShopData;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.function.Supplier;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionImplementor;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the database scenarios of ./demo and ./inspect share: the real application (Spring, Hibernate,
 * Postgres), a fresh set of products, transactions, and a look into the persistence context.
 */
final class Shop implements AutoCloseable {

    private final ConfigurableApplicationContext context;
    final JdbcTemplate jdbc;
    final EntityManager em;
    private final TransactionTemplate transactions;

    private Shop(ConfigurableApplicationContext context) {
        this.context = context;
        this.jdbc = context.getBean(JdbcTemplate.class);
        this.em = context.getBean(EntityManager.class);
        this.transactions = context.getBean(TransactionTemplate.class);
    }

    static Shop start() {
        SpringApplication app = new SpringApplication(EqualityApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        Shop shop = new Shop(app.run("--logging.level.root=WARN"));
        ShopData.reset(shop.jdbc);
        return shop;
    }

    <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    <T> T inTransaction(Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }

    void inTransaction(Runnable work) {
        transactions.executeWithoutResult(status -> work.run());
    }

    /** The rows of line_item, as the database has them right now (inside a transaction: as this transaction sees them). */
    void printLineItemRows() {
        List<String[]> rows = Tool.rows("id", "order_id", "sku", "quantity");
        jdbc.query("""
                select li.id, li.order_id, p.sku, li.quantity
                  from line_item li join product p on p.id = li.product_id
                 order by li.id
                """, row -> {
            rows.add(new String[] {row.getString(1), row.getString(2), row.getString(3), row.getString(4)});
        });
        Tool.table(rows);
    }

    int lineItemRows() {
        return jdbc.queryForObject("select count(*) from line_item", Integer.class);
    }

    /** Every entity the current transaction's persistence context holds, and whether it is loaded. */
    void printPersistenceContext() {
        SessionImplementor session = em.unwrap(SessionImplementor.class);
        List<String[]> rows = Tool.rows("entity", "Java object", "state");
        for (var holder : session.getPersistenceContextInternal().getEntityHoldersByKey().entrySet()) {
            EntityKey key = holder.getKey();
            EntityHolder value = holder.getValue();
            Object object = value.getProxy() != null ? value.getProxy() : value.getEntity();
            String state = value.getProxy() == null ? "loaded"
                    : value.getEntity() == null ? "proxy, row not loaded" : "proxy, row loaded";
            rows.add(new String[] {simpleName(key.getEntityName()) + "#" + key.getIdentifier(), Tool.identity(object), state});
        }
        rows.subList(1, rows.size()).sort((a, b) -> a[0].compareTo(b[0]));
        Tool.table(rows);
    }

    private static String simpleName(String entityName) {
        return entityName.substring(entityName.lastIndexOf('.') + 1);
    }

    @Override
    public void close() {
        context.close();
    }
}

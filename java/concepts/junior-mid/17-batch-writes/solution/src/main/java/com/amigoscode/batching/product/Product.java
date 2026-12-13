package com.amigoscode.batching.product;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Entity
@Table(name = "product")
public class Product {

    /**
     * The id comes from product_seq. Hibernate asks the sequence for a value once and then hands
     * out 50 ids from memory, so it knows every id before it sends a single INSERT, and can send the
     * INSERTs in batches. allocationSize must be the same number as the sequence's INCREMENT BY.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "product_ids")
    @SequenceGenerator(name = "product_ids", sequenceName = "product_seq", allocationSize = 50)
    private Long id;

    private String sku;

    private String name;

    private BigDecimal price;

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL)
    private List<StockLevel> stockLevels = new ArrayList<>();

    protected Product() {
    }

    public Product(String sku, String name, BigDecimal price) {
        this.sku = sku;
        this.name = name;
        this.price = price;
    }

    /** A new product with one stock level per warehouse in the row. */
    public static Product from(ProductRow row) {
        Product product = new Product(row.sku(), row.name(), row.price());
        new TreeMap<>(row.stock()).forEach(product::addStock);
        return product;
    }

    public void addStock(String warehouse, int quantity) {
        stockLevels.add(new StockLevel(this, warehouse, quantity));
    }

    /** Takes the new price and the new stock per warehouse from the feed. */
    public void update(ProductRow row) {
        this.price = row.price();
        Map<String, Integer> stock = row.stock();
        for (StockLevel level : stockLevels) {
            Integer quantity = stock.get(level.getWarehouse());
            if (quantity != null) {
                level.setQuantity(quantity);
            }
        }
    }

    public Long getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public List<StockLevel> getStockLevels() {
        return stockLevels;
    }
}

package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.equality.db.ShopData;
import com.amigoscode.equality.product.Product;
import com.amigoscode.equality.product.Tag;
import com.amigoscode.equality.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 6. These tests pass on purpose: they pin down what the persistence context promises (one
 * Java object per row, inside one transaction) and where that promise ends.
 */
@org.junit.jupiter.api.Tag("task6")
class PersistenceContextIT extends IntegrationTest {

    @Test
    @DisplayName("Inside one transaction, loading the same row twice gives the same Java object, so even Object.equals works (this documents the guarantee)")
    void oneRowOneObjectInOneTransaction() {
        inTransaction(() -> {
            Product byId = em.find(Product.class, productId(ShopData.KEYBOARD));
            Product bySku = products.findBySku(ShopData.KEYBOARD).orElseThrow();

            assertThat(bySku).as("find by id and find by SKU").isSameAs(byId);
        });
    }

    @Test
    @DisplayName("In two transactions, the same row comes back as two different Java objects (this documents where the guarantee ends)")
    void twoObjectsInTwoTransactions() {
        Product first = inTransaction(() -> products.findBySku(ShopData.KEYBOARD).orElseThrow());
        Product second = inTransaction(() -> products.findBySku(ShopData.KEYBOARD).orElseThrow());

        assertThat(second).isNotSameAs(first);
    }

    @Test
    @DisplayName("Tag uses Object.equals: a product's tags contain the tag loaded in the same transaction, and not the same tag loaded in another one (this documents the trap)")
    void identityEqualsAcrossTransactions() {
        Tag gamingFromEarlier = inTransaction(() -> gamingTag());

        inTransaction(() -> {
            Product keyboard = products.findBySku(ShopData.KEYBOARD).orElseThrow();
            Tag gamingNow = gamingTag();

            assertThat(keyboard.getTags().contains(gamingNow)).as("contains the gaming tag from this transaction").isTrue();
            assertThat(keyboard.getTags().contains(gamingFromEarlier)).as("contains the gaming tag from another transaction").isFalse();
        });
    }

    private Tag gamingTag() {
        return em.createQuery("select t from Tag t where t.name = 'gaming'", Tag.class).getSingleResult();
    }
}

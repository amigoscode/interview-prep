package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.equality.value.Bundle;
import com.amigoscode.equality.value.Money;
import com.amigoscode.equality.value.Sku;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 4: Bundle is a record, and a record is only as immutable as its components. */
@Tag("task4")
class BundleTest {

    private final Sku keyboard = new Sku("KEYBOARD-01");
    private final Sku mouse = new Sku("MOUSE-01");
    private final Sku headset = new Sku("HEADSET-01");

    @Test
    @DisplayName("Bundle: two bundles with the same name and SKUs are equal with the same hashCode: the record writes both (already passing: keep it that way)")
    void recordsWriteEqualsAndHashCode() {
        Bundle a = new Bundle("Desk set", List.of(keyboard, mouse));
        Bundle b = new Bundle("Desk set", new ArrayList<>(List.of(keyboard, mouse)));

        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
    }

    @Test
    @DisplayName("Bundle: changing the list a bundle was made from does not change the bundle, and its price is still found in the Map")
    void theCallersListCannotChangeTheBundle() {
        Map<Bundle, Money> prices = new HashMap<>();
        List<Sku> skus = new ArrayList<>(List.of(keyboard, mouse));
        Bundle desk = new Bundle("Desk set", skus);
        prices.put(desk, new Money("119.00", "EUR"));

        skus.add(headset); // the caller reuses its list for the next bundle

        assertThat(desk.skus()).as("the bundle's SKUs").containsExactly(keyboard, mouse);
        assertThat(prices.get(desk)).as("prices.get(desk)").isEqualTo(new Money("119.00", "EUR"));
    }

    @Test
    @DisplayName("Bundle: the list that skus() returns cannot be changed")
    void skusCannotBeChanged() {
        Bundle desk = new Bundle("Desk set", new ArrayList<>(List.of(keyboard, mouse)));

        assertThatThrownBy(() -> desk.skus().add(headset)).isInstanceOf(UnsupportedOperationException.class);
    }

    /** A record with an array component. Records compare arrays with ==, like Object.equals. */
    record Barcode(byte[] digits) {
    }

    @Test
    @DisplayName("A record with an array component compares the array by identity: two Barcodes with the same digits are not equal (this documents the trap)")
    void arraysInRecordsCompareByIdentity() {
        Barcode a = new Barcode(new byte[] {4, 0, 0, 6});
        Barcode b = new Barcode(new byte[] {4, 0, 0, 6});

        assertThat(a.equals(b)).as("a.equals(b)").isFalse();
    }
}

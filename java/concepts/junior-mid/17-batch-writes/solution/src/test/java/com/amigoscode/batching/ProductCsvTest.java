package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.batching.imports.BadCsvException;
import com.amigoscode.batching.imports.ProductCsv;
import com.amigoscode.batching.product.ProductRow;
import java.io.StringReader;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests: no Spring, no database. The feed format, which none of the tasks change. */
@Tag("baseline")
class ProductCsvTest {

    @Test
    @DisplayName("CSV: quoted fields keep their commas, quotes and line breaks")
    void quotedFields() {
        List<ProductRow> rows = read("""
                sku,name,price
                SKU-1,"Mug, ""large""
                second line",7.50
                SKU-2,Plain,1
                """);

        assertThat(rows).extracting(ProductRow::name).containsExactly("Mug, \"large\"\nsecond line", "Plain");
        assertThat(rows.get(0).price()).isEqualByComparingTo("7.50");
    }

    @Test
    @DisplayName("CSV: every column after price is a warehouse, and its value is the stock there")
    void warehouseColumns() {
        List<ProductRow> rows = read("""
                sku,name,price,LON,MAN
                SKU-1,Mug,7.50,12,3
                """);

        assertThat(rows.getFirst().stock()).isEqualTo(Map.of("LON", 12, "MAN", 3));
    }

    @Test
    @DisplayName("CSV: a price that is not a number is rejected with its line number")
    void badPrice() {
        assertThatThrownBy(() -> read("""
                sku,name,price
                SKU-1,Mug,7.50
                SKU-2,Kettle,cheap
                """))
                .isInstanceOf(BadCsvException.class)
                .hasMessageContaining("Line 3");
    }

    private static List<ProductRow> read(String csv) {
        return ProductCsv.read(new StringReader(csv)).toList();
    }
}

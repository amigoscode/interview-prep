package com.amigoscode.caching;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.caching.product.SlowProductSource;
import com.amigoscode.caching.support.IntegrationTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("baseline")
class ProductSourceIT extends IntegrationTest {

    @Autowired
    private SlowProductSource slowSource;

    @Test
    @DisplayName("Source: the slow source reads the product from Postgres, with the price it has right now")
    void readsTheCurrentRow() {
        jdbc.update("update product set price = 55.50 where id = 2");

        assertThat(slowSource.load(2).price()).isEqualByComparingTo(new BigDecimal("55.50"));
        assertThat(slowSource.load(2).name()).isEqualTo("4K monitor");
    }
}

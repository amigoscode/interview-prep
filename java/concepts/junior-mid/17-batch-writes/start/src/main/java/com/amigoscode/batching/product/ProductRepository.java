package com.amigoscode.batching.product;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, Long> {

    @Query("select distinct p from Product p left join fetch p.stockLevels where p.sku in :skus")
    List<Product> findWithStockLevelsBySkuIn(@Param("skus") Collection<String> skus);
}

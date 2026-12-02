package com.amigoscode.equality.product;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, Long> {

    Optional<Product> findBySku(String sku);

    /** The product with its tags already loaded, so they can be read after the transaction ends. */
    @Query("select p from Product p left join fetch p.tags where p.sku = :sku")
    Optional<Product> findBySkuWithTags(@Param("sku") String sku);
}

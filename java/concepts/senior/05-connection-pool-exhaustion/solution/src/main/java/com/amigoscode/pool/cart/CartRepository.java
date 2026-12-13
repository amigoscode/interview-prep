package com.amigoscode.pool.cart;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartRepository extends JpaRepository<Cart, Long> {

    /**
     * The cart, its items and their products in one SQL statement. Everything the caller needs is
     * loaded before the method returns, so nothing is lazy any more and no connection is needed later.
     */
    @Query("""
            select c from Cart c
              join fetch c.items i
              join fetch i.product
             where c.id = :id
            """)
    Optional<Cart> findWithItemsAndProducts(@Param("id") long id);
}

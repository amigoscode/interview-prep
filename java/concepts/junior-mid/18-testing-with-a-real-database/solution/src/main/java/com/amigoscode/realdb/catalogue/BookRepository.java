package com.amigoscode.realdb.catalogue;

import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The acceptance checks call findTopRated and findByShelf by name: fix them, do not rename them. */
public interface BookRepository extends JpaRepository<Book, Long> {

    /** The best rated books first. A book without a rating has no reviews yet: it goes last. */
    @Query("select b from Book b order by b.rating desc nulls last, b.id")
    List<Book> findTopRated(Limit limit);

    /** The books on one shelf, in the order they were added. */
    @Query("select b from Book b where b.shelf = :shelf order by b.addedAt, b.id")
    List<Book> findByShelf(@Param("shelf") String shelf);
}

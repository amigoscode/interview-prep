package com.amigoscode.realdb.catalogue;

import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** The acceptance checks call findTopRated and findByShelf by name: fix them, do not rename them. */
public interface BookRepository extends JpaRepository<Book, Long> {

    /** The best rated books first. A book without a rating has no reviews yet: it goes last. */
    @Query("select b from Book b order by b.rating desc")
    List<Book> findTopRated(Limit limit);

    /** The books on one shelf, in the order they were added. */
    List<Book> findByShelf(String shelf);
}

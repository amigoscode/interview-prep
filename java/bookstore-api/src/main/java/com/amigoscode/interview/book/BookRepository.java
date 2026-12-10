package com.amigoscode.interview.book;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BookRepository extends JpaRepository<Book, Long>, JpaSpecificationExecutor<Book> {

    // Fetch the author in the same query (LEFT JOIN): no query per book for the author.
    // Reviews and categories are collections, so they are not joined here (that would multiply rows
    // and force in-memory pagination); @BatchSize on Book loads them for the whole page at once.
    @Override
    @EntityGraph(attributePaths = "author")
    Page<Book> findAll(Pageable pageable);

    @Override
    @EntityGraph(attributePaths = "author")
    List<Book> findAll(Specification<Book> spec, Sort sort);

    @Override
    @EntityGraph(attributePaths = "author")
    Optional<Book> findById(Long id);

    long countByAuthorId(Long authorId);

}

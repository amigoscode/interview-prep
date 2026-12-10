package com.amigoscode.interview.todo;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

// Every query that returns todos for the API fetches the user in the same SELECT (a LEFT JOIN),
// so serialising todo.user costs no extra query. Comments are batch-loaded (see Todo.comments).
@Repository
public interface TodoRepository extends JpaRepository<Todo, Long>, JpaSpecificationExecutor<Todo> {

    @Override
    @EntityGraph(attributePaths = "user")
    List<Todo> findAll();

    @Override
    @EntityGraph(attributePaths = "user")
    Page<Todo> findAll(Specification<Todo> spec, Pageable pageable);

    @EntityGraph(attributePaths = "user")
    List<Todo> findByCompletedFalseAndDueDateBefore(LocalDate date, Sort sort);

    @EntityGraph(attributePaths = "user")
    List<Todo> findByCompletedFalseAndDueDateBetween(LocalDate from, LocalDate to, Sort sort);

}

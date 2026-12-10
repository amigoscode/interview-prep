package com.amigoscode.interview.todo;

import org.springframework.data.jpa.domain.Specification;

final class TodoSpecifications {

    private TodoSpecifications() {
    }

    /** Every non-null filter is ANDed together; no filters matches every todo. */
    static Specification<Todo> matching(TodoFilter filter) {
        Specification<Todo> spec = Specification.unrestricted();
        if (filter.completed() != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("completed"), filter.completed()));
        }
        if (filter.priority() != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("priority"), filter.priority()));
        }
        if (filter.userId() != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("user").get("id"), filter.userId()));
        }
        if (filter.search() != null && !filter.search().isBlank()) {
            String pattern = "%" + escapeLike(filter.search().strip().toLowerCase()) + "%";
            spec = spec.and((root, query, cb) -> cb.like(cb.lower(root.get("title")), pattern, '\\'));
        }
        return spec;
    }

    // "100%" must match a literal %, not "anything".
    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

}

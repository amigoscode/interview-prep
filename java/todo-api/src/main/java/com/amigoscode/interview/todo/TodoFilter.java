package com.amigoscode.interview.todo;

/** The optional filters of GET /api/todos. A null field means "don't filter on this". */
public record TodoFilter(Boolean completed, Priority priority, Long userId, String search) {

    public static TodoFilter none() {
        return new TodoFilter(null, null, null, null);
    }

}

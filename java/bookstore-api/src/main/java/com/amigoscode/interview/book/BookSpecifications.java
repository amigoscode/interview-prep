package com.amigoscode.interview.book;

import com.amigoscode.interview.author.Author;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Filters for GET /api/books/search. A blank or missing parameter means "no filter". */
final class BookSpecifications {

    private static final char ESCAPE = '\\';

    private BookSpecifications() {
    }

    static Specification<Book> search(String title, String genre, String authorName) {
        List<Specification<Book>> filters = new ArrayList<>();
        if (hasText(title)) {
            filters.add(titleContains(title));
        }
        if (hasText(genre)) {
            filters.add(genreIs(genre));
        }
        if (hasText(authorName)) {
            filters.add(authorNameContains(authorName));
        }
        return Specification.allOf(filters);
    }

    static Specification<Book> titleContains(String title) {
        return (root, query, cb) ->
                cb.like(cb.lower(root.get("title")), containsPattern(title), ESCAPE);
    }

    static Specification<Book> genreIs(String genre) {
        return (root, query, cb) -> cb.equal(root.get("genre"), genre.trim());
    }

    static Specification<Book> authorNameContains(String authorName) {
        return (root, query, cb) -> {
            Join<Book, Author> author = root.join("author", JoinType.INNER);
            return cb.like(cb.lower(author.get("name")), containsPattern(authorName), ESCAPE);
        };
    }

    /**
     * "%term%", lower-cased, with the user's own % and _ escaped so they match literally
     * (otherwise ?title=% would match every book).
     */
    static String containsPattern(String term) {
        String escaped = term.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

}

package com.amigoscode.interview;

import com.amigoscode.interview.author.Author;
import com.amigoscode.interview.book.Book;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found while writing the tests, not one of the tasks. With Lombok's @AllArgsConstructor on Author
 * (and -parameters, which Spring Boot turns on), Jackson 3 sees a second creator. Once it has read
 * an Author on its own (POST /api/authors), it can no longer read the nested {"author": {"id": 1}}
 * in POST /api/books: 400 "Cannot construct instance of Author". The entities now have only the
 * no-args constructor. A fresh mapper per test, because the failure depends on what was read first.
 */
class EntityJsonTest {

    @Test
    void aBookWithANestedAuthorCanBeReadAfterAnAuthor() {
        JsonMapper mapper = JsonMapper.builder().build();

        Author author = mapper.readValue("{\"name\": \"Stephen King\"}", Author.class);
        Book book = mapper.readValue("{\"title\": \"Carrie\", \"author\": {\"id\": 1}}", Book.class);

        assertThat(author.getName()).isEqualTo("Stephen King");
        assertThat(book.getAuthor().getId()).isEqualTo(1L);
    }

}

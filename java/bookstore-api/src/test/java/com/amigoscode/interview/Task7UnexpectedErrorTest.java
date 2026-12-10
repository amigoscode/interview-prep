package com.amigoscode.interview;

import com.amigoscode.interview.author.AuthorService;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** Task 7: anything unexpected is a 500 with a generic message and nothing internal. */
class Task7UnexpectedErrorTest extends ApiTestBase {

    @MockitoBean
    AuthorService authorService;

    @Test
    void unexpectedExceptionIs500WithoutInternals() {
        when(authorService.getAllAuthors())
                .thenThrow(new IllegalStateException("connection to db-prod-7 refused, password=hunter2"));

        Response response = get("/api/authors");

        Task7ErrorHandlingTest.assertErrorResponse(response, 500, "/api/authors");
        assertThat(response.<String>read("$.message")).isEqualTo("An unexpected error occurred");
        assertThat(response.body()).doesNotContain("hunter2").doesNotContain("db-prod-7");
    }

}

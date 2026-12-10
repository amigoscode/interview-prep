package com.amigoscode.interview;

import com.amigoscode.interview.author.AuthorService;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** Task 7: anything unexpected is a 500 ErrorResponse that gives nothing internal away. */
class Task7UnexpectedErrorCheck extends CheckBase {

    @MockitoBean
    AuthorService authorService;

    @Test
    void unexpectedExceptionIs500WithoutInternals() {
        when(authorService.getAllAuthors())
                .thenThrow(new IllegalStateException("connection to db-prod-7 refused, password=hunter2"));

        Response response = get("/api/authors");

        Task7ErrorHandlingCheck.assertErrorResponse(response, 500, "/api/authors");
        assertThat(response.body()).as("the exception's own message stays on the server")
                .doesNotContain("hunter2").doesNotContain("db-prod-7");
    }

}

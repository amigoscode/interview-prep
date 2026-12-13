package com.amigoscode.realdb.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.realdb.catalogue.CatalogueController.BookView;
import com.amigoscode.realdb.catalogue.CatalogueController.NewBook;
import com.amigoscode.realdb.support.PostgresTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/**
 * The whole application over HTTP, against the same Postgres as the other tests.
 *
 * <p>Not @Transactional: the server handles each request on its own thread, in its own transaction,
 * and commits it. A transaction around the test would roll back nothing the server did, and the
 * server could not see anything the test wrote in it. PostgresTest empties the tables before each test.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CatalogueApiTest extends PostgresTest {

    @LocalServerPort
    int port;

    RestClient http;

    @BeforeEach
    void client() {
        http = RestClient.create("http://localhost:" + port);
    }

    @Test
    void addsABook() {
        ResponseEntity<BookView> response = add("Beloved", "fiction");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long id = response.getBody().id();
        assertThat(response.getHeaders().getLocation()).hasToString("/api/books/" + id);
        assertThat(response.getBody().title()).isEqualTo("Beloved");
    }

    @Test
    void listsTheShelf() {
        add("Beloved", "fiction");
        add("Middlemarch", "fiction");
        add("Ariel", "poetry");

        List<BookView> shelf = http.get().uri("/api/shelves/fiction").retrieve()
                .body(new ParameterizedTypeReference<>() { });

        assertThat(shelf).extracting(BookView::title).containsExactly("Beloved", "Middlemarch");
    }

    private ResponseEntity<BookView> add(String title, String shelf) {
        return http.post().uri("/api/books")
                .body(new NewBook(title, Format.PAPERBACK, shelf))
                .retrieve()
                .toEntity(BookView.class);
    }
}

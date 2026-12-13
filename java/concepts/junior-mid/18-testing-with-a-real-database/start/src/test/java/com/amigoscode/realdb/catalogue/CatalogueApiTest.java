package com.amigoscode.realdb.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.realdb.catalogue.CatalogueController.BookView;
import com.amigoscode.realdb.catalogue.CatalogueController.NewBook;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

/** The whole application over HTTP, on H2 in PostgreSQL mode. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:catalogue;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
@Transactional // every test is rolled back
@DirtiesContext // a fresh database for the next test class
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CatalogueApiTest {

    @LocalServerPort
    int port;

    RestClient http;

    @BeforeEach
    void client() {
        http = RestClient.create("http://localhost:" + port);
    }

    @Test
    @Order(1)
    void addsABook() {
        ResponseEntity<BookView> response = add("Beloved", "fiction");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().id()).isEqualTo(1);
        assertThat(response.getHeaders().getLocation()).hasToString("/api/books/1");
    }

    @Test
    @Order(2)
    void listsTheShelf() {
        // Beloved was added by addsABook
        List<BookView> shelf = http.get().uri("/api/shelves/fiction").retrieve()
                .body(new ParameterizedTypeReference<>() { });

        assertThat(shelf).extracting(BookView::title).containsExactly("Beloved");
    }

    private ResponseEntity<BookView> add(String title, String shelf) {
        return http.post().uri("/api/books")
                .body(new NewBook(title, Format.PAPERBACK, shelf))
                .retrieve()
                .toEntity(BookView.class);
    }
}

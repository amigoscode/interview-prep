package com.amigoscode.realdb.catalogue;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class CatalogueController {

    public record NewBook(String title, Format format, String shelf) {
    }

    public record NewRating(BigDecimal rating) {
    }

    public record BookView(long id, String title, Format format, BigDecimal rating, String shelf) {

        static BookView of(Book book) {
            return new BookView(book.getId(), book.getTitle(), book.getFormat(), book.getRating(), book.getShelf());
        }
    }

    private final CatalogueService catalogue;

    public CatalogueController(CatalogueService catalogue) {
        this.catalogue = catalogue;
    }

    @PostMapping("/books")
    public ResponseEntity<BookView> addBook(@RequestBody NewBook request) {
        Book book = catalogue.addBook(request.title(), request.format(), request.shelf());
        return ResponseEntity.created(URI.create("/api/books/" + book.getId())).body(BookView.of(book));
    }

    @PutMapping("/books/{id}/rating")
    public BookView rate(@PathVariable long id, @RequestBody NewRating request) {
        return BookView.of(catalogue.rate(id, request.rating()));
    }

    @GetMapping("/books/top-rated")
    public List<BookView> topRated() {
        return catalogue.topRated().stream().map(BookView::of).toList();
    }

    @GetMapping("/shelves/{shelf}")
    public List<BookView> shelf(@PathVariable String shelf) {
        return catalogue.shelf(shelf).stream().map(BookView::of).toList();
    }
}

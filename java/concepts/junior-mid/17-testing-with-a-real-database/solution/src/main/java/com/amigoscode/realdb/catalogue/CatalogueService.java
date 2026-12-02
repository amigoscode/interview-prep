package com.amigoscode.realdb.catalogue;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogueService {

    static final int TOP_RATED_SIZE = 3;

    private final BookRepository books;

    public CatalogueService(BookRepository books) {
        this.books = books;
    }

    @Transactional
    public Book addBook(String title, Format format, String shelf) {
        return books.save(new Book(title, format, shelf));
    }

    @Transactional
    public Book rate(long bookId, BigDecimal rating) {
        Book book = books.findById(bookId).orElseThrow(() -> new BookNotFoundException(bookId));
        book.rate(rating);
        return book;
    }

    @Transactional(readOnly = true)
    public List<Book> topRated() {
        return books.findTopRated(Limit.of(TOP_RATED_SIZE));
    }

    @Transactional(readOnly = true)
    public List<Book> shelf(String shelf) {
        return books.findByShelf(shelf);
    }
}

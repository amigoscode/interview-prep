package com.amigoscode.interview.book;

import com.amigoscode.interview.author.Author;
import com.amigoscode.interview.author.AuthorRepository;
import com.amigoscode.interview.category.Category;
import com.amigoscode.interview.category.CategoryRepository;
import com.amigoscode.interview.config.CacheConfig;
import com.amigoscode.interview.exception.ResourceNotFoundException;
import org.hibernate.Hibernate;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class BookService {

    private final BookRepository bookRepository;
    private final AuthorRepository authorRepository;
    private final CategoryRepository categoryRepository;

    public BookService(BookRepository bookRepository,
                       AuthorRepository authorRepository,
                       CategoryRepository categoryRepository) {
        this.bookRepository = bookRepository;
        this.authorRepository = authorRepository;
        this.categoryRepository = categoryRepository;
    }

    /**
     * One page of books. The author comes in the same query (entity graph); reviews and categories
     * are batch-loaded for the whole page, so the query count no longer grows with the page size.
     * The result is cached per page/size/sort, so it is fully loaded before it leaves the session.
     */
    @Cacheable(CacheConfig.BOOKS)
    public Page<Book> getAllBooks(Pageable pageable) {
        Page<Book> page = bookRepository.findAll(pageable);
        page.forEach(BookService::loadCollections);
        return page;
    }

    @Cacheable(cacheNames = CacheConfig.BOOK, key = "#id")
    public Book getBookById(Long id) {
        return loadCollections(findBook(id));
    }

    public List<Book> searchBooks(String title, String genre, String authorName) {
        return bookRepository.findAll(BookSpecifications.search(title, genre, authorName), Sort.by("id"));
    }

    @Transactional
    @CacheEvict(cacheNames = CacheConfig.BOOKS, allEntries = true)
    public Book createBook(Book book) {
        book.setId(null);
        book.setAuthor(resolveAuthor(book.getAuthor()));
        return bookRepository.save(book);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheConfig.BOOK, key = "#id"),
            @CacheEvict(cacheNames = CacheConfig.BOOKS, allEntries = true)
    })
    public Book updateBook(Long id, Book changes) {
        Book book = findBook(id);
        book.setTitle(changes.getTitle());
        book.setIsbn(changes.getIsbn());
        book.setGenre(changes.getGenre());
        book.setPrice(changes.getPrice());
        book.setPublishedDate(changes.getPublishedDate());
        book.setAuthor(resolveAuthor(changes.getAuthor()));
        return loadCollections(book);
    }

    /** Deletes the book and, through the cascade on {@link Book#getReviews()}, its reviews. */
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheConfig.BOOK, key = "#id"),
            @CacheEvict(cacheNames = CacheConfig.BOOKS, allEntries = true)
    })
    public void deleteBook(Long id) {
        if (!bookRepository.existsById(id)) {
            throw new ResourceNotFoundException("Book", id);
        }
        bookRepository.deleteById(id);
    }

    /** Idempotent: adding a category the book already has changes nothing. */
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheConfig.BOOK, key = "#bookId"),
            @CacheEvict(cacheNames = CacheConfig.BOOKS, allEntries = true)
    })
    public Book addCategory(Long bookId, Long categoryId) {
        Book book = findBook(bookId);
        book.getCategories().add(findCategory(categoryId));
        return loadCollections(book);
    }

    /** Idempotent: removing a category the book does not have changes nothing. */
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheConfig.BOOK, key = "#bookId"),
            @CacheEvict(cacheNames = CacheConfig.BOOKS, allEntries = true)
    })
    public Book removeCategory(Long bookId, Long categoryId) {
        Book book = findBook(bookId);
        book.getCategories().remove(findCategory(categoryId));
        return loadCollections(book);
    }

    private Book findBook(Long id) {
        return bookRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Book", id));
    }

    private Category findCategory(Long id) {
        return categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category", id));
    }

    /** The client sends {"author": {"id": 1}}; load the real author so the response is complete. */
    private Author resolveAuthor(Author author) {
        if (author == null || author.getId() == null) {
            return null;
        }
        return authorRepository.findById(author.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Author", author.getId()));
    }

    /**
     * Cached books outlive the session that loaded them, so their lazy collections must be loaded
     * now; otherwise the next request would hit a LazyInitializationException while serializing.
     */
    private static Book loadCollections(Book book) {
        Hibernate.initialize(book.getReviews());
        Hibernate.initialize(book.getCategories());
        return book;
    }

}

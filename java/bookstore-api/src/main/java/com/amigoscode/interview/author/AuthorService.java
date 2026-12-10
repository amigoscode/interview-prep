package com.amigoscode.interview.author;

import com.amigoscode.interview.book.BookRepository;
import com.amigoscode.interview.config.CacheConfig;
import com.amigoscode.interview.exception.ConflictException;
import com.amigoscode.interview.exception.ResourceNotFoundException;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class AuthorService {

    private final AuthorRepository authorRepository;
    private final BookRepository bookRepository;

    public AuthorService(AuthorRepository authorRepository, BookRepository bookRepository) {
        this.authorRepository = authorRepository;
        this.bookRepository = bookRepository;
    }

    public List<Author> getAllAuthors() {
        return authorRepository.findAll();
    }

    public Author getAuthorById(Long id) {
        return authorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Author", id));
    }

    public Author createAuthor(Author author) {
        author.setId(null);
        author.setCreatedAt(LocalDateTime.now());
        return authorRepository.save(author);
    }

    // Cached books embed their author's name, so renaming an author must evict them.
    @Transactional
    @CacheEvict(cacheNames = {CacheConfig.BOOK, CacheConfig.BOOKS}, allEntries = true)
    public Author updateAuthor(Long id, Author updatedAuthor) {
        Author existingAuthor = getAuthorById(id);
        existingAuthor.setName(updatedAuthor.getName());
        existingAuthor.setBio(updatedAuthor.getBio());
        return authorRepository.save(existingAuthor);
    }

    /**
     * Refuses to delete an author who still has books (409) instead of letting the foreign key
     * fail with a 500. Deleting the books silently (cascade) would lose data the client may not
     * expect to lose; the client can delete or reassign the books first.
     */
    @Transactional
    public void deleteAuthor(Long id) {
        Author author = getAuthorById(id);
        long books = bookRepository.countByAuthorId(id);
        if (books > 0) {
            throw new ConflictException("Cannot delete author " + id + ": they still have " + books
                    + " book(s). Delete or reassign the books first.");
        }
        authorRepository.delete(author);
    }

}

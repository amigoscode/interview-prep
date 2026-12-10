package com.amigoscode.interview.book;

import com.amigoscode.interview.author.Author;
import com.amigoscode.interview.author.AuthorRepository;
import com.amigoscode.interview.category.CategoryRepository;
import com.amigoscode.interview.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Task 4: unit tests for BookService, with the repositories mocked. No Spring context. */
@ExtendWith(MockitoExtension.class)
class Task4BookServiceTest {

    @Mock
    BookRepository bookRepository;

    @Mock
    AuthorRepository authorRepository;

    @Mock
    CategoryRepository categoryRepository;

    @InjectMocks
    BookService bookService;

    private static Book book(Long id, String title) {
        Book book = new Book();
        book.setId(id);
        book.setTitle(title);
        book.setIsbn("isbn-" + title);
        book.setPrice(new BigDecimal("9.99"));
        return book;
    }

    private static Author author(Long id, String name) {
        Author author = new Author();
        author.setId(id);
        author.setName(name);
        return author;
    }

    @Test
    void getAllBooksReturnsWhatTheRepositoryReturns() {
        Pageable pageable = PageRequest.of(0, 10);
        Page<Book> page = new PageImpl<>(List.of(book(1L, "1984"), book(2L, "Animal Farm")), pageable, 2);
        when(bookRepository.findAll(pageable)).thenReturn(page);

        Page<Book> result = bookService.getAllBooks(pageable);

        assertThat(result.getContent()).extracting(Book::getTitle).containsExactly("1984", "Animal Farm");
        assertThat(result.getTotalElements()).isEqualTo(2);
        verify(bookRepository).findAll(pageable);
    }

    @Test
    void getAllBooksWithNoBooksReturnsAnEmptyPage() {
        Pageable pageable = PageRequest.of(0, 10);
        when(bookRepository.findAll(pageable)).thenReturn(Page.empty(pageable));

        assertThat(bookService.getAllBooks(pageable).getContent()).isEmpty();
    }

    @Test
    void getBookByIdReturnsTheBook() {
        when(bookRepository.findById(1L)).thenReturn(Optional.of(book(1L, "1984")));

        assertThat(bookService.getBookById(1L).getTitle()).isEqualTo("1984");
    }

    @Test
    void getBookByIdThrowsWhenMissing() {
        when(bookRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookService.getBookById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Book not found with id: 99");
    }

    @Test
    void createBookSavesAndReturnsTheSavedBook() {
        Book input = book(null, "Carrie");
        Book saved = book(11L, "Carrie");
        when(bookRepository.save(input)).thenReturn(saved);

        Book result = bookService.createBook(input);

        assertThat(result).isSameAs(saved);
        verify(bookRepository).save(input);
    }

    @Test
    void createBookIgnoresAnIdSentByTheClient() {
        Book input = book(1L, "Not an update");
        when(bookRepository.save(any(Book.class))).thenAnswer(invocation -> invocation.getArgument(0));

        bookService.createBook(input);

        ArgumentCaptor<Book> captor = ArgumentCaptor.forClass(Book.class);
        verify(bookRepository).save(captor.capture());
        assertThat(captor.getValue().getId()).isNull();
    }

    @Test
    void createBookLoadsTheAuthorById() {
        Book input = book(null, "Carrie");
        input.setAuthor(author(4L, null));
        Author stored = author(4L, "Frank Herbert");
        when(authorRepository.findById(4L)).thenReturn(Optional.of(stored));
        when(bookRepository.save(input)).thenReturn(input);

        Book result = bookService.createBook(input);

        assertThat(result.getAuthor()).isSameAs(stored);
    }

    @Test
    void createBookWithAnUnknownAuthorSavesNothing() {
        Book input = book(null, "Carrie");
        input.setAuthor(author(99L, null));
        when(authorRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookService.createBook(input)).isInstanceOf(ResourceNotFoundException.class);
        verify(bookRepository, never()).save(any());
    }

    @Test
    void deleteBookCallsDeleteById() {
        when(bookRepository.existsById(1L)).thenReturn(true);

        bookService.deleteBook(1L);

        verify(bookRepository).deleteById(1L);
    }

    @Test
    void deleteBookThrowsWhenMissingAndDeletesNothing() {
        when(bookRepository.existsById(99L)).thenReturn(false);

        assertThatThrownBy(() -> bookService.deleteBook(99L)).isInstanceOf(ResourceNotFoundException.class);
        verify(bookRepository, never()).deleteById(anyLong());
    }

    @Test
    void updateBookCopiesTheEditableFields() {
        Book existing = book(1L, "Old");
        when(bookRepository.findById(1L)).thenReturn(Optional.of(existing));
        Book changes = book(null, "New");
        changes.setGenre("Horror");
        changes.setPrice(new BigDecimal("1.50"));

        Book result = bookService.updateBook(1L, changes);

        assertThat(result).isSameAs(existing);
        assertThat(result.getTitle()).isEqualTo("New");
        assertThat(result.getGenre()).isEqualTo("Horror");
        assertThat(result.getPrice()).isEqualByComparingTo("1.50");
        assertThat(result.getId()).isEqualTo(1L);
    }

}

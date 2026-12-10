package com.amigoscode.interview.todo;

import com.amigoscode.interview.error.BadRequestException;
import com.amigoscode.interview.error.ResourceNotFoundException;
import com.amigoscode.interview.user.User;
import com.amigoscode.interview.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Task 6: TodoService with the repositories mocked. No Spring, no database. */
@ExtendWith(MockitoExtension.class)
class TodoServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2025-03-10T08:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2025, 3, 10);

    @Mock
    private TodoRepository todoRepository;

    @Mock
    private UserRepository userRepository;

    private TodoService todoService;

    @BeforeEach
    void setUp() {
        todoService = new TodoService(todoRepository, userRepository, CLOCK);
    }

    @Test
    void getAllTodosReturnsWhatTheRepositoryFinds() {
        List<Todo> todos = List.of(todo(1L, "a"), todo(2L, "b"));
        when(todoRepository.findAll()).thenReturn(todos);

        assertThat(todoService.getAllTodos()).isSameAs(todos);
    }

    @Test
    void createTodoStartsIncompleteAndStampsCreatedAt() {
        when(todoRepository.save(any(Todo.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Todo input = todo(null, "Learn Docker");
        input.setCompleted(true);

        Todo created = todoService.createTodo(input);

        assertThat(created.getCompleted()).isFalse();
        assertThat(created.getCreatedAt()).isEqualTo(LocalDateTime.of(2025, 3, 10, 8, 0));
        verify(todoRepository).save(input);
    }

    @Test
    void createTodoIgnoresAClientSentId() {
        when(todoRepository.save(any(Todo.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Todo created = todoService.createTodo(todo(5L, "Sneaky"));

        assertThat(created.getId()).isNull();
    }

    @Test
    void createTodoLoadsTheOwner() {
        User owner = new User();
        owner.setId(1L);
        owner.setUsername("johndoe");
        when(userRepository.findById(1L)).thenReturn(Optional.of(owner));
        when(todoRepository.save(any(Todo.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Todo input = todo(null, "Mine");
        input.setUser(reference(1L));

        assertThat(todoService.createTodo(input).getUser()).isSameAs(owner);
    }

    @Test
    void createTodoRejectsAnUnknownOwner() {
        when(userRepository.findById(9L)).thenReturn(Optional.empty());
        Todo input = todo(null, "Orphan");
        input.setUser(reference(9L));

        assertThatThrownBy(() -> todoService.createTodo(input)).isInstanceOf(BadRequestException.class);
        verify(todoRepository, never()).save(any());
    }

    @Test
    void deleteTodoDeletesTheTodoItFinds() {
        Todo existing = todo(1L, "a");
        when(todoRepository.findById(1L)).thenReturn(Optional.of(existing));

        todoService.deleteTodo(1L);

        verify(todoRepository).delete(existing);
    }

    @Test
    void deleteTodoOfAnUnknownIdThrowsNotFound() {
        when(todoRepository.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> todoService.deleteTodo(9L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Todo not found with id: 9");
        verify(todoRepository, never()).delete(any(Todo.class));
    }

    @Test
    void getTodoByIdThrowsNotFound() {
        when(todoRepository.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> todoService.getTodoById(9L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateTodoCopiesOnlyTheEditableFields() {
        Todo existing = todo(1L, "old");
        existing.setCompleted(false);
        when(todoRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(todoRepository.save(existing)).thenReturn(existing);
        Todo changes = todo(7L, "new");
        changes.setDescription("desc");
        changes.setPriority(Priority.LOW);
        changes.setDueDate(TODAY);
        changes.setCompleted(true);

        Todo updated = todoService.updateTodo(1L, changes);

        assertThat(updated.getId()).isEqualTo(1L);
        assertThat(updated.getTitle()).isEqualTo("new");
        assertThat(updated.getDescription()).isEqualTo("desc");
        assertThat(updated.getPriority()).isEqualTo(Priority.LOW);
        assertThat(updated.getDueDate()).isEqualTo(TODAY);
        assertThat(updated.getCompleted()).isFalse();
    }

    @Test
    void markCompleteSetsCompleted() {
        Todo existing = todo(1L, "a");
        existing.setCompleted(false);
        when(todoRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(todoRepository.save(existing)).thenReturn(existing);

        assertThat(todoService.markComplete(1L).getCompleted()).isTrue();
    }

    @Test
    void overdueMeansBeforeToday() {
        todoService.getOverdueTodos();

        verify(todoRepository).findByCompletedFalseAndDueDateBefore(eq(TODAY), any(Sort.class));
    }

    @Test
    void upcomingRunsFromTodayToTodayPlusDaysInclusive() {
        ArgumentCaptor<LocalDate> from = ArgumentCaptor.forClass(LocalDate.class);
        ArgumentCaptor<LocalDate> to = ArgumentCaptor.forClass(LocalDate.class);

        todoService.getUpcomingTodos(3);

        verify(todoRepository).findByCompletedFalseAndDueDateBetween(from.capture(), to.capture(), any(Sort.class));
        assertThat(from.getValue()).isEqualTo(TODAY);
        assertThat(to.getValue()).isEqualTo(LocalDate.of(2025, 3, 13));
    }

    @Test
    void upcomingRejectsNegativeDays() {
        assertThatThrownBy(() -> todoService.getUpcomingTodos(-1)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(todoRepository);
    }

    private static Todo todo(Long id, String title) {
        Todo todo = new Todo();
        todo.setId(id);
        todo.setTitle(title);
        todo.setPriority(Priority.MEDIUM);
        return todo;
    }

    private static User reference(Long id) {
        User user = new User();
        user.setId(id);
        return user;
    }

}

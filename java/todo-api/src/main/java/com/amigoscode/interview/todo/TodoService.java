package com.amigoscode.interview.todo;

import com.amigoscode.interview.error.BadRequestException;
import com.amigoscode.interview.error.ResourceNotFoundException;
import com.amigoscode.interview.user.User;
import com.amigoscode.interview.user.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class TodoService {

    private static final Sort BY_DUE_DATE = Sort.by("dueDate", "id");

    private final TodoRepository todoRepository;
    private final UserRepository userRepository;
    private final Clock clock;

    public TodoService(TodoRepository todoRepository, UserRepository userRepository, Clock clock) {
        this.todoRepository = todoRepository;
        this.userRepository = userRepository;
        this.clock = clock;
    }

    // The N+1 is fixed in the repository: findAll() fetches each todo's user in the same query.
    public List<Todo> getAllTodos() {
        return todoRepository.findAll();
    }

    public Page<Todo> findTodos(TodoFilter filter, Pageable pageable) {
        return todoRepository.findAll(TodoSpecifications.matching(filter), pageable);
    }

    public Todo getTodoById(Long id) {
        return todoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Todo not found with id: " + id));
    }

    @Transactional
    public Todo createTodo(Todo todo) {
        todo.setId(null);                     // a client-sent id must not overwrite an existing todo
        todo.setComments(new ArrayList<>());  // comments are created through /api/comments
        todo.setCompleted(false);
        todo.setCreatedAt(LocalDateTime.now(clock));
        todo.setUser(resolveUser(todo.getUser()));
        return todoRepository.save(todo);
    }

    // Only the fields a client may edit. completed has its own endpoint; id, createdAt and the
    // owner never change through an update.
    @Transactional
    public Todo updateTodo(Long id, Todo updatedTodo) {
        Todo existing = getTodoById(id);
        existing.setTitle(updatedTodo.getTitle());
        existing.setDescription(updatedTodo.getDescription());
        existing.setPriority(updatedTodo.getPriority());
        existing.setDueDate(updatedTodo.getDueDate());
        return todoRepository.save(existing);
    }

    // Idempotent: completing a completed todo is not an error.
    @Transactional
    public Todo markComplete(Long id) {
        Todo todo = getTodoById(id);
        todo.setCompleted(true);
        return todoRepository.save(todo);
    }

    @Transactional
    public void deleteTodo(Long id) {
        todoRepository.delete(getTodoById(id));
    }

    /** Incomplete todos due before today, oldest first. */
    public List<Todo> getOverdueTodos() {
        return todoRepository.findByCompletedFalseAndDueDateBefore(LocalDate.now(clock), BY_DUE_DATE);
    }

    /** Incomplete todos due from today up to and including today + days, soonest first. */
    public List<Todo> getUpcomingTodos(int days) {
        if (days < 0) {
            throw new IllegalArgumentException("days must not be negative");
        }
        LocalDate today = LocalDate.now(clock);
        return todoRepository.findByCompletedFalseAndDueDateBetween(today, today.plusDays(days), BY_DUE_DATE);
    }

    private User resolveUser(User user) {
        if (user == null || user.getId() == null) {
            return null;
        }
        return userRepository.findById(user.getId())
                .orElseThrow(() -> new BadRequestException("User not found with id: " + user.getId()));
    }

}

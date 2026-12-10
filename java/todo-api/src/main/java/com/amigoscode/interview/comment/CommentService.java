package com.amigoscode.interview.comment;

import com.amigoscode.interview.error.ResourceNotFoundException;
import com.amigoscode.interview.todo.Todo;
import com.amigoscode.interview.todo.TodoRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class CommentService {

    private final CommentRepository commentRepository;
    private final TodoRepository todoRepository;
    private final Clock clock;

    public CommentService(CommentRepository commentRepository, TodoRepository todoRepository, Clock clock) {
        this.commentRepository = commentRepository;
        this.todoRepository = todoRepository;
        this.clock = clock;
    }

    // As before: a todo with no comments, or no such todo, gives an empty list.
    public List<Comment> getCommentsByTodoId(Long todoId) {
        return commentRepository.findByTodoId(todoId);
    }

    @Transactional
    public Comment createComment(Long todoId, Comment comment) {
        Todo todo = todoRepository.findById(todoId)
                .orElseThrow(() -> new ResourceNotFoundException("Todo not found with id: " + todoId));
        comment.setId(null);
        comment.setTodo(todo);
        comment.setCreatedAt(LocalDateTime.now(clock));
        return commentRepository.save(comment);
    }

}

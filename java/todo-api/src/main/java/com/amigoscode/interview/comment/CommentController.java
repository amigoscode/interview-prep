package com.amigoscode.interview.comment;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/comments")
public class CommentController {

    private final CommentService commentService;

    public CommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    @GetMapping("/todo/{todoId}")
    public ResponseEntity<List<Comment>> getCommentsByTodoId(@PathVariable Long todoId) {
        return ResponseEntity.ok(commentService.getCommentsByTodoId(todoId));
    }

    @PostMapping("/todo/{todoId}")
    public ResponseEntity<Comment> createComment(
            @PathVariable Long todoId,
            @RequestBody Comment comment) {
        return new ResponseEntity<>(commentService.createComment(todoId, comment), HttpStatus.CREATED);
    }

}

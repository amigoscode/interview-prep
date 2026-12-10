package com.amigoscode.interview.todo;

import com.amigoscode.interview.comment.Comment;
import com.amigoscode.interview.user.User;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "todos")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Todo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank(message = "title is required")
    private String title;

    private String description;

    @NotNull(message = "priority is required")
    @Enumerated(EnumType.STRING)
    private Priority priority;

    private Boolean completed;

    private LocalDate dueDate;

    private LocalDateTime createdAt;

    @ManyToOne
    @JoinColumn(name = "user_id")
    @JsonIgnoreProperties({"todos"})
    private User user;

    // REMOVE: deleting a todo (or its user) deletes its comments instead of failing on the FK.
    // BatchSize: comments are serialised with every todo, so load them for a whole page in one
    // query instead of one query per todo (the second half of the N+1).
    @OneToMany(mappedBy = "todo", cascade = CascadeType.REMOVE)
    @BatchSize(size = 100)
    @JsonIgnoreProperties({"todo"})
    private List<Comment> comments = new ArrayList<>();

}

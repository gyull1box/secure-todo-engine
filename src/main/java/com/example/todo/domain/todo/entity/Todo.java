package com.example.todo.domain.todo.entity;

import com.example.todo.domain.user.entity.User;
import com.example.todo.global.common.BaseTimeEntity;
import jakarta.persistence.*;

@Entity
@Table(name = "todos", indexes = @Index(name = "idx_todos_owner_created",
        columnList = "user_id, created_at, id"))
public class Todo extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(length = 5000)
    private String content;

    @Column(nullable = false)
    private boolean completed;

    protected Todo() {}

    public Todo(User user, String title, String content, boolean completed) {
        this.user = user;
        this.title = title;
        this.content = content;
        this.completed = completed;
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getTitle() {
        return title;
    }

    public String getContent() {
        return content;
    }

    public boolean isCompleted() {
        return completed;
    }

    public void update(String title, String content, boolean completed) {
        this.title = title;
        this.content = content;
        this.completed = completed;
    }
}

package com.example.todo.domain.user.entity;

import com.example.todo.global.common.BaseTimeEntity;
import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "users", indexes = {
        @Index(name = "uk_users_subject", columnList = "subject", unique = true),
        @Index(name = "uk_users_email", columnList = "email", unique = true)
})
public class User extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false, length = 36)
    private String subject = UUID.randomUUID().toString();

    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    @Column(nullable = false, length = 50)
    private String name;

    protected User() {}

    public User(String email, String passwordHash, String name) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.name = name;
    }

    public Long getId() {
        return id;
    }

    public String getSubject() {
        return subject;
    }

    public String getEmail() {
        return email;
    }

    public String passwordHash() {
        return passwordHash;
    }

    public String getName() {
        return name;
    }

    public void rename(String name) {
        this.name = name;
    }
}

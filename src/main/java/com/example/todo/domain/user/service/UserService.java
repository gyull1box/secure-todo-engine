package com.example.todo.domain.user.service;

import com.example.todo.domain.todo.repository.TodoRepository;
import com.example.todo.domain.user.dto.LoginRequest;
import com.example.todo.domain.user.dto.LoginResponse;
import com.example.todo.domain.user.dto.SignupRequest;
import com.example.todo.domain.user.dto.UpdateProfileRequest;
import com.example.todo.domain.user.dto.UserResponse;
import com.example.todo.domain.user.entity.User;
import com.example.todo.domain.user.repository.UserRepository;
import com.example.todo.global.error.BusinessException;
import com.example.todo.global.error.ErrorCode;
import com.example.todo.global.security.AccessTokenIssuer;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.UUID;

@Service
public class UserService {
    private final UserRepository users;
    private final TodoRepository todos;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactions;
    private final AccessTokenIssuer tokens;
    private final String dummyHash;

    public UserService(UserRepository users, TodoRepository todos, PasswordEncoder passwordEncoder,
                       TransactionTemplate transactions, AccessTokenIssuer tokens) {
        this.users = users;
        this.todos = todos;
        this.passwordEncoder = passwordEncoder;
        this.transactions = transactions;
        this.tokens = tokens;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public UserResponse updateProfile(String subject, UpdateProfileRequest request) {
        User user = users.findBySubject(subject)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        user.rename(request.name());
        return UserResponse.from(user);
    }

    @Transactional
    public void withdraw(String subject) {
        todos.deleteAllByOwnerSubject(subject);
        if (users.deleteAccount(subject) == 0) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }

    public LoginResponse login(LoginRequest request) {
        if (request.password().length() > 72 || request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        var account = users.findByEmail(request.email());
        // Run BCrypt even when the email is unknown.
        boolean matches = passwordEncoder.matches(request.password(), account.map(User::passwordHash).orElse(dummyHash));
        if (!matches || account.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        return new LoginResponse(tokens.issue(account.get().getSubject()));
    }

    public UserResponse signup(SignupRequest request) {
        String hash = passwordEncoder.encode(request.password());
        User user = new User(request.email(), hash, request.name());
        try {
            // Hash before acquiring a connection. The unique index decides competing inserts.
            return transactions.execute(status -> UserResponse.from(users.saveAndFlush(user)));
        } catch (DataAccessException ex) {
            // Hibernate can wrap SQLite constraints differently from DataIntegrityViolationException.
            if (ex.getMostSpecificCause() instanceof SQLException sql
                    && sql.getMessage() != null
                    && sql.getMessage().endsWith("(UNIQUE constraint failed: users.email)")) {
                throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
            }
            throw ex;
        }
    }
}

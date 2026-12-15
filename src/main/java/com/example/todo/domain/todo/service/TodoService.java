package com.example.todo.domain.todo.service;

import com.example.todo.domain.todo.dto.CreateTodoRequest;
import com.example.todo.domain.todo.dto.TodoResponse;
import com.example.todo.domain.todo.dto.UpdateTodoRequest;
import com.example.todo.domain.todo.entity.Todo;
import com.example.todo.domain.todo.repository.TodoRepository;
import com.example.todo.domain.user.repository.UserRepository;
import com.example.todo.global.error.BusinessException;
import com.example.todo.global.error.ErrorCode;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class TodoService {
    private final TodoRepository todos;
    private final UserRepository users;

    public TodoService(TodoRepository todos, UserRepository users) {
        this.todos = todos;
        this.users = users;
    }

    @Transactional
    public TodoResponse create(Long userId, CreateTodoRequest request) {
        Todo todo = new Todo(users.getReferenceById(userId), request.title(), request.content(), request.completed());
        try {
            return TodoResponse.from(todos.saveAndFlush(todo));
        } catch (DataAccessException ex) {
            // The owner can disappear between JWT authentication and the INSERT.
            if (ex.getMostSpecificCause() instanceof SQLiteException sql
                    && sql.getResultCode() == SQLiteErrorCode.SQLITE_CONSTRAINT_FOREIGNKEY) {
                throw new BusinessException(ErrorCode.TODO_OWNER_CONFLICT);
            }
            throw ex;
        }
    }

    public List<TodoResponse> list(Long userId) {
        return todos.findAllByUserIdOrderByCreatedAtDescIdDesc(userId).stream()
                .map(TodoResponse::from)
                .toList();
    }

    public List<TodoResponse> search(Long userId, String keyword) {
        String term = keyword.strip();
        if (term.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String literal = term.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return todos.searchByTitle(userId, "%" + literal + "%").stream()
                .map(TodoResponse::from)
                .toList();
    }

    public TodoResponse get(Long userId, Long id) {
        return TodoResponse.from(findOwned(userId, id));
    }

    @Transactional
    public TodoResponse update(Long userId, Long id, UpdateTodoRequest request) {
        Todo todo = findOwned(userId, id);
        todo.update(request.title(), request.content(), request.completed());
        // Run @PreUpdate before constructing the response.
        todos.flush();
        return TodoResponse.from(todo);
    }

    @Transactional
    public void delete(Long userId, Long id) {
        todos.delete(findOwned(userId, id));
    }

    private Todo findOwned(Long userId, Long id) {
        return todos.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TODO_NOT_FOUND));
    }
}

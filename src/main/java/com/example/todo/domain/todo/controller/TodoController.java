package com.example.todo.domain.todo.controller;

import com.example.todo.domain.todo.dto.CreateTodoRequest;
import com.example.todo.domain.todo.dto.TodoResponse;
import com.example.todo.domain.todo.dto.UpdateTodoRequest;
import com.example.todo.domain.todo.service.TodoService;
import com.example.todo.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/todos")
public class TodoController {
    private final TodoService todos;

    public TodoController(TodoService todos) {
        this.todos = todos;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TodoResponse create(@AuthenticationPrincipal AuthenticatedUser user,
                               @Valid @RequestBody CreateTodoRequest request) {
        return todos.create(user.userId(), request);
    }

    @GetMapping
    public List<TodoResponse> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return todos.list(user.userId());
    }

    @GetMapping("/search")
    public List<TodoResponse> search(@AuthenticationPrincipal AuthenticatedUser user,
                                     @RequestParam String keyword) {
        return todos.search(user.userId(), keyword);
    }

    @GetMapping("/{id}")
    public TodoResponse get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id) {
        return todos.get(user.userId(), id);
    }

    @PutMapping("/{id}")
    public TodoResponse update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id,
                               @Valid @RequestBody UpdateTodoRequest request) {
        return todos.update(user.userId(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id) {
        todos.delete(user.userId(), id);
    }
}

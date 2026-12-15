package com.example.todo.domain.user.controller;

import com.example.todo.domain.user.dto.LoginRequest;
import com.example.todo.domain.user.dto.LoginResponse;
import com.example.todo.domain.user.dto.SignupRequest;
import com.example.todo.domain.user.dto.UpdateProfileRequest;
import com.example.todo.domain.user.dto.UserResponse;
import com.example.todo.domain.user.service.UserService;
import com.example.todo.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/users")
public class UserController {
    private final UserService users;

    public UserController(UserService users) {
        this.users = users;
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse signup(@Valid @RequestBody SignupRequest request) {
        return users.signup(request);
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return users.login(request);
    }

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        return user.profile();
    }

    @PutMapping("/me")
    public UserResponse update(@AuthenticationPrincipal AuthenticatedUser user,
                               @Valid @RequestBody UpdateProfileRequest request) {
        return users.updateProfile(user.profile().id(), request);
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@AuthenticationPrincipal AuthenticatedUser user) {
        users.withdraw(user.profile().id());
    }
}

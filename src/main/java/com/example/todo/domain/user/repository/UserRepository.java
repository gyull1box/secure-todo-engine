package com.example.todo.domain.user.repository;

import com.example.todo.domain.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);
    Optional<User> findBySubject(String subject);

    @Modifying
    @Query("delete from User u where u.subject = :subject")
    int deleteAccount(@Param("subject") String subject);
}

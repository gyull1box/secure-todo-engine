package com.example.todo.domain.todo.repository;

import com.example.todo.domain.todo.entity.Todo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TodoRepository extends JpaRepository<Todo, Long> {
    List<Todo> findAllByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    Optional<Todo> findByIdAndUserId(Long id, Long userId);

    @Query("""
            select t from Todo t
            where t.user.id = :userId and t.title like :pattern escape '!'
            order by t.createdAt desc, t.id desc
            """)
    List<Todo> searchByTitle(@Param("userId") Long userId, @Param("pattern") String pattern);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Todo t where t.user.id = (select u.id from User u where u.subject = :subject)")
    void deleteAllByOwnerSubject(@Param("subject") String subject);
}

package com.example.todo;

import com.example.todo.domain.todo.entity.Todo;
import com.example.todo.domain.todo.repository.TodoRepository;
import com.example.todo.domain.user.entity.User;
import com.example.todo.domain.user.repository.UserRepository;
import com.example.todo.domain.user.service.UserService;
import com.example.todo.global.error.BusinessException;
import com.example.todo.global.error.ErrorCode;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SQLiteIntegrationTest {
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired TodoRepository todos;
    @Autowired UserService userService;

    @Test
    @DisplayName("인증 직후 사라진 UUID로 탈퇴해도 다른 회원의 TODO는 삭제되지 않는다")
    void withdrawalWithStaleSubjectDoesNotDeleteAnotherAccount() {
        User owner = new User("kept@example.com", "test-hash", "kept");
        em.persist(owner);
        Todo item = new Todo(owner, "keep", null, false);
        em.persist(item);

        assertThatThrownBy(() -> userService.withdraw(UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.UNAUTHORIZED));

        em.clear();
        assertThat(em.find(User.class, owner.getId())).isNotNull();
        assertThat(em.find(Todo.class, item.getId())).isNotNull();
    }

    @Test
    @DisplayName("TODO 일괄 삭제 전 변경을 반영하고 삭제 후 1차 캐시를 비운다")
    void bulkDeleteFlushesPendingChangesAndClearsManagedEntities() {
        User owner = new User("bulk@example.com", "test-hash", "before");
        em.persist(owner);
        Todo todo = new Todo(owner, "remove", null, false);
        em.persist(todo);
        owner.rename("after");

        todos.deleteAllByOwnerSubject(owner.getSubject());

        assertThat(em.contains(todo)).isFalse();
        assertThat(em.contains(owner)).isFalse();
        assertThat(em.find(Todo.class, todo.getId())).isNull();
        assertThat(em.find(User.class, owner.getId()).getName()).isEqualTo("after");
    }

    @Test
    @DisplayName("테스트는 파일 없는 SQLite 연결에서 외래 키 검사를 활성화한다")
    void inMemoryDatabase() {
        em.unwrap(org.hibernate.Session.class).doWork(connection -> {
            String url = connection.getMetaData().getURL();
            assertThat(url).startsWith("jdbc:sqlite:file:todo-").endsWith("?mode=memory&cache=shared");
            try (var peer = DriverManager.getConnection(url + "&foreign_keys=on");
                 var statement = peer.createStatement();
                 var rows = statement.executeQuery("SELECT count(*) FROM users")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isZero();
            }
        });
        assertThat(jdbc.queryForObject("SELECT file FROM pragma_database_list WHERE name='main'", String.class))
                .isEmpty();
        assertThat(jdbc.queryForObject("PRAGMA foreign_keys", Integer.class)).isOne();
    }

    @Test
    @DisplayName("연속 저장한 TODO의 ID와 소유자를 DB에서 다시 읽는다")
    void generatedKeys() {
        User owner = new User("owner@example.com", "test-hash", "owner");
        em.persist(owner);
        Todo first = new Todo(owner, "첫 번째", null, false);
        Todo second = new Todo(owner, "두 번째", "내용", false);
        em.persist(first);
        em.persist(second);
        User other = new User("other@example.com", "test-hash", "other");
        em.persist(other);
        em.persist(new Todo(other, "타인", null, false));
        em.flush();
        em.clear();

        assertThat(owner.getId()).isPositive();
        assertThat(first.getId()).isPositive();
        assertThat(second.getId()).isGreaterThan(first.getId());
        var owned = em.createQuery("select t from Todo t where t.user.id = :owner order by t.id", Todo.class)
                .setParameter("owner", owner.getId()).getResultList();
        assertThat(owned).extracting(Todo::getId).containsExactly(first.getId(), second.getId());
        Todo stored = owned.get(1);
        assertThat(stored.getTitle()).isEqualTo("두 번째");
        assertThat(stored.getUser().getSubject()).isEqualTo(owner.getSubject());
        assertThat(stored.getCreatedAt()).isNotNull();
        assertThat(stored.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("회원 프록시로 저장한 TODO의 생성·수정 시각이 DB 재조회 후에도 정확히 일치한다")
    void proxyInsertAndTimestampRoundTrip() {
        assertThat(jdbc.queryForObject("PRAGMA foreign_keys", Integer.class)).isOne();
        User owner = new User("time@example.com", "test-hash", "owner");
        em.persist(owner);
        em.flush();
        em.clear();

        User proxy = users.getReferenceById(owner.getId());
        assertThat(em.getEntityManagerFactory().getPersistenceUnitUtil().isLoaded(proxy)).isFalse();
        Todo todo = new Todo(proxy, "before", null, false);
        em.persist(todo);
        em.flush();
        Instant created = todo.getCreatedAt();
        assertThat(created.getNano() % 1_000_000).isZero();
        assertThat(todo.getUpdatedAt()).isEqualTo(created);
        em.clear();

        Todo stored = em.find(Todo.class, todo.getId());
        assertThat(stored.getUser().getId()).isEqualTo(owner.getId());
        assertThat(stored.getCreatedAt()).isEqualTo(created);
        assertThat(stored.getUpdatedAt()).isEqualTo(created);

        // A known old value makes the update assertion independent of clock resolution.
        jdbc.update("UPDATE todos SET updated_at = 0 WHERE id = ?", stored.getId());
        em.refresh(stored);
        assertThat(stored.getUpdatedAt()).isEqualTo(Instant.EPOCH);
        stored.update("after", null, true);
        em.flush();
        Instant updated = stored.getUpdatedAt();
        assertThat(updated).isAfter(Instant.EPOCH);
        assertThat(updated.getNano() % 1_000_000).isZero();
        em.clear();
        Todo reloaded = em.find(Todo.class, todo.getId());
        assertThat(reloaded.getCreatedAt()).isEqualTo(created);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(updated);
        assertThat(reloaded.getTitle()).isEqualTo("after");
    }

    @Test
    @DisplayName("UUID는 문자열로 저장되며 이메일이 달라도 중복할 수 없다")
    void uniqueSubject() {
        User user = new User("one@example.com", "test-hash", "first");
        em.persist(user);
        String subject = jdbc.queryForObject("SELECT subject FROM users WHERE id = ? AND typeof(subject) = 'text'",
                String.class, user.getId());
        assertThat(UUID.fromString(subject).toString()).isEqualTo(user.getSubject());
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO users(subject, email, password_hash, name, created_at, updated_at)
                VALUES (?, 'two@example.com', 'test-hash', 'second', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, subject))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasStackTraceContaining("UNIQUE constraint failed: users.subject");
    }

    @Test
    @DisplayName("같은 이메일을 두 번 저장할 수 없다")
    void uniqueEmail() {
        em.persist(new User("same@example.com", "test-hash", "first"));
        assertThatThrownBy(() -> em.persist(new User("same@example.com", "test-hash", "second")))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasStackTraceContaining("UNIQUE constraint failed: users.email");
    }

    @Test
    @DisplayName("존재하지 않는 회원의 TODO 저장을 DB가 거부한다")
    void foreignKey() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO todos(user_id, title, completed, created_at, updated_at)
                VALUES (-1, 'invalid', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasStackTraceContaining("FOREIGN KEY constraint failed");
    }
}

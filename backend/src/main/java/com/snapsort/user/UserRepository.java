package com.snapsort.user;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    public record User(long id, String displayName, String email) {
    }

    private final JdbcClient jdbc;

    public UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean exists(long id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM users WHERE id = :id)")
                .param("id", id).query(Boolean.class).single();
    }

    public List<User> list() {
        return jdbc.sql("SELECT id, display_name, email FROM users ORDER BY id").query(User.class).list();
    }
}

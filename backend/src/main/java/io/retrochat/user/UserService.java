package io.retrochat.user;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class UserService {
  private final JdbcClient jdbc;

  public UserService(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public void create(UUID id, String nickname, OffsetDateTime now) {
    jdbc.sql(
            """
            INSERT INTO users (id, nickname, created_at, last_seen_at)
            VALUES (:id, :nickname, :now, :now)
            """)
        .param("id", id)
        .param("nickname", nickname)
        .param("now", now)
        .update();
  }

  public String nickname(UUID id) {
    return jdbc.sql("SELECT nickname FROM users WHERE id = :id")
        .param("id", id)
        .query(String.class)
        .single();
  }

  public void recordLastSeen(UUID id, OffsetDateTime now) {
    jdbc.sql("UPDATE users SET last_seen_at = greatest(last_seen_at, :now) WHERE id = :id")
        .param("id", id)
        .param("now", now)
        .update();
  }
}

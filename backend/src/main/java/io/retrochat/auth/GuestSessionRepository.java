package io.retrochat.auth;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class GuestSessionRepository {
  private static final String ACTIVE_PROFILES =
      """
      SELECT s.user_id, u.nickname, u.last_seen_at, s.expires_at
      FROM guest_sessions s JOIN users u ON u.id = s.user_id
      WHERE s.revoked_at IS NULL AND s.expires_at > :now
      """;
  private static final RowMapper<GuestProfile> PROFILE_ROW =
      (row, index) ->
          new GuestProfile(
              row.getObject("user_id", UUID.class),
              row.getString("nickname"),
              row.getObject("last_seen_at", OffsetDateTime.class).toInstant(),
              row.getObject("expires_at", OffsetDateTime.class).toInstant());

  private final JdbcClient jdbc;

  GuestSessionRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  boolean claim(
      String nicknameKey, byte[] hash, UUID userId, OffsetDateTime now, OffsetDateTime expiresAt) {
    return jdbc.sql(
                """
            INSERT INTO guest_sessions (nickname_key, token_hash, user_id, created_at, expires_at)
            VALUES (:nickname, :hash, :user, :now, :expires)
            ON CONFLICT (nickname_key) DO UPDATE SET
                token_hash = excluded.token_hash,
                user_id = excluded.user_id,
                created_at = excluded.created_at,
                expires_at = excluded.expires_at,
                revoked_at = NULL
            WHERE guest_sessions.revoked_at IS NOT NULL OR guest_sessions.expires_at <= :now
            """)
            .param("nickname", nicknameKey)
            .param("hash", hash)
            .param("user", userId)
            .param("now", now)
            .param("expires", expiresAt)
            .update()
        == 1;
  }

  Optional<GuestSession> findActive(byte[] hash, OffsetDateTime now) {
    return jdbc.sql(
            """
            SELECT user_id, expires_at FROM guest_sessions
            WHERE token_hash = :hash AND revoked_at IS NULL AND expires_at > :now
            """)
        .param("hash", hash)
        .param("now", now)
        .query(
            (row, index) ->
                new GuestSession(
                    row.getObject("user_id", UUID.class),
                    row.getObject("expires_at", OffsetDateTime.class).toInstant()))
        .optional();
  }

  boolean revoke(UUID userId, OffsetDateTime now) {
    return jdbc.sql(
                """
            UPDATE guest_sessions SET revoked_at = greatest(created_at, :now)
            WHERE user_id = :user AND revoked_at IS NULL AND expires_at > :now
            """)
            .param("user", userId)
            .param("now", now)
            .update()
        == 1;
  }

  boolean lockActive(UUID userId, OffsetDateTime now) {
    return jdbc.sql(
            """
            SELECT user_id FROM guest_sessions
            WHERE user_id = :user AND revoked_at IS NULL AND expires_at > :now
            FOR SHARE
            """)
        .param("user", userId)
        .param("now", now)
        .query(UUID.class)
        .optional()
        .isPresent();
  }

  boolean isActive(UUID userId, OffsetDateTime now) {
    return jdbc.sql(
            """
            SELECT EXISTS (
              SELECT 1 FROM guest_sessions
              WHERE user_id = :user AND revoked_at IS NULL AND expires_at > :now
            )
            """)
        .param("user", userId)
        .param("now", now)
        .query(Boolean.class)
        .single();
  }

  Optional<GuestProfile> activeProfile(UUID userId, OffsetDateTime now) {
    return jdbc.sql(ACTIVE_PROFILES + "AND s.user_id = :userId")
        .param("now", now)
        .param("userId", userId)
        .query(PROFILE_ROW)
        .optional();
  }

  List<GuestProfile> activeProfilesAfter(UUID cursor, OffsetDateTime now, int limit) {
    String after = cursor == null ? "" : "AND s.user_id > :cursor ";
    var statement =
        jdbc.sql(ACTIVE_PROFILES + after + "ORDER BY s.user_id LIMIT :limit")
            .param("now", now)
            .param("limit", limit);
    if (cursor != null) {
      statement.param("cursor", cursor);
    }
    return statement.query(PROFILE_ROW).list();
  }
}

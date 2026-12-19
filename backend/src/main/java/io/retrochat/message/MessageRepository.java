package io.retrochat.message;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class MessageRepository {
  private static final String MESSAGE_SELECT =
      """
      SELECT m.id, m.sender_id, u.nickname, m.content, m.created_at, r.name AS room_name,
             m.conversation_id
      FROM messages m
      JOIN users u ON u.id = m.sender_id
      LEFT JOIN rooms r ON r.id = m.room_id
      """;
  private static final RowMapper<MessageService.MessageView> MESSAGE_ROW =
      (row, index) ->
          new MessageService.MessageView(
              Long.toString(row.getLong("id")),
              new MessageService.SenderView(
                  row.getObject("sender_id", UUID.class), row.getString("nickname")),
              row.getString("content"),
              row.getObject("created_at", OffsetDateTime.class).toInstant(),
              row.getString("room_name"),
              row.getObject("conversation_id", UUID.class));

  private final JdbcClient jdbc;

  MessageRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  boolean insert(
      Destination destination, UUID targetId, UUID senderId, UUID clientMessageId, String content) {
    return jdbc.sql(
                """
            INSERT INTO messages (%s, sender_id, client_message_id, content)
            VALUES (:targetId, :senderId, :clientMessageId, :content)
            ON CONFLICT (sender_id, client_message_id) DO NOTHING
            """
                    .formatted(destination.column))
            .param("targetId", targetId)
            .param("senderId", senderId)
            .param("clientMessageId", clientMessageId)
            .param("content", content)
            .update()
        == 1;
  }

  Optional<MessageService.MessageView> findByClientId(UUID senderId, UUID clientMessageId) {
    return jdbc.sql(
            MESSAGE_SELECT
                + "WHERE m.sender_id = :senderId AND m.client_message_id = :clientMessageId")
        .param("senderId", senderId)
        .param("clientMessageId", clientMessageId)
        .query(MESSAGE_ROW)
        .optional();
  }

  List<MessageService.MessageView> history(
      Destination destination, UUID targetId, long cursor, boolean after, int limit) {
    String range = after ? "m.id > :cursor ORDER BY m.id ASC" : "m.id < :cursor ORDER BY m.id DESC";
    return jdbc.sql(
            MESSAGE_SELECT
                + "WHERE m."
                + destination.column
                + " = :targetId AND "
                + range
                + " LIMIT :limit")
        .param("targetId", targetId)
        .param("cursor", cursor)
        .param("limit", limit)
        .query(MESSAGE_ROW)
        .list();
  }

  List<MessageService.MessageView> latest(Destination destination, UUID targetId, int limit) {
    return jdbc.sql(
            MESSAGE_SELECT
                + "WHERE m."
                + destination.column
                + " = :targetId ORDER BY m.id DESC LIMIT :limit")
        .param("targetId", targetId)
        .param("limit", limit)
        .query(MESSAGE_ROW)
        .list();
  }

  enum Destination {
    ROOM("room_id"),
    CONVERSATION("conversation_id");

    private final String column;

    Destination(String column) {
      this.column = column;
    }
  }
}

package io.retrochat.conversation;

import io.retrochat.message.MessageService.MessageView;
import io.retrochat.message.MessageService.SenderView;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ConversationRepository {
  private static final String PAIR =
      """
      participant_low_id = LEAST(CAST(:first AS uuid), CAST(:second AS uuid))
      AND participant_high_id = GREATEST(CAST(:first AS uuid), CAST(:second AS uuid))
      """;
  private static final String READ_ACCESS =
      """
      FROM conversation_members cm
      JOIN conversations c ON c.id = cm.conversation_id
      JOIN users peer ON peer.id = CASE
          WHEN cm.user_id = c.participant_low_id THEN c.participant_high_id
          ELSE c.participant_low_id END
      """;
  private static final String MEMBER =
      "WHERE cm.user_id = :userId AND cm.user_id IN (c.participant_low_id, c.participant_high_id)";
  private static final String SUMMARY =
      """
      SELECT c.id, c.created_at, peer.id AS peer_id, peer.nickname AS peer_nickname,
             cm.last_read_message_id, last_message.id AS last_id,
             last_message.sender_id AS last_sender_id, last_message.nickname AS last_sender_nickname,
             last_message.content AS last_content, last_message.created_at AS last_created_at,
             (SELECT count(*) FROM messages unread
              WHERE unread.conversation_id = c.id AND unread.sender_id = peer.id
                AND unread.id > coalesce(cm.last_read_message_id, 0)) AS unread_count
      """
          + READ_ACCESS
          + """
            LEFT JOIN LATERAL (
              SELECT m.id, m.sender_id, u.nickname, m.content, m.created_at
              FROM messages m JOIN users u ON u.id = m.sender_id
              WHERE m.conversation_id = c.id
              ORDER BY m.id DESC
              LIMIT 1
            ) last_message ON true
            """;

  private static final RowMapper<ConversationService.ConversationView> SUMMARY_ROW =
      (row, index) -> {
        UUID id = row.getObject("id", UUID.class);
        Long lastId = row.getObject("last_id", Long.class);
        Long lastReadId = row.getObject("last_read_message_id", Long.class);
        MessageView lastMessage =
            lastId == null
                ? null
                : new MessageView(
                    lastId.toString(),
                    new SenderView(
                        row.getObject("last_sender_id", UUID.class),
                        row.getString("last_sender_nickname")),
                    row.getString("last_content"),
                    row.getObject("last_created_at", OffsetDateTime.class).toInstant(),
                    null,
                    id);
        return new ConversationService.ConversationView(
            id,
            new ConversationService.Peer(
                row.getObject("peer_id", UUID.class), row.getString("peer_nickname")),
            row.getObject("created_at", OffsetDateTime.class).toInstant(),
            lastMessage,
            lastReadId == null ? null : lastReadId.toString(),
            row.getLong("unread_count"));
      };

  private final JdbcClient jdbc;

  ConversationRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  Optional<UUID> findPair(UUID first, UUID second) {
    return jdbc.sql("SELECT id FROM conversations WHERE " + PAIR)
        .param("first", first)
        .param("second", second)
        .query(UUID.class)
        .optional();
  }

  boolean insert(UUID id, UUID first, UUID second) {
    return jdbc.sql(
                """
            INSERT INTO conversations (id, participant_low_id, participant_high_id)
            VALUES (:id, LEAST(CAST(:first AS uuid), CAST(:second AS uuid)),
                         GREATEST(CAST(:first AS uuid), CAST(:second AS uuid)))
            ON CONFLICT (participant_low_id, participant_high_id) DO NOTHING
            """)
            .param("id", id)
            .param("first", first)
            .param("second", second)
            .update()
        == 1;
  }

  void insertMembers(UUID id, UUID first, UUID second) {
    jdbc.sql(
            """
            INSERT INTO conversation_members (conversation_id, user_id)
            VALUES (:id, :first), (:id, :second)
            """)
        .param("id", id)
        .param("first", first)
        .param("second", second)
        .update();
  }

  Optional<ConversationService.Access> access(UUID id, UUID userId, boolean lock) {
    String lockClause = lock ? " FOR NO KEY UPDATE OF c, cm" : "";
    return jdbc.sql(
            "SELECT peer.id AS peer_id, cm.last_read_message_id "
                + READ_ACCESS
                + MEMBER
                + " AND cm.conversation_id = :id"
                + lockClause)
        .param("id", id)
        .param("userId", userId)
        .query(
            (row, index) ->
                new ConversationService.Access(
                    row.getObject("peer_id", UUID.class),
                    row.getObject("last_read_message_id", Long.class)))
        .optional();
  }

  ConversationService.ConversationView summary(UUID id, UUID userId) {
    return jdbc.sql(SUMMARY + MEMBER + " AND cm.conversation_id = :id")
        .param("id", id)
        .param("userId", userId)
        .query(SUMMARY_ROW)
        .single();
  }

  List<ConversationService.ConversationView> list(UUID userId, UUID cursor, int limit) {
    String after = cursor == null ? "" : " AND cm.conversation_id > :cursor";
    var statement =
        jdbc.sql(SUMMARY + MEMBER + after + " ORDER BY cm.conversation_id LIMIT :limit")
            .param("userId", userId)
            .param("limit", limit);
    if (cursor != null) {
      statement.param("cursor", cursor);
    }
    return statement.query(SUMMARY_ROW).list();
  }

  Optional<Long> advanceRead(UUID id, UUID userId, long throughMessage) {
    return jdbc.sql(
            """
            UPDATE conversation_members cm
            SET last_read_message_id = greatest(coalesce(cm.last_read_message_id, 0), :messageId)
            WHERE cm.conversation_id = :id AND cm.user_id = :userId
              AND EXISTS (SELECT 1 FROM messages m WHERE m.conversation_id = :id AND m.id = :messageId)
            RETURNING last_read_message_id
            """)
        .param("id", id)
        .param("userId", userId)
        .param("messageId", throughMessage)
        .query(Long.class)
        .optional();
  }

  long unread(UUID id, UUID peerId, long lastReadId) {
    return jdbc.sql(
            """
            SELECT count(*) FROM messages
            WHERE conversation_id = :id AND sender_id = :peerId AND id > :lastReadId
            """)
        .param("id", id)
        .param("peerId", peerId)
        .param("lastReadId", lastReadId)
        .query(Long.class)
        .single();
  }
}

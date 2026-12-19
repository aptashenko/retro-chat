package io.retrochat.message;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.retrochat.auth.GuestSession;
import io.retrochat.auth.GuestSessionService;
import io.retrochat.common.ApiProblem;
import io.retrochat.conversation.ConversationService;
import io.retrochat.message.MessageRepository.Destination;
import io.retrochat.room.RoomService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MessageService {
  private static final int PAGE_SIZE = 50;
  private static final int MAX_CONTENT_LENGTH = 1000;

  private final MessageRepository messages;
  private final RoomService rooms;
  private final GuestSessionService sessions;
  private final ConversationService conversations;

  MessageService(
      MessageRepository messages,
      RoomService rooms,
      GuestSessionService sessions,
      ConversationService conversations) {
    this.messages = messages;
    this.rooms = rooms;
    this.sessions = sessions;
    this.conversations = conversations;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public SavedMessage saveRoomMessage(
      GuestSession sender, String roomName, UUID clientMessageId, String content) {
    validate(clientMessageId, content);

    // Allocate IDs under the room lock so cursor order follows commit order in this room.
    UUID roomId = rooms.lockForMessageWrite(roomName);
    sessions.requireActiveForWrite(sender);
    var saved = save(Destination.ROOM, roomId, sender.userId(), clientMessageId, content);
    requireMatchingMessage(roomName.equals(saved.message().roomName()), content, saved.message());
    return saved;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public SavedPrivateMessage savePrivateMessage(
      GuestSession sender, UUID conversationId, UUID clientMessageId, String content) {
    validate(clientMessageId, content);
    UUID peerId = conversations.lockForMessageWrite(conversationId, sender.userId());
    sessions.requireActiveForWrite(sender);

    var previous = messages.findByClientId(sender.userId(), clientMessageId);
    if (previous.isPresent()) {
      var message = previous.get();
      requireMatchingMessage(conversationId.equals(message.conversationId()), content, message);
      return new SavedPrivateMessage(message, false, peerId);
    }

    sessions.requireActivePeerForWrite(peerId);
    var saved =
        save(Destination.CONVERSATION, conversationId, sender.userId(), clientMessageId, content);
    requireMatchingMessage(
        conversationId.equals(saved.message().conversationId()), content, saved.message());
    return new SavedPrivateMessage(saved.message(), saved.created(), peerId);
  }

  private SavedMessage save(
      Destination destination, UUID targetId, UUID senderId, UUID clientMessageId, String content) {
    boolean created = messages.insert(destination, targetId, senderId, clientMessageId, content);
    // A separate statement can see the committed row that won a concurrent insert.
    var message = messages.findByClientId(senderId, clientMessageId).orElseThrow();
    return new SavedMessage(message, created);
  }

  private static void requireMatchingMessage(
      boolean sameDestination, String content, MessageView message) {
    if (!sameDestination || !content.equals(message.content())) {
      throw new ApiProblem(
          HttpStatus.CONFLICT, "MESSAGE_ID_CONFLICT", "The message UUID is already in use.");
    }
  }

  @Transactional(readOnly = true)
  public HistoryPage history(String roomName, String before, String after) {
    validateCursorDirection(before, after);
    return history(Destination.ROOM, rooms.requireId(roomName), before, after);
  }

  @Transactional(readOnly = true)
  public HistoryPage conversationHistory(
      UUID userId, UUID conversationId, String before, String after) {
    conversations.requireMember(conversationId, userId);
    validateCursorDirection(before, after);
    return history(Destination.CONVERSATION, conversationId, before, after);
  }

  private static void validateCursorDirection(String before, String after) {
    if (before != null && after != null) {
      throw new ApiProblem(
          HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "Specify either before or after.");
    }
  }

  private HistoryPage history(Destination destination, UUID targetId, String before, String after) {
    boolean forward = after != null;
    String cursor = forward ? after : before;
    List<MessageView> matches =
        cursor == null
            ? messages.latest(destination, targetId, PAGE_SIZE + 1)
            : messages.history(
                destination,
                targetId,
                MessageId.parse(cursor, "INVALID_CURSOR"),
                forward,
                PAGE_SIZE + 1);
    boolean hasMore = matches.size() > PAGE_SIZE;
    List<MessageView> page = List.copyOf(matches.subList(0, Math.min(matches.size(), PAGE_SIZE)));
    return new HistoryPage(forward ? page : page.reversed(), hasMore);
  }

  private static void validate(UUID clientMessageId, String content) {
    if (clientMessageId == null) {
      throw new ApiProblem(
          HttpStatus.BAD_REQUEST, "INVALID_CLIENT_MESSAGE_ID", "A message UUID is required.");
    }
    validateContent(content);
  }

  private static void validateContent(String content) {
    if (content == null
        || content.length() > 2 * MAX_CONTENT_LENGTH
        || content.codePointCount(0, content.length()) > MAX_CONTENT_LENGTH
        || content.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
        || content.codePoints().anyMatch(c -> c == 0 || (c >= 0xD800 && c <= 0xDFFF))) {
      throw new ApiProblem(
          HttpStatus.BAD_REQUEST, "INVALID_MESSAGE_CONTENT", "Use 1 to 1000 characters of text.");
    }
  }

  public record SavedMessage(MessageView message, boolean created) {}

  public record SavedPrivateMessage(MessageView message, boolean created, UUID peerId) {}

  public record HistoryPage(List<MessageView> items, boolean hasMore) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record MessageView(
      String id,
      SenderView sender,
      String content,
      Instant createdAt,
      String roomName,
      UUID conversationId) {}

  public record SenderView(UUID id, String nickname) {}
}

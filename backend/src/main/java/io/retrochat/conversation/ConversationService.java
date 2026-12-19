package io.retrochat.conversation;

import io.retrochat.auth.GuestSession;
import io.retrochat.auth.GuestSessionService;
import io.retrochat.common.ApiProblem;
import io.retrochat.common.UuidCursor;
import io.retrochat.message.MessageId;
import io.retrochat.message.MessageService.MessageView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConversationService {
  private static final int PAGE_SIZE = 50;

  private final ConversationRepository conversations;
  private final GuestSessionService sessions;
  private final ApplicationEventPublisher events;

  ConversationService(
      ConversationRepository conversations,
      GuestSessionService sessions,
      ApplicationEventPublisher events) {
    this.conversations = conversations;
    this.sessions = sessions;
    this.events = events;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public OpenedConversation open(GuestSession actor, UUID peerId) {
    UUID userId = actor.userId();
    if (peerId == null || userId.equals(peerId)) {
      throw new ApiProblem(
          HttpStatus.BAD_REQUEST, "INVALID_PEER", "Choose another guest for the conversation.");
    }
    sessions.requireActiveForWrite(actor);
    var existing = conversations.findPair(userId, peerId);
    if (existing.isPresent()) {
      return new OpenedConversation(conversations.summary(existing.get(), userId), false);
    }
    sessions.requireActivePeerForWrite(peerId);
    UUID id = UUID.randomUUID();
    if (conversations.insert(id, userId, peerId)) {
      conversations.insertMembers(id, userId, peerId);
      return new OpenedConversation(conversations.summary(id, userId), true);
    }
    // READ COMMITTED gives this lookup a fresh snapshot after a concurrent insert wins.
    UUID winner = conversations.findPair(userId, peerId).orElseThrow();
    return new OpenedConversation(conversations.summary(winner, userId), false);
  }

  public ConversationPage list(UUID userId, String cursor) {
    var matches =
        conversations.list(
            userId, UuidCursor.decode(cursor, "Invalid conversation cursor."), PAGE_SIZE + 1);
    var page = List.copyOf(matches.subList(0, Math.min(matches.size(), PAGE_SIZE)));
    String next = matches.size() > PAGE_SIZE ? UuidCursor.encode(page.getLast().id()) : null;
    return new ConversationPage(page, next);
  }

  public void requireMember(UUID id, UUID userId) {
    access(id, userId, false);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public UUID lockForMessageWrite(UUID id, UUID userId) {
    return access(id, userId, true).peerId();
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public ReadState markRead(GuestSession actor, UUID id, String throughMessageId) {
    UUID userId = actor.userId();
    var access = access(id, userId, true);
    sessions.requireActiveForWrite(actor);
    long through = MessageId.parse(throughMessageId, "INVALID_MESSAGE_ID");
    long lastRead =
        conversations
            .advanceRead(id, userId, through)
            .orElseThrow(
                () ->
                    new ApiProblem(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_MESSAGE_ID",
                        "Choose a message from this conversation."));
    var state =
        new ReadState(Long.toString(lastRead), conversations.unread(id, access.peerId(), lastRead));
    if (access.lastReadMessageId() == null || lastRead > access.lastReadMessageId()) {
      events.publishEvent(new ReadChanged(userId, id, state));
    }
    return state;
  }

  private Access access(UUID id, UUID userId, boolean lock) {
    return conversations
        .access(id, userId, lock)
        .orElseThrow(
            () ->
                new ApiProblem(
                    HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Conversation not found."));
  }

  record Access(UUID peerId, Long lastReadMessageId) {}

  public record Peer(UUID id, String nickname) {}

  public record ConversationView(
      UUID id,
      Peer peer,
      Instant createdAt,
      MessageView lastMessage,
      String lastReadMessageId,
      long unreadCount) {}

  public record ConversationPage(List<ConversationView> items, String nextCursor) {}

  public record OpenedConversation(ConversationView conversation, boolean created) {}

  public record ReadState(String lastReadMessageId, long unreadCount) {}

  public record ReadChanged(UUID userId, UUID conversationId, ReadState state) {}
}

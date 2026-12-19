package io.retrochat.chat;

import io.retrochat.conversation.ConversationService.ReadChanged;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class ConversationEvents {
  private static final Logger LOG = LoggerFactory.getLogger(ConversationEvents.class);

  private final SimpMessagingTemplate broker;

  ConversationEvents(SimpMessagingTemplate broker) {
    this.broker = broker;
  }

  @TransactionalEventListener
  void onReadChanged(ReadChanged change) {
    send(
        change.userId(),
        new ChatController.ChatEvent(
            "conversation.read",
            Map.of(
                "conversationId", change.conversationId(),
                "lastReadMessageId", change.state().lastReadMessageId(),
                "unreadCount", change.state().unreadCount())));
  }

  void send(UUID userId, ChatController.ChatEvent event) {
    try {
      broker.convertAndSendToUser(userId.toString(), "/queue/events", event);
    } catch (MessagingException exception) {
      LOG.warn("Could not deliver a private chat event");
    }
  }
}

package io.retrochat.presence;

import io.retrochat.auth.GuestSessionCreated;
import io.retrochat.user.UserService;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class PresencePublisher {
  private static final Logger LOG = LoggerFactory.getLogger(PresencePublisher.class);
  private final PresenceRegistry presence;
  private final SimpMessagingTemplate broker;
  private final SimpUserRegistry subscribers;
  private final UserService users;

  PresencePublisher(
      PresenceRegistry presence,
      SimpMessagingTemplate broker,
      SimpUserRegistry subscribers,
      UserService users) {
    this.presence = presence;
    this.broker = broker;
    this.subscribers = subscribers;
    this.users = users;
  }

  @TransactionalEventListener
  void onGuestCreated(GuestSessionCreated event) {
    presence.opened(event.guest());
  }

  @Scheduled(fixedDelay = 200)
  void publishChanges() {
    for (var change : presence.drainChanges()) {
      switch (change) {
        case PresenceRegistry.RoomNotification room -> publishRoomChange(room);
        case PresenceRegistry.GuestNotification guest -> publishGuestChange(guest);
      }
    }
  }

  private void publishRoomChange(PresenceRegistry.RoomNotification change) {
    try {
      broker.convertAndSend(
          "/topic/rooms/" + change.data().roomName(), new Event(change.type(), change.data()));
    } catch (MessagingException exception) {
      LOG.warn("Could not publish room membership change at revision {}", change.data().revision());
    }
  }

  private void publishGuestChange(PresenceRegistry.GuestNotification change) {
    var data = change.data();
    if (change.updateLastSeen()) {
      try {
        users.recordLastSeen(data.user().id(), data.at().atOffset(ZoneOffset.UTC));
      } catch (DataAccessException exception) {
        LOG.warn("Could not update last seen at presence revision {}", data.revision());
      }
    }
    var event = new Event("presence.changed", data);
    for (var subscriber : subscribers.getUsers()) {
      try {
        broker.convertAndSendToUser(subscriber.getName(), "/queue/events", event);
      } catch (MessagingException exception) {
        LOG.warn("Could not deliver guest presence change at revision {}", data.revision());
      }
    }
  }

  record Event(String type, Object data) {}
}

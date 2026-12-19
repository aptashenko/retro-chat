package io.retrochat.chat;

import io.retrochat.auth.GuestProfile;
import io.retrochat.auth.GuestSession;
import io.retrochat.auth.GuestSessionCreated;
import io.retrochat.auth.GuestSessionRevoked;
import io.retrochat.auth.GuestSessionService;
import io.retrochat.common.ApiProblem;
import io.retrochat.presence.PresenceRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

@Component
class ChatConnections {
  private static final Logger LOG = LoggerFactory.getLogger(ChatConnections.class);
  private static final int MAX_CONNECTIONS_PER_GUEST = 5;
  private static final int MAX_SUBSCRIPTIONS = 5;
  private static final int MAX_SENDS = 10;
  private static final int PROFILE_PAGE_SIZE = 100;
  private static final Duration RECONNECT_GRACE = Duration.ofSeconds(30);

  private final Clock clock;
  private final GuestSessionService sessions;
  private final PresenceRegistry presence;
  private final Map<String, Connection> connections = new HashMap<>();
  private final Map<UUID, OfflineSession> offlineSessions = new HashMap<>();
  private final Map<UUID, SendWindow> sendWindows = new HashMap<>();
  private boolean restoredOfflineSessions;

  ChatConnections(Clock clock, GuestSessionService sessions, PresenceRegistry presence) {
    this.clock = clock;
    this.sessions = sessions;
    this.presence = presence;
  }

  synchronized boolean register(WebSocketSession socket, GuestSession guest) {
    Instant now = clock.instant();
    if (!canConnect(guest, now)) {
      return false;
    }
    long count =
        connections.values().stream()
            .filter(connection -> connection.guest.userId().equals(guest.userId()))
            .count();
    if (count >= MAX_CONNECTIONS_PER_GUEST) {
      return false;
    }
    connections.put(socket.getId(), new Connection(socket, guest));
    return true;
  }

  synchronized void remove(String sessionId) {
    Connection connection = connections.remove(sessionId);
    if (connection != null) {
      presence.disconnected(sessionId, true);
      if (connection.connected && !hasConnectedGuest(connection.guest.userId())) {
        scheduleOffline(connection.guest, clock.instant());
      }
    }
  }

  @TransactionalEventListener
  synchronized void onGuestCreated(GuestSessionCreated event) {
    scheduleOffline(event.guest(), clock.instant());
  }

  @EventListener
  void onConnected(SessionConnectedEvent event) {
    String sessionId = SimpMessageHeaderAccessor.getSessionId(event.getMessage().getHeaders());
    GuestSession guest;
    synchronized (this) {
      Connection connection = activeConnection(sessionId, clock.instant());
      if (connection == null) {
        return;
      }
      guest = connection.guest;
    }
    sessions
        .activeProfile(guest)
        .ifPresent(
            profile -> {
              synchronized (this) {
                Connection connection = activeConnection(sessionId, clock.instant());
                if (connection != null && !connection.connected) {
                  connection.connected = true;
                  offlineSessions.remove(guest.userId());
                  presence.connected(sessionId, profile);
                }
              }
            });
  }

  @EventListener
  void onDisconnected(SessionDisconnectEvent event) {
    remove(event.getSessionId());
  }

  synchronized boolean isActive(String sessionId) {
    return activeConnection(sessionId, clock.instant()) != null;
  }

  synchronized boolean subscribe(String sessionId, String subscriptionId, String destination) {
    Connection connection = activeConnection(sessionId, clock.instant());
    if (connection == null
        || subscriptionId == null
        || subscriptionId.isBlank()
        || subscriptionId.length() > 64
        || connection.subscriptions.size() >= MAX_SUBSCRIPTIONS
        || connection.subscriptions.containsKey(subscriptionId)
        || connection.subscriptions.containsValue(destination)) {
      return false;
    }
    connection.subscriptions.put(subscriptionId, destination);
    return true;
  }

  synchronized void unsubscribe(String sessionId, String subscriptionId) {
    Connection connection = connections.get(sessionId);
    if (connection != null) {
      connection.subscriptions.remove(subscriptionId);
    }
  }

  synchronized void selectRoom(String sessionId, String room) {
    if (!presence.selectRoom(sessionId, room)) {
      throw new ApiProblem(
          HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "A guest session is required.");
    }
  }

  synchronized GuestSession authorizeRoomSend(String sessionId, String room) {
    Instant now = clock.instant();
    Connection connection = requireActive(sessionId, now);
    if (!room.equals(presence.selectedRoom(sessionId))) {
      throw new ApiProblem(
          HttpStatus.CONFLICT, "ROOM_NOT_SELECTED", "Select this room before sending a message.");
    }

    consumeSend(connection.guest.userId(), now);
    return connection.guest;
  }

  synchronized GuestSession authorizePrivateSend(String sessionId) {
    Instant now = clock.instant();
    GuestSession guest = requireActive(sessionId, now).guest;
    consumeSend(guest.userId(), now);
    return guest;
  }

  private void consumeSend(UUID userId, Instant now) {
    SendWindow window = sendWindows.get(userId);
    if (window == null || !now.isBefore(window.endsAt())) {
      sendWindows.put(userId, new SendWindow(now.plusSeconds(10), 1));
    } else {
      if (window.attempts() >= MAX_SENDS) {
        throw new ApiProblem(
            HttpStatus.TOO_MANY_REQUESTS, "MESSAGE_RATE_LIMIT", "Try sending again later.");
      }
      sendWindows.put(userId, new SendWindow(window.endsAt(), window.attempts() + 1));
    }
  }

  @TransactionalEventListener
  void closeRevokedSessions(GuestSessionRevoked event) {
    closeMatching(connection -> connection.guest.userId().equals(event.guest().id()), event);
  }

  @Scheduled(initialDelay = 10_000, fixedDelay = 10_000)
  void closeExpiredSessions() {
    Instant now = clock.instant();
    closeMatching(connection -> !now.isBefore(connection.guest.expiresAt()), null);
    restoreOfflineSessions();
    List<OfflineSession> due;
    synchronized (this) {
      sendWindows.values().removeIf(window -> !now.isBefore(window.endsAt()));
      due =
          offlineSessions.values().stream()
              .filter(session -> !now.isBefore(session.deadline()))
              .toList();
    }
    for (OfflineSession session : due) {
      try {
        sessions.revoke(session.guest());
        synchronized (this) {
          offlineSessions.remove(session.guest().userId(), session);
        }
      } catch (DataAccessException exception) {
        LOG.warn("Could not revoke an offline guest session", exception);
      }
    }
  }

  private void restoreOfflineSessions() {
    if (restoredOfflineSessions) {
      return;
    }
    UUID cursor = null;
    Instant now = clock.instant();
    List<GuestProfile> page;
    do {
      page = sessions.activeProfilesAfter(cursor, PROFILE_PAGE_SIZE);
      synchronized (this) {
        for (GuestProfile guest : page) {
          scheduleOffline(guest, now);
        }
      }
      if (!page.isEmpty()) {
        cursor = page.getLast().id();
      }
    } while (page.size() == PROFILE_PAGE_SIZE);
    restoredOfflineSessions = true;
  }

  private void scheduleOffline(GuestProfile profile, Instant now) {
    if (!hasConnectedGuest(profile.id())) {
      scheduleOffline(new GuestSession(profile.id(), profile.expiresAt()), now);
    }
  }

  private void scheduleOffline(GuestSession guest, Instant now) {
    offlineSessions.putIfAbsent(
        guest.userId(), new OfflineSession(guest, now.plus(RECONNECT_GRACE)));
  }

  private boolean hasConnectedGuest(UUID userId) {
    return connections.values().stream()
        .anyMatch(connection -> connection.connected && connection.guest.userId().equals(userId));
  }

  private void closeMatching(Predicate<Connection> predicate, GuestSessionRevoked revocation) {
    List<WebSocketSession> closing = new ArrayList<>();
    synchronized (this) {
      connections
          .values()
          .removeIf(
              connection -> {
                if (!predicate.test(connection)) {
                  return false;
                }
                closing.add(connection.socket);
                presence.disconnected(connection.socket.getId(), revocation == null);
                return true;
              });
      if (revocation != null) {
        offlineSessions.remove(revocation.guest().id());
        presence.revoked(revocation.guest());
      }
    }
    for (WebSocketSession socket : closing) {
      try {
        socket.close(CloseStatus.POLICY_VIOLATION.withReason("Guest session ended"));
      } catch (IOException exception) {
        LOG.warn("Could not close WebSocket session {}", socket.getId(), exception);
      }
    }
  }

  private Connection requireActive(String sessionId, Instant now) {
    Connection connection = activeConnection(sessionId, now);
    if (connection == null) {
      throw new ApiProblem(
          HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "A guest session is required.");
    }
    return connection;
  }

  private Connection activeConnection(String sessionId, Instant now) {
    Connection connection = connections.get(sessionId);
    return connection != null && canConnect(connection.guest, now) ? connection : null;
  }

  private boolean canConnect(GuestSession guest, Instant now) {
    OfflineSession offline = offlineSessions.get(guest.userId());
    return now.isBefore(guest.expiresAt()) && (offline == null || now.isBefore(offline.deadline()));
  }

  private static final class Connection {
    private final WebSocketSession socket;
    private final GuestSession guest;
    private final Map<String, String> subscriptions = new HashMap<>();
    private boolean connected;

    private Connection(WebSocketSession socket, GuestSession guest) {
      this.socket = socket;
      this.guest = guest;
    }
  }

  private record SendWindow(Instant endsAt, int attempts) {}

  private record OfflineSession(GuestSession guest, Instant deadline) {}
}

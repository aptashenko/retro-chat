package io.retrochat.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.retrochat.auth.GuestProfile;
import io.retrochat.auth.GuestSession;
import io.retrochat.auth.GuestSessionCreated;
import io.retrochat.auth.GuestSessionService;
import io.retrochat.presence.PresenceRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.messaging.SessionConnectedEvent;

class ChatConnectionsTest {
  private static final Instant START = Instant.parse("2026-12-19T10:00:00Z");
  private final Clock clock = mock(Clock.class);
  private final GuestSessionService sessions = mock(GuestSessionService.class);
  private final GuestSession guest = new GuestSession(UUID.randomUUID(), START.plusSeconds(3600));
  private final GuestProfile profile =
      new GuestProfile(guest.userId(), "Guest", START, guest.expiresAt());
  private final ChatConnections connections =
      new ChatConnections(clock, sessions, new PresenceRegistry(clock));

  @BeforeEach
  void setUp() {
    at(0);
    when(sessions.activeProfile(guest)).thenReturn(Optional.of(profile));
  }

  @Test
  void revokesOnlyAfterTheLastTabDisconnectsAndTheGracePeriodEnds() {
    connections.onGuestCreated(new GuestSessionCreated(profile));
    connect("first");
    connect("second");
    connections.remove("first");

    at(60);
    connections.closeExpiredSessions();
    verify(sessions, never()).revoke(guest);

    connections.remove("second");
    at(89);
    connections.closeExpiredSessions();
    verify(sessions, never()).revoke(guest);

    at(90);
    assertThat(connections.register(socket("late"), guest)).isFalse();
    connections.closeExpiredSessions();
    connections.closeExpiredSessions();
    verify(sessions).revoke(guest);
  }

  @Test
  void reconnectingDuringGraceKeepsTheSessionAndStartsNewGraceOnTheNextDisconnect() {
    connect("first");
    connections.remove("first");
    at(29);
    connect("second");
    at(31);
    connections.closeExpiredSessions();
    verify(sessions, never()).revoke(guest);

    connections.remove("second");
    at(60);
    connections.closeExpiredSessions();
    verify(sessions, never()).revoke(guest);

    at(61);
    connections.closeExpiredSessions();
    verify(sessions).revoke(guest);
  }

  @Test
  void revokesASessionThatNeverReestablishesStompAfterStartup() {
    when(sessions.activeProfilesAfter(null, 100)).thenReturn(List.of(profile));
    connections.closeExpiredSessions();
    at(15);
    assertThat(connections.register(socket("without-stomp"), guest)).isTrue();

    at(30);
    assertThat(connections.isActive("without-stomp")).isFalse();
    connections.closeExpiredSessions();
    verify(sessions).revoke(guest);
  }

  private void connect(String sessionId) {
    assertThat(connections.register(socket(sessionId), guest)).isTrue();
    var headers = SimpMessageHeaderAccessor.create(SimpMessageType.CONNECT_ACK);
    headers.setSessionId(sessionId);
    connections.onConnected(
        new SessionConnectedEvent(
            this, MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders())));
  }

  private WebSocketSession socket(String sessionId) {
    var socket = mock(WebSocketSession.class);
    when(socket.getId()).thenReturn(sessionId);
    return socket;
  }

  private void at(long seconds) {
    when(clock.instant()).thenReturn(START.plusSeconds(seconds));
  }
}

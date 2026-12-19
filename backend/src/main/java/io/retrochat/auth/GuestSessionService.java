package io.retrochat.auth;

import io.retrochat.common.ApiProblem;
import io.retrochat.user.UserService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GuestSessionService {
  static final Duration LIFETIME = Duration.ofHours(24);
  private static final Pattern NICKNAME = Pattern.compile("[A-Za-z0-9_-]{3,20}");

  private final GuestSessionRepository sessions;
  private final UserService users;
  private final Clock clock;
  private final ApplicationEventPublisher events;

  GuestSessionService(
      GuestSessionRepository sessions,
      UserService users,
      Clock clock,
      ApplicationEventPublisher events) {
    this.sessions = sessions;
    this.users = users;
    this.clock = clock;
    this.events = events;
  }

  @Transactional
  IssuedSession create(String submittedNickname) {
    String nickname = submittedNickname.strip();
    if (!NICKNAME.matcher(nickname).matches()) {
      throw new AuthProblem(
          HttpStatus.BAD_REQUEST, "INVALID_NICKNAME", "Use 3 to 20 ASCII letters, digits, _ or -.");
    }

    OffsetDateTime now = now();
    OffsetDateTime expiry = now.plus(LIFETIME);
    UUID userId = UUID.randomUUID();
    String token = GuestToken.generate();
    users.create(userId, nickname, now);
    if (!sessions.claim(
        nickname.toLowerCase(Locale.ROOT), GuestToken.hash(token), userId, now, expiry)) {
      throw new AuthProblem(
          HttpStatus.CONFLICT, "NICKNAME_IN_USE", "This nickname is already in use.");
    }
    events.publishEvent(
        new GuestSessionCreated(
            new GuestProfile(userId, nickname, now.toInstant(), expiry.toInstant())));
    return new IssuedSession(token, new SessionView(userId, nickname, expiry.toInstant()));
  }

  public Optional<GuestSession> authenticate(String token) {
    if (!GuestToken.hasValidFormat(token)) {
      return Optional.empty();
    }
    return sessions.findActive(GuestToken.hash(token), now());
  }

  public boolean isActive(GuestSession session) {
    return sessions.isActive(session.userId(), now());
  }

  public Optional<GuestProfile> activeProfile(GuestSession session) {
    return sessions.activeProfile(session.userId(), now());
  }

  public List<GuestProfile> activeProfilesAfter(UUID cursor, int limit) {
    return sessions.activeProfilesAfter(cursor, now(), limit);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void requireActiveForWrite(GuestSession session) {
    if (session == null || !sessions.lockActive(session.userId(), now())) {
      throw new ApiProblem(
          HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "A guest session is required.");
    }
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void requireActivePeerForWrite(UUID userId) {
    if (!sessions.lockActive(userId, now())) {
      throw new ApiProblem(
          HttpStatus.NOT_FOUND, "PEER_NOT_AVAILABLE", "This guest is no longer available.");
    }
  }

  SessionView current(GuestSession session) {
    return new SessionView(session.userId(), users.nickname(session.userId()), session.expiresAt());
  }

  @Transactional
  public void revoke(GuestSession session) {
    OffsetDateTime now = now();
    if (sessions.revoke(session.userId(), now)) {
      users.recordLastSeen(session.userId(), now);
      events.publishEvent(
          new GuestSessionRevoked(
              new GuestProfile(
                  session.userId(),
                  users.nickname(session.userId()),
                  now.toInstant(),
                  session.expiresAt())));
    }
  }

  private OffsetDateTime now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
  }

  record IssuedSession(String token, SessionView view) {
    @Override
    public String toString() {
      return "IssuedSession[view=" + view + "]";
    }
  }

  record SessionView(UUID userId, String nickname, Instant expiresAt) {}
}

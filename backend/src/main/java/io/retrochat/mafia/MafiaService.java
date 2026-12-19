package io.retrochat.mafia;

import io.retrochat.auth.GuestSession;
import io.retrochat.auth.GuestSessionRevoked;
import io.retrochat.auth.GuestSessionService;
import io.retrochat.common.ApiProblem;
import io.retrochat.room.RoomService;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

@Service
public class MafiaService {
  private static final String HELP = "Use /mafia join, leave, start or vote <nickname|->.";
  private final Map<String, MafiaGame> games = new HashMap<>();
  private final SecureRandom random = new SecureRandom();
  private final Clock clock;
  private final RoomService rooms;
  private final GuestSessionService sessions;
  private final ApplicationEventPublisher events;

  MafiaService(
      Clock clock,
      RoomService rooms,
      GuestSessionService sessions,
      ApplicationEventPublisher events) {
    this.clock = clock;
    this.rooms = rooms;
    this.sessions = sessions;
    this.events = events;
  }

  MafiaGame.View view(String room, GuestSession guest) {
    rooms.requireMafia(room);
    synchronized (games) {
      var game = games.get(room);
      return (game == null ? new MafiaGame() : game).view(guest.userId());
    }
  }

  @Transactional
  public void command(String room, GuestSession guest, String text, UUID turn) {
    if (text.length() > 80) throw syntax();
    String[] words = text.strip().split("\\s+");
    if (words.length < 2 || !"/mafia".equalsIgnoreCase(words[0])) throw syntax();
    String action = words[1].toLowerCase(Locale.ROOT);
    if ("vote".equals(action) ? words.length != 3 || turn == null : words.length != 2) {
      throw syntax();
    }

    rooms.requireMafia(room);
    sessions.requireActiveForWrite(guest);
    var profile =
        sessions
            .activeProfile(guest)
            .orElseThrow(
                () ->
                    new ApiProblem(
                        HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "A guest session is required."));
    synchronized (games) {
      var game = games.computeIfAbsent(room, name -> new MafiaGame());
      int previous = game.lastLineId();
      Instant now = clock.instant();
      try {
        game.advanceIfDue(now);
        switch (action) {
          case "join" -> game.join(guest.userId(), profile.nickname(), now);
          case "leave" -> game.leave(guest.userId(), now);
          case "start" -> game.start(guest.userId(), now, random);
          case "vote" -> game.vote(guest.userId(), turn, words[2], now);
          default -> throw syntax();
        }
      } finally {
        notifyRoom(room, game, previous);
      }
    }
  }

  @Scheduled(fixedDelay = 1000)
  void advanceGames() {
    synchronized (games) {
      Instant now = clock.instant();
      games.forEach(
          (room, game) -> {
            int previous = game.lastLineId();
            game.advanceIfDue(now);
            notifyRoom(room, game, previous);
          });
    }
  }

  @TransactionalEventListener
  void guestLeft(GuestSessionRevoked event) {
    synchronized (games) {
      Instant now = clock.instant();
      games.forEach(
          (room, game) -> {
            int previous = game.lastLineId();
            game.leave(event.guest().id(), now);
            notifyRoom(room, game, previous);
          });
    }
  }

  private void notifyRoom(String room, MafiaGame game, int previous) {
    if (game.lastLineId() != previous) events.publishEvent(new Changed(room));
  }

  private static ApiProblem syntax() {
    return new ApiProblem(HttpStatus.BAD_REQUEST, "INVALID_MAFIA_COMMAND", HELP);
  }

  public record Changed(String roomName) {}
}

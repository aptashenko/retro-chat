package io.retrochat.mafia;

import io.retrochat.common.ApiProblem;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import org.springframework.http.HttpStatus;

final class MafiaGame {
  private static final int MIN_PLAYERS = 4;
  private static final int MAX_PLAYERS = 12;
  private static final int MAX_ROUNDS = 10;
  private static final int MAX_LINES = 40;
  private static final Duration LOBBY_TIME = Duration.ofMinutes(5);
  private static final Duration NIGHT_TIME = Duration.ofSeconds(30);
  private static final Duration DAY_TIME = Duration.ofSeconds(60);
  private static final String SKIP = "-";

  private final Map<UUID, Player> players = new LinkedHashMap<>();
  private final Map<UUID, String> votes = new HashMap<>();
  private final List<Line> lines = new ArrayList<>();
  private Phase phase = Phase.IDLE;
  private Instant deadline;
  private UUID turn;
  private int round;
  private int lineId;

  MafiaGame.View view(UUID viewer) {
    var player = players.get(viewer);
    boolean lobby = phase == Phase.LOBBY;
    boolean running = running();
    var targets =
        running && canVote(player)
            ? players.values().stream()
                .filter(target -> eligibleTarget(player, target))
                .map(target -> target.nickname)
                .toList()
            : List.<String>of();
    return new View(
        phase,
        round,
        turn,
        deadline,
        players.values().stream().map(p -> new PlayerView(p.nickname, p.alive)).toList(),
        running && player != null ? player.role : null,
        phase == Phase.IDLE
            || phase == Phase.FINISHED
            || (lobby && player == null && players.size() < MAX_PLAYERS),
        lobby && players.size() >= MIN_PLAYERS && viewer.equals(host()),
        (lobby && player != null) || (running && player != null && player.alive),
        targets,
        List.copyOf(lines));
  }

  void join(UUID user, String nickname, Instant now) {
    if (phase == Phase.IDLE || phase == Phase.FINISHED) {
      players.clear();
      round = 0;
      phase = Phase.LOBBY;
      deadline = now.plus(LOBBY_TIME);
      announce(now, "Lobby is open. Type /mafia join to play (4–12 players).");
    }
    require(phase == Phase.LOBBY, "A game is already in progress.");
    if (players.containsKey(user)) return;
    require(players.size() < MAX_PLAYERS, "The lobby is full.");
    players.put(user, new Player(nickname));
    announce(now, nickname + " joined Mafia (" + players.size() + "/" + MAX_PLAYERS + ").");
  }

  void start(UUID user, Instant now, Random random) {
    require(phase == Phase.LOBBY && user.equals(host()), "Only the lobby host can start the game.");
    require(players.size() >= MIN_PLAYERS, "At least 4 players are needed.");
    var shuffled = new ArrayList<>(players.values());
    Collections.shuffle(shuffled, random);
    int mafia = players.size() / 3;
    for (int i = 0; i < shuffled.size(); i++) {
      shuffled.get(i).role = i < mafia ? Role.MAFIA : Role.TOWN;
    }
    announce(now, "Roles are assigned. Check your private role above the chat.");
    beginNight(now);
  }

  void vote(UUID user, UUID expectedTurn, String selection, Instant now) {
    var voter = players.get(user);
    require(running() && Objects.equals(turn, expectedTurn), "That voting phase has ended.");
    require(canVote(voter), "You cannot vote in this phase.");
    if (SKIP.equals(selection)) {
      votes.put(user, SKIP);
    } else {
      var target =
          players.values().stream()
              .filter(p -> eligibleTarget(voter, p) && p.nickname.equalsIgnoreCase(selection))
              .findFirst()
              .orElseThrow(() -> problem("Choose an eligible player or skip."));
      votes.put(user, target.nickname);
    }
    if (everyoneVoted()) resolve(now);
  }

  void leave(UUID user, Instant now) {
    var player = players.get(user);
    if (phase == Phase.LOBBY && player != null) {
      players.remove(user);
      announce(now, player.nickname + " left the Mafia lobby.");
      if (players.isEmpty()) finish(now, "The lobby is empty. Game cancelled.");
    } else if (running() && player != null && player.alive) {
      removeFromRound(user, player);
      announce(now, player.nickname + " withdrew from the game.");
      if (!declareWinner(now) && everyoneVoted()) resolve(now);
    }
  }

  void advanceIfDue(Instant now) {
    if (deadline == null || now.isBefore(deadline)) return;
    if (phase == Phase.LOBBY)
      finish(now, "The lobby timed out. Type /mafia join to open a new one.");
    else if (running()) resolve(now);
  }

  int lastLineId() {
    return lineId;
  }

  private UUID host() {
    return players.keySet().stream().findFirst().orElse(null);
  }

  private void beginNight(Instant now) {
    round++;
    beginPhase(Phase.NIGHT, now.plus(NIGHT_TIME));
    announce(now, "Night " + round + ". Mafia, cast your private vote.");
  }

  private void beginPhase(Phase next, Instant ends) {
    phase = next;
    turn = UUID.randomUUID();
    deadline = ends;
    votes.clear();
  }

  private void resolve(Instant now) {
    var tally = new HashMap<String, Integer>();
    votes.values().forEach(choice -> tally.merge(choice, 1, Integer::sum));
    int max = tally.values().stream().mapToInt(Integer::intValue).max().orElse(0);
    var leaders = tally.entrySet().stream().filter(entry -> entry.getValue() == max).toList();
    String chosen = leaders.size() == 1 ? leaders.getFirst().getKey() : SKIP;
    var eliminated =
        players.entrySet().stream()
            .filter(entry -> entry.getValue().alive && entry.getValue().nickname.equals(chosen))
            .findFirst();
    if (eliminated.isPresent()) {
      var entry = eliminated.get();
      removeFromRound(entry.getKey(), entry.getValue());
      announce(now, entry.getValue().nickname + " was eliminated (" + entry.getValue().role + ").");
    } else {
      announce(now, "No one was eliminated.");
    }

    if (declareWinner(now)) return;
    if (phase == Phase.NIGHT) {
      beginPhase(Phase.DAY, now.plus(DAY_TIME));
      announce(now, "Day " + round + ". Discuss in the channel, then vote.");
    } else if (round == MAX_ROUNDS) {
      finish(now, "The game ended in a draw.");
    } else {
      beginNight(now);
    }
  }

  private void removeFromRound(UUID id, Player player) {
    player.alive = false;
    votes.remove(id);
    votes.values().removeIf(target -> target.equals(player.nickname));
  }

  private boolean declareWinner(Instant now) {
    long mafia = players.values().stream().filter(p -> p.alive && p.role == Role.MAFIA).count();
    long town = players.values().stream().filter(p -> p.alive && p.role == Role.TOWN).count();
    if (mafia == 0) {
      finish(now, "Town wins!");
    } else if (mafia >= town) {
      finish(now, "Mafia wins!");
    } else {
      return false;
    }
    return true;
  }

  private void finish(Instant now, String text) {
    phase = Phase.FINISHED;
    deadline = null;
    turn = null;
    votes.clear();
    announce(now, text);
  }

  private boolean canVote(Player player) {
    return player != null && player.alive && (phase == Phase.DAY || player.role == Role.MAFIA);
  }

  private boolean eligibleTarget(Player voter, Player target) {
    return target.alive && target != voter && (phase == Phase.DAY || target.role != Role.MAFIA);
  }

  private boolean everyoneVoted() {
    return players.entrySet().stream()
        .filter(entry -> canVote(entry.getValue()))
        .allMatch(entry -> votes.containsKey(entry.getKey()));
  }

  private boolean running() {
    return phase == Phase.NIGHT || phase == Phase.DAY;
  }

  private void announce(Instant now, String text) {
    if (lines.size() == MAX_LINES) lines.removeFirst();
    lines.add(new Line(++lineId, now, text));
  }

  private static void require(boolean allowed, String message) {
    if (!allowed) throw problem(message);
  }

  private static ApiProblem problem(String message) {
    return new ApiProblem(HttpStatus.CONFLICT, "MAFIA_COMMAND_REJECTED", message);
  }

  enum Phase {
    IDLE,
    LOBBY,
    NIGHT,
    DAY,
    FINISHED
  }

  enum Role {
    MAFIA,
    TOWN
  }

  private static final class Player {
    private final String nickname;
    private Role role;
    private boolean alive = true;

    private Player(String nickname) {
      this.nickname = nickname;
    }
  }

  public record PlayerView(String nickname, boolean alive) {}

  public record Line(int id, Instant at, String text) {}

  public record View(
      Phase phase,
      int round,
      UUID turn,
      Instant deadline,
      List<PlayerView> players,
      Role role,
      boolean canJoin,
      boolean canStart,
      boolean canLeave,
      List<String> voteTargets,
      List<Line> lines) {}
}

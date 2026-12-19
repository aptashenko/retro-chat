package io.retrochat.mafia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.retrochat.common.ApiProblem;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MafiaGameTest {
  private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");
  private final MafiaGame game = new MafiaGame();
  private final List<UUID> players =
      List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

  @Test
  void onlyTheHostCanStartAndTheNightVoteStaysPrivate() {
    joinPlayers();
    assertThatThrownBy(() -> game.start(players.getLast(), NOW, new Random(0)))
        .isInstanceOf(ApiProblem.class);
    game.start(players.getFirst(), NOW, new Random(0));

    var mafia = mafiaPlayer();
    var town = townPlayers();
    var night = game.view(mafia);
    var outsider = game.view(UUID.randomUUID());
    assertThat(night.phase()).isEqualTo(MafiaGame.Phase.NIGHT);
    assertThat(night.voteTargets()).hasSize(3);
    assertThat(outsider.role()).isNull();
    assertThat(outsider.voteTargets()).isEmpty();
    assertThat(outsider.lines()).isEqualTo(night.lines());
    assertThat(game.view(town.getFirst()).voteTargets()).isEmpty();
    assertThatThrownBy(() -> game.vote(town.getFirst(), night.turn(), "-", NOW))
        .isInstanceOf(ApiProblem.class);

    game.vote(mafia, night.turn(), name(town.getFirst()), NOW);
    assertThat(game.view(mafia).phase()).isEqualTo(MafiaGame.Phase.DAY);
    assertThat(game.view(town.getFirst()).voteTargets()).isEmpty();
    assertThatThrownBy(() -> game.vote(mafia, night.turn(), "-", NOW))
        .isInstanceOf(ApiProblem.class);
  }

  @Test
  void townWinsWhenTheDayVoteEliminatesTheMafia() {
    joinPlayers();
    game.start(players.getFirst(), NOW, new Random(0));
    var mafia = mafiaPlayer();
    game.vote(mafia, game.view(mafia).turn(), "-", NOW);
    var day = game.view(mafia).turn();
    game.vote(mafia, day, "-", NOW);
    for (var town : townPlayers()) game.vote(town, day, name(mafia), NOW);
    var finalView = game.view(UUID.randomUUID());
    assertThat(finalView.phase()).isEqualTo(MafiaGame.Phase.FINISHED);
    assertThat(finalView.lines().getLast().text()).isEqualTo("Town wins!");
    assertThat(finalView.canJoin()).isTrue();
  }

  @Test
  void mafiaWinsAtParityAfterATiedDayVote() {
    joinPlayers();
    game.start(players.getFirst(), NOW, new Random(0));
    var mafia = mafiaPlayer();
    var town = townPlayers();
    game.vote(mafia, game.view(mafia).turn(), name(town.getFirst()), NOW);

    var day = game.view(mafia).turn();
    game.vote(mafia, day, name(town.get(1)), NOW);
    game.vote(town.get(1), day, name(mafia), NOW);
    game.vote(town.get(2), day, "-", NOW);
    var night = game.view(mafia);
    assertThat(night.phase()).isEqualTo(MafiaGame.Phase.NIGHT);
    assertThat(night.round()).isEqualTo(2);
    assertThat(night.lines().get(night.lines().size() - 2).text())
        .isEqualTo("No one was eliminated.");

    game.vote(mafia, night.turn(), name(town.get(1)), NOW);
    assertThat(game.view(mafia).lines().getLast().text()).isEqualTo("Mafia wins!");
  }

  @Test
  void deadlineAdvancesWithoutVotesAndLeavingRechecksTheWinner() {
    joinPlayers();
    game.start(players.getFirst(), NOW, new Random(0));
    var mafia = mafiaPlayer();
    game.advanceIfDue(NOW.plusSeconds(29));
    assertThat(game.view(mafia).phase()).isEqualTo(MafiaGame.Phase.NIGHT);
    game.advanceIfDue(NOW.plusSeconds(30));
    assertThat(game.view(mafia).phase()).isEqualTo(MafiaGame.Phase.DAY);
    game.leave(mafia, NOW.plusSeconds(31));
    assertThat(game.view(mafia).lines().getLast().text()).isEqualTo("Town wins!");
  }

  private void joinPlayers() {
    for (var player : players) game.join(player, name(player), NOW);
  }

  private String name(UUID player) {
    return "Player" + players.indexOf(player);
  }

  private UUID mafiaPlayer() {
    return players.stream()
        .filter(id -> game.view(id).role() == MafiaGame.Role.MAFIA)
        .findFirst()
        .orElseThrow();
  }

  private List<UUID> townPlayers() {
    return players.stream().filter(id -> game.view(id).role() == MafiaGame.Role.TOWN).toList();
  }
}

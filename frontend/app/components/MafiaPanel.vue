<script setup lang="ts">
import type { MafiaView } from "~/services/chat-api";

const props = defineProps<{
  game: MafiaView;
  disabled: boolean;
  status: string;
}>();
const emit = defineEmits<{ command: [text: string] }>();
const expanded = defineModel<boolean>("expanded", { required: true });
const showInfo = defineModel<boolean>("showInfo", { required: true });
const vote = ref("");
const phase = computed(() => {
  switch (props.game.phase) {
    case "LOBBY":
      return `Lobby · ${props.game.players.length}/12`;
    case "NIGHT":
      return `Night ${props.game.round}`;
    case "DAY":
      return `Day ${props.game.round}`;
    case "FINISHED":
      return "Game over";
    default:
      return "";
  }
});
const deadlineFormat = new Intl.DateTimeFormat(undefined, {
  timeStyle: "medium",
});

watch(
  () => props.game.turn,
  () => {
    vote.value = "";
  },
);
</script>

<template>
  <div class="mafia-panel">
    <div class="mafia-summary">
      <button
        class="menu-button"
        type="button"
        aria-controls="mafia-controls"
        :aria-expanded="expanded"
        @click="expanded = !expanded"
      >
        Mafia <span aria-hidden="true">▾</span>
      </button>
      <span v-if="phase">{{ phase }}</span>
      <strong v-if="game.role"
        >Your role: {{ game.role === "MAFIA" ? "Mafia" : "Town" }}</strong
      >
    </div>
    <div v-show="expanded" id="mafia-controls" class="mafia-controls">
      <div class="mafia-actions">
        <button
          v-if="game.canJoin"
          class="retro-button"
          type="button"
          :disabled="disabled"
          @click="emit('command', '/mafia join')"
        >
          Join game
        </button>
        <button
          class="retro-button"
          type="button"
          aria-controls="mafia-guide"
          :aria-expanded="showInfo"
          @click="showInfo = !showInfo"
        >
          Info
        </button>
        <button
          v-if="game.canStart"
          class="retro-button"
          type="button"
          :disabled="disabled"
          @click="emit('command', '/mafia start')"
        >
          Start game
        </button>
        <button
          v-if="game.canLeave"
          class="retro-button"
          type="button"
          :disabled="disabled"
          @click="emit('command', '/mafia leave')"
        >
          Leave game
        </button>
        <span v-if="game.deadline">
          Ends at
          <time :datetime="game.deadline">{{
            deadlineFormat.format(new Date(game.deadline))
          }}</time>
        </span>
      </div>
      <section
        v-show="showInfo"
        id="mafia-guide"
        class="mafia-guide"
        aria-labelledby="mafia-guide-title"
      >
        <h3 id="mafia-guide-title">How to play Mafia</h3>
        <ol>
          <li>
            Join a lobby with <code>/mafia join</code>. The host can use
            <code>/mafia start</code> when 4–12 guests have joined.
          </li>
          <li>
            Check <strong>Your role</strong> above the chat. Each player gets a
            private role as either Mafia or Town.
          </li>
          <li>
            At night, only Mafia players vote. During the day, discuss your
            suspicions in the channel, then all remaining players vote.
          </li>
          <li>
            Use <code>/mafia vote &lt;nickname&gt;</code> or
            <code>/mafia vote -</code> to skip. If the vote is tied or Skip
            wins, nobody is eliminated.
          </li>
          <li>
            Town wins by eliminating all Mafia players. Mafia wins when they
            match or outnumber the remaining Town players.
          </li>
        </ol>
        <p>Use <code>/mafia leave</code> to leave the game.</p>
      </section>
      <form
        v-if="game.voteTargets.length"
        class="mafia-actions"
        @submit.prevent="emit('command', `/mafia vote ${vote}`)"
      >
        <label for="mafia-vote">{{
          game.phase === "NIGHT" ? "Night vote" : "Day vote"
        }}</label>
        <select
          id="mafia-vote"
          v-model="vote"
          class="retro-input"
          :disabled="disabled"
        >
          <option value="" disabled>Choose a player</option>
          <option v-for="name in game.voteTargets" :key="name" :value="name">
            {{ name }}
          </option>
          <option value="-">Skip</option>
        </select>
        <button
          class="retro-button"
          type="submit"
          :disabled="disabled || !vote"
        >
          Vote
        </button>
      </form>
      <p v-if="status" role="status">{{ status }}</p>
      <p v-if="game.players.length">
        Players:
        <span v-for="(player, index) in game.players" :key="player.nickname">
          {{ index ? ", " : "" }}{{ player.nickname
          }}{{ player.alive ? "" : " (out)" }}
        </span>
      </p>
      <small v-if="!showInfo"
        >Type <code>/mafia info</code> for the rules.</small
      >
    </div>
  </div>
</template>

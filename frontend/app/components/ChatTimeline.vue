<script setup lang="ts">
import type { ChatMessage, MafiaLine } from "~/services/chat-api";
import type { ChatEvent } from "~/services/chat-events";

type MemberEvent = Extract<
  ChatEvent,
  { type: "room.member.joined" | "room.member.left" }
>;

const {
  messages,
  systemEvents,
  mafiaLines,
  hasOlder,
  olderLoading,
  loading,
  label,
  ownId,
} = defineProps<{
  messages: ChatMessage[];
  systemEvents: MemberEvent[];
  mafiaLines: MafiaLine[];
  hasOlder: boolean;
  olderLoading: boolean;
  loading: boolean;
  label: string;
  ownId: string;
}>();
const emit = defineEmits<{ older: [] }>();
const scroll = useTemplateRef<HTMLElement>("scroll");
const timeFormat = new Intl.DateTimeFormat(undefined, {
  hour: "2-digit",
  minute: "2-digit",
});
let previousHeight: number | undefined;

const rows = computed(() =>
  [
    ...messages.map((message) => ({
      key: `message-${message.id}`,
      at: message.createdAt,
      message,
    })),
    ...systemEvents.map((event) => ({
      key: `presence-${event.data.revision}`,
      at: event.data.at,
      event,
    })),
    ...mafiaLines.map((line) => ({
      key: `mafia-${line.id}`,
      at: line.at,
      line,
    })),
  ].sort((a, b) => Date.parse(a.at) - Date.parse(b.at)),
);

function requestOlder() {
  previousHeight = scroll.value?.scrollHeight;
  emit("older");
}

watch(
  () => rows.value.at(-1)?.key,
  async () => {
    const element = scroll.value;
    if (!element || previousHeight !== undefined) return;
    const atEnd =
      element.scrollHeight - element.scrollTop - element.clientHeight < 60;
    if (atEnd) {
      await nextTick();
      element.scrollTop = element.scrollHeight;
    }
  },
);

watch(
  () => olderLoading,
  async (value) => {
    if (value || previousHeight === undefined) return;
    const before = previousHeight;
    previousHeight = undefined;
    await nextTick();
    const element = scroll.value;
    if (element) element.scrollTop += element.scrollHeight - before;
  },
);

onMounted(() => {
  if (scroll.value) scroll.value.scrollTop = scroll.value.scrollHeight;
});
</script>

<template>
  <section
    ref="scroll"
    class="transcript"
    :aria-label="`Message history for ${label}`"
    :aria-busy="loading"
    tabindex="0"
  >
    <div v-if="hasOlder" class="history-controls">
      <button
        class="retro-button"
        type="button"
        :disabled="olderLoading || loading"
        @click="requestOlder"
      >
        {{ olderLoading ? "Loading…" : "Load earlier messages" }}
      </button>
    </div>
    <p v-if="loading && !rows.length" class="placeholder" role="status">
      Loading messages…
    </p>
    <p v-else-if="!rows.length" class="placeholder">No messages yet.</p>
    <ol v-else class="message-list" aria-live="polite">
      <li v-for="row in rows" :key="row.key" class="message-row">
        <time :datetime="row.at" :title="row.at">
          {{ timeFormat.format(Date.parse(row.at)) }}
        </time>
        <template v-if="'message' in row">
          <strong
            :class="{ 'own-nickname': row.message.sender.id === ownId }"
            >{{ row.message.sender.nickname }}</strong
          >
          <span class="message-text">{{ row.message.content }}</span>
        </template>
        <template v-else-if="'line' in row">
          <strong class="mafia-bot">MafiaBot</strong>
          <span class="message-text">{{ row.line.text }}</span>
        </template>
        <span v-else class="system-message">
          {{ row.event.data.user.nickname }}
          {{ row.event.type === "room.member.joined" ? "joined" : "left" }} the
          channel.
        </span>
      </li>
    </ol>
  </section>
</template>

<script setup lang="ts">
import {
  targetPath,
  type Conversation,
  type Guest,
  type Room,
  type User,
} from "~/services/chat-api";

const props = defineProps<{
  guest: Guest;
  signingOut: boolean;
  sessionProblem: string;
}>();
const emit = defineEmits<{ logout: []; expired: [] }>();
const {
  rooms,
  roomName,
  target,
  timeline,
  activeConversation,
  conversationList,
  connectionState,
  activeGuests,
  roomMembers,
  memberCount,
  ready,
  loading,
  olderLoading,
  problem,
  openingPeer,
  activePending,
  systemEvents,
  mafia,
  selectRoom,
  selectConversation,
  openConversation,
  loadOlder,
  send,
  retrySend,
  discardSend,
  refresh,
} = useChatWorkspace(props.guest, () => emit("expired"));
const {
  view: mafiaView,
  problem: mafiaProblem,
  status: mafiaStatus,
  busy: mafiaBusy,
  expanded: mafiaExpanded,
  showInfo: mafiaInfo,
  run: runMafia,
} = mafia;

const openPanel = ref<"channels" | "people" | null>(null);
const unreadTotal = computed(() =>
  conversationList.value.reduce((total, chat) => total + chat.unreadCount, 0),
);
const peopleTab = ref<"channel" | "everyone">("channel");
const drafts = reactive(new Map<string, string>());
const channelPicker = useTemplateRef<HTMLElement>("channel-picker");
const channelToggle = useTemplateRef<HTMLButtonElement>("channel-toggle");
const chatHeading = useTemplateRef<HTMLElement>("chat-heading");
const key = computed(() => (target.value ? targetPath(target.value) : ""));
const draft = computed({
  get: () => drafts.get(key.value) ?? "",
  set: (value: string) => drafts.set(key.value, value),
});
const length = computed(() => Array.from(draft.value).length);
const canSend = computed(
  () =>
    ready.value &&
    !props.signingOut &&
    !activePending.value &&
    !!draft.value.trim() &&
    length.value <= 1000,
);
const currentRoom = computed(() =>
  rooms.value.find((room) => room.name === roomName.value),
);
const chatTitle = computed(
  () =>
    activeConversation.value?.peer.nickname ??
    (target.value?.kind === "room" ? `#${target.value.id}` : "Chat"),
);
const statuses = computed(
  () => new Map(activeGuests.value.map((guest) => [guest.id, guest.status])),
);
const people = computed(() => {
  if (peopleTab.value === "everyone") return activeGuests.value;
  if (target.value?.kind !== "conversation") return roomMembers.value;
  const self = { id: props.guest.userId, nickname: props.guest.nickname };
  return activeConversation.value
    ? [self, activeConversation.value.peer]
    : [self];
});

function closePanel() {
  if (openPanel.value === null) return;
  openPanel.value = null;
  void nextTick(() => chatHeading.value?.focus());
}

function dismissChannels(target: EventTarget | null) {
  if (
    openPanel.value === "channels" &&
    target instanceof Node &&
    !channelPicker.value?.contains(target)
  ) {
    openPanel.value = null;
  }
}

function dismissPanel() {
  if (openPanel.value === "channels") {
    openPanel.value = null;
    channelToggle.value?.focus();
  } else {
    closePanel();
  }
}

function chooseRoom(room: Room) {
  selectRoom(room);
  closePanel();
}

function chooseConversation(conversation: Conversation) {
  selectConversation(conversation);
  closePanel();
}

async function choosePerson(user: User) {
  await openConversation(user);
  if (!problem.value) closePanel();
}

function submit() {
  if (!canSend.value) return;
  const content = draft.value;
  if (/^\/mafia(?:\s|$)/i.test(content.trim())) {
    const destination = key.value;
    void runMafia(content.trim()).then((accepted) => {
      if (accepted && drafts.get(destination) === content)
        drafts.delete(destination);
    });
  } else if (send(content)) {
    drafts.delete(key.value);
  }
}

function onEnter(event: KeyboardEvent) {
  if (event.shiftKey || event.isComposing) return;
  event.preventDefault();
  submit();
}
</script>

<template>
  <div
    class="workspace"
    @click="dismissChannels($event.target)"
    @keydown.esc="dismissPanel"
  >
    <div class="menu-bar" aria-label="Chat controls">
      <div
        ref="channel-picker"
        class="channel-picker"
        @focusout="dismissChannels($event.relatedTarget)"
      >
        <button
          ref="channel-toggle"
          class="menu-button channel-toggle"
          type="button"
          aria-controls="chat-navigation"
          :aria-expanded="openPanel === 'channels'"
          :aria-label="
            unreadTotal ? `Channels, ${unreadTotal} unread messages` : undefined
          "
          @click="openPanel = openPanel === 'channels' ? null : 'channels'"
        >
          Channels
          <span class="channel-caret" aria-hidden="true">▾</span>
          <span v-if="unreadTotal" class="unread-count" aria-hidden="true">{{
            unreadTotal
          }}</span>
        </button>
        <nav
          v-show="openPanel === 'channels'"
          id="chat-navigation"
          class="sidebar channel-dropdown"
          aria-label="Chat navigation"
        >
          <h2 class="panel-title">Channels</h2>
          <ul class="panel-list">
            <li v-for="room in rooms" :key="room.name">
              <button
                class="list-button"
                type="button"
                :aria-current="
                  target?.kind === 'room' && target.id === room.name
                    ? 'true'
                    : undefined
                "
                @click="chooseRoom(room)"
              >
                <span class="item-symbol" aria-hidden="true">#</span
                >{{ room.name }}
              </button>
            </li>
          </ul>
          <h2 class="panel-title">Private chats</h2>
          <ul v-if="conversationList.length" class="panel-list">
            <li v-for="conversation in conversationList" :key="conversation.id">
              <button
                class="list-button"
                type="button"
                :aria-current="
                  target?.kind === 'conversation' &&
                  target.id === conversation.id
                    ? 'true'
                    : undefined
                "
                @click="chooseConversation(conversation)"
              >
                <span class="item-symbol private-symbol" aria-hidden="true"
                  >▣</span
                >
                <span class="list-label">{{ conversation.peer.nickname }}</span>
                <span
                  v-if="conversation.unreadCount"
                  class="unread-count"
                  :aria-label="`${conversation.unreadCount} unread messages`"
                  >{{ conversation.unreadCount }}</span
                >
              </button>
            </li>
          </ul>
          <p v-else class="panel-empty">Choose someone from People.</p>
        </nav>
      </div>
      <button
        class="menu-button mobile-toggle"
        type="button"
        aria-controls="chat-people"
        :aria-expanded="openPanel === 'people'"
        @click="openPanel = openPanel === 'people' ? null : 'people'"
      >
        People
      </button>
      <button
        class="menu-button"
        type="button"
        :disabled="loading"
        @click="refresh"
      >
        Refresh
      </button>
      <button
        class="menu-button"
        type="button"
        :disabled="signingOut"
        @click="emit('logout')"
      >
        {{ signingOut ? "Signing out…" : "Sign out" }}
      </button>
      <span class="menu-user">{{ guest.nickname }}</span>
    </div>
    <div class="chat-layout">
      <section class="chat-pane" aria-labelledby="chat-heading">
        <header class="chat-heading">
          <h2 id="chat-heading" ref="chat-heading" tabindex="-1">
            {{ chatTitle }}
          </h2>
          <p v-if="target?.kind === 'room' && target.id === 'general'">
            Welcome to #general! Open <strong>Channels</strong> to see the
            available channels.
          </p>
          <p v-else-if="target?.kind === 'room' && currentRoom">
            {{ currentRoom.description }}
          </p>
          <p v-else-if="activeConversation">Private chat</p>
        </header>
        <MafiaPanel
          v-if="target?.kind === 'room' && mafiaView"
          v-model:expanded="mafiaExpanded"
          v-model:show-info="mafiaInfo"
          :game="mafiaView"
          :disabled="!ready || signingOut || mafiaBusy"
          :status="mafiaStatus"
          @command="runMafia"
        />
        <p v-if="mafiaProblem" class="notice notice-error" role="alert">
          {{ mafiaProblem }}
        </p>
        <p
          v-if="sessionProblem || problem"
          class="notice notice-error"
          role="alert"
        >
          {{ sessionProblem || problem }}
        </p>
        <ChatTimeline
          :key="key"
          :messages="timeline?.messages ?? []"
          :system-events="target?.kind === 'room' ? systemEvents : []"
          :mafia-lines="target?.kind === 'room' ? (mafiaView?.lines ?? []) : []"
          :has-older="timeline?.hasOlder ?? false"
          :older-loading="olderLoading"
          :loading="loading"
          :label="chatTitle"
          :own-id="guest.userId"
          @older="loadOlder"
        />
        <div v-if="activePending" class="pending-message" aria-live="polite">
          <span>{{ activePending.content }}</span>
          <small v-if="activePending.state === 'queued'"
            >Waiting for connection…</small
          >
          <small v-else-if="activePending.state === 'sending'">Sending…</small>
          <template v-else>
            <small>{{ activePending.error }}</small>
            <button
              class="retro-button"
              type="button"
              :disabled="!ready"
              @click="retrySend"
            >
              Retry
            </button>
            <button class="retro-button" type="button" @click="discardSend">
              Dismiss
            </button>
          </template>
        </div>
        <form class="composer" @submit.prevent="submit">
          <label class="sr-only" for="chat-message"
            >Message for {{ chatTitle }}</label
          >
          <textarea
            id="chat-message"
            v-model="draft"
            class="retro-input"
            rows="2"
            maxlength="2000"
            placeholder="Write a message…"
            aria-describedby="message-count"
            :disabled="!target"
            @keydown.enter="onEnter"
          />
          <div class="composer-actions">
            <button
              class="retro-button primary-button"
              type="submit"
              :disabled="!canSend"
            >
              Send
            </button>
            <small
              id="message-count"
              :class="{ 'limit-exceeded': length > 1000 }"
              >{{ length }}/1000</small
            >
          </div>
        </form>
      </section>

      <aside
        id="chat-people"
        class="sidebar people-sidebar"
        :class="{ 'panel-open': openPanel === 'people' }"
        aria-labelledby="people-title"
      >
        <h2 id="people-title" class="panel-title">People</h2>
        <div class="people-tabs" aria-label="User list">
          <button
            class="retro-button"
            type="button"
            :aria-pressed="peopleTab === 'channel'"
            @click="peopleTab = 'channel'"
          >
            {{ target?.kind === "conversation" ? "This chat" : "In channel" }}
          </button>
          <button
            class="retro-button"
            type="button"
            :aria-pressed="peopleTab === 'everyone'"
            @click="peopleTab = 'everyone'"
          >
            All guests
          </button>
        </div>
        <ul v-if="people.length" class="panel-list people-list">
          <li v-for="person in people" :key="person.id">
            <button
              class="list-button person-button"
              type="button"
              :disabled="
                person.id === guest.userId || openingPeer || signingOut
              "
              @click="choosePerson(person)"
            >
              <span
                class="status-light"
                :class="{ 'is-online': statuses.get(person.id) === 'ONLINE' }"
                aria-hidden="true"
              />
              <span class="list-label"
                >{{ person.nickname
                }}<small
                  >{{
                    statuses.get(person.id) === "ONLINE" ? "Online" : "Offline"
                  }}{{ person.id === guest.userId ? " · You" : "" }}</small
                ></span
              >
            </button>
          </li>
        </ul>
        <p v-else class="panel-empty">
          {{ loading ? "Loading people…" : "Nobody here yet." }}
        </p>
      </aside>
    </div>
    <footer class="statusbar" aria-label="Connection status">
      <span class="status-cell" role="status">
        <span
          class="status-light"
          :class="{ 'is-online': connectionState === 'Online' }"
          aria-hidden="true"
        />
        {{ connectionState }}
      </span>
      <span class="status-cell">{{
        roomName ? `#${roomName}` : "No channel"
      }}</span>
      <span v-if="roomName" class="status-cell"
        >{{ memberCount }} {{ memberCount === 1 ? "member" : "members" }}</span
      >
    </footer>
  </div>
</template>

import {
  chatApi,
  errorMessage,
  isUnauthorized,
  targetPath,
  type ChatTarget,
  type Conversation,
  type Guest,
  type Room,
  type User,
} from "~/services/chat-api";
import {
  ChatCommandError,
  createChatConnection,
} from "~/services/chat-connection";
import type { ChatEvent } from "~/services/chat-events";
import { compareMessageIds } from "./useChatHistory";

type MemberEvent = Extract<
  ChatEvent,
  { type: "room.member.joined" | "room.member.left" }
>;
interface PendingMessage {
  id: string;
  content: string;
  state: "queued" | "sending" | "failed";
  error?: string;
}

export function useChatWorkspace(guest: Guest, expire: () => void) {
  const history = useChatHistory();
  const people = useChatPeople();
  const lifetime = new AbortController();
  const rooms = shallowRef<Room[]>([]);
  const conversations = reactive(new Map<string, Conversation>());
  const roomName = ref("");
  const target = ref<ChatTarget>();
  const connectionState = ref<"Connecting" | "Reconnecting" | "Online">(
    "Connecting",
  );
  const ready = ref(false);
  const loading = ref(false);
  const olderLoading = ref(false);
  const problem = ref("");
  const openingPeer = ref(false);
  const pending = reactive(new Map<string, PendingMessage>());
  const sendTimers = new Map<string, ReturnType<typeof setTimeout>>();
  const systemEvents = shallowRef<MemberEvent[]>([]);
  const signal = lifetime.signal;
  let connection: ReturnType<typeof createChatConnection> | undefined;
  let connected = false;
  let viewRequest: AbortController | undefined;
  let tick: ReturnType<typeof setInterval> | undefined;
  let readTimer: ReturnType<typeof setTimeout> | undefined;
  let directoryTimer: ReturnType<typeof setTimeout> | undefined;
  let directoryLoading = false;
  let directoryDirty = false;
  let markingRead = false;

  const timeline = computed(() =>
    target.value ? history.getTimeline(target.value) : undefined,
  );
  const activeConversation = computed(() =>
    target.value?.kind === "conversation"
      ? conversations.get(target.value.id)
      : undefined,
  );
  const conversationList = computed(() =>
    Array.from(conversations.values()).sort((a, b) =>
      a.peer.nickname.localeCompare(b.peer.nickname),
    ),
  );
  const activePending = computed(() =>
    target.value ? pending.get(targetPath(target.value)) : undefined,
  );
  const mafia = useMafia(
    computed(() => {
      const active = target.value;
      if (
        active?.kind === "room" &&
        rooms.value.some((room) => room.name === active.id && room.mafiaEnabled)
      )
        return active.id;
    }),
    (room, text, turn) => {
      if (!connection || !ready.value) {
        return Promise.reject(
          new ChatCommandError(
            connectionState.value === "Online"
              ? "The channel is still synchronizing. Try again when it is ready."
              : "The chat is not connected. Wait for it to connect, then try again.",
          ),
        );
      }
      return connection.playMafia(room, text, turn);
    },
  );

  function report(error: unknown, fallback: string) {
    if (signal.aborted) return;
    if (isUnauthorized(error)) expire();
    else problem.value = errorMessage(error, fallback);
  }

  function refreshDirectory() {
    if (signal.aborted) return;
    directoryDirty = true;
    if (directoryLoading || directoryTimer) return;
    directoryTimer = setTimeout(() => {
      directoryTimer = undefined;
      void loadDirectory();
    }, 200);
  }

  async function loadDirectory() {
    directoryLoading = true;
    directoryDirty = false;
    try {
      let cursor: string | null = null;
      do {
        const page = await chatApi.conversations(signal, cursor);
        signal.throwIfAborted();
        for (const conversation of page.items) {
          const current = conversations.get(conversation.id);
          if (
            current?.lastReadMessageId &&
            (!conversation.lastReadMessageId ||
              compareMessageIds(
                current.lastReadMessageId,
                conversation.lastReadMessageId,
              ) > 0)
          ) {
            continue;
          }
          conversations.set(conversation.id, conversation);
        }
        cursor = page.nextCursor;
      } while (cursor);
    } catch (error) {
      report(error, "Could not load private chats.");
    } finally {
      directoryLoading = false;
      if (directoryDirty) refreshDirectory();
    }
  }

  async function loadWorkspace() {
    loading.value = true;
    problem.value = "";
    try {
      rooms.value = await chatApi.rooms(signal);
      signal.throwIfAborted();
      const first =
        rooms.value.find((room) => room.name === "general") ?? rooms.value[0];
      if (!first) {
        problem.value = "No channels are available.";
        return;
      }
      roomName.value = first.name;
      target.value = { kind: "room", id: first.name };
      void refreshView();
      refreshDirectory();
      connection?.start();
    } catch (error) {
      report(error, "Could not load channels.");
    } finally {
      if (!viewRequest) loading.value = false;
    }
  }

  async function refreshView() {
    const active = target.value;
    if (!active) return;
    viewRequest?.abort();
    const controller = new AbortController();
    viewRequest = controller;
    const viewSignal = controller.signal;
    const live = connected;
    loading.value = true;
    ready.value = false;
    olderLoading.value = false;
    problem.value = "";
    try {
      if (live) await connection?.synchronize(roomName.value);
      viewSignal.throwIfAborted();
      if (live && active.kind === "room") void mafia.refresh();
      const snapshots = Promise.allSettled([
        people.loadGuests(viewSignal),
        people.loadMembers(roomName.value, viewSignal),
      ]);
      await history.synchronize(active, viewSignal);
      if (viewSignal.aborted) return;
      ready.value = live && connected;
      if (ready.value) sendQueued();
      const peopleResults = await snapshots;
      if (viewSignal.aborted) return;
      for (const result of peopleResults) {
        if (result.status === "rejected")
          report(result.reason, "Could not load the people list.");
      }
    } catch (error) {
      if (!viewSignal.aborted)
        report(error, "Could not synchronize this chat. Try refreshing.");
    } finally {
      if (!viewSignal.aborted) loading.value = false;
    }
  }

  function selectRoom(room: Room) {
    if (target.value?.kind === "room" && target.value.id === room.name) return;
    roomName.value = room.name;
    systemEvents.value = [];
    target.value = { kind: "room", id: room.name };
    void refreshView();
  }

  function selectConversation(conversation: Conversation) {
    if (
      target.value?.kind === "conversation" &&
      target.value.id === conversation.id
    )
      return;
    target.value = { kind: "conversation", id: conversation.id };
    void refreshView();
  }

  async function openConversation(user: User) {
    if (openingPeer.value || user.id === guest.userId) return;
    const existing = conversationList.value.find(
      (conversation) => conversation.peer.id === user.id,
    );
    if (existing) {
      selectConversation(existing);
      return;
    }
    openingPeer.value = true;
    try {
      const conversation = await chatApi.openConversation(user.id, signal);
      signal.throwIfAborted();
      conversations.set(conversation.id, conversation);
      selectConversation(conversation);
      refreshDirectory();
    } catch (error) {
      report(error, "Could not open this private chat.");
    } finally {
      openingPeer.value = false;
    }
  }

  async function loadOlder() {
    const active = target.value;
    const viewSignal = viewRequest?.signal;
    if (!active || !viewSignal || olderLoading.value) return;
    olderLoading.value = true;
    try {
      await history.loadOlder(active, viewSignal);
    } catch (error) {
      if (!viewSignal.aborted)
        report(error, "Could not load earlier messages.");
    } finally {
      if (!viewSignal.aborted) olderLoading.value = false;
    }
  }

  function scheduleRead() {
    if (
      signal.aborted ||
      markingRead ||
      loading.value ||
      readTimer ||
      target.value?.kind !== "conversation" ||
      document.visibilityState !== "visible"
    )
      return;
    readTimer = setTimeout(() => {
      readTimer = undefined;
      void markRead();
    }, 250);
  }

  async function markRead() {
    const conversation = activeConversation.value;
    const last = timeline.value?.messages.at(-1);
    if (
      !conversation ||
      !last ||
      loading.value ||
      document.visibilityState !== "visible" ||
      (conversation.lastReadMessageId &&
        compareMessageIds(last.id, conversation.lastReadMessageId) <= 0)
    )
      return;
    markingRead = true;
    let updated = false;
    try {
      const state = await chatApi.markRead(conversation.id, last.id, signal);
      const current = conversations.get(conversation.id);
      if (
        current &&
        state.lastReadMessageId &&
        (!current.lastReadMessageId ||
          compareMessageIds(
            state.lastReadMessageId,
            current.lastReadMessageId,
          ) >= 0)
      ) {
        conversations.set(conversation.id, { ...current, ...state });
      }
      updated = true;
      refreshDirectory();
    } catch (error) {
      report(error, "Could not update the read status.");
    } finally {
      markingRead = false;
      if (updated) scheduleRead();
    }
  }

  function clearSendTimer(id: string) {
    clearTimeout(sendTimers.get(id));
    sendTimers.delete(id);
  }

  function sendQueued() {
    const active = target.value;
    const message = activePending.value;
    if (
      !ready.value ||
      !connected ||
      !connection ||
      !active ||
      message?.state !== "queued"
    )
      return;
    message.state = "sending";
    try {
      connection.send(active, message.id, message.content);
      sendTimers.set(
        message.id,
        setTimeout(() => {
          message.state = "failed";
          message.error = "No confirmation received.";
          sendTimers.delete(message.id);
        }, 10000),
      );
    } catch {
      message.state = "failed";
      message.error = "Connection interrupted.";
    }
  }

  function send(content: string) {
    if (!target.value || !ready.value || activePending.value || !content.trim())
      return false;
    pending.set(targetPath(target.value), {
      id: crypto.randomUUID(),
      content,
      state: "queued",
    });
    sendQueued();
    return true;
  }

  function retrySend() {
    if (!ready.value || activePending.value?.state !== "failed") return;
    activePending.value.state = "queued";
    sendQueued();
  }

  function discardSend() {
    if (target.value && activePending.value?.state === "failed")
      pending.delete(targetPath(target.value));
  }

  function receive(event: ChatEvent) {
    people.receive(event);
    switch (event.type) {
      case "mafia.changed":
        if (
          target.value?.kind === "room" &&
          target.value.id === event.data.roomName
        )
          void mafia.refresh();
        break;
      case "message.created":
      case "message.ack": {
        const message =
          event.type === "message.created" ? event.data : event.data.message;
        if (event.type === "message.ack") {
          const id = event.data.clientMessageId;
          clearSendTimer(id);
          for (const [key, queued] of pending)
            if (queued.id === id) pending.delete(key);
        }
        history.receive(message);
        if (message.conversationId) refreshDirectory();
        scheduleRead();
        break;
      }
      case "conversation.read":
        refreshDirectory();
        break;
      case "command.error":
        for (const message of pending.values()) {
          if (message.id !== event.data.clientMessageId) continue;
          clearSendTimer(message.id);
          message.state = "failed";
          message.error = event.data.message;
          return;
        }
        break;
      case "room.member.joined":
      case "room.member.left":
        if (event.data.roomName === roomName.value) {
          systemEvents.value = [...systemEvents.value.slice(-49), event];
        }
        break;
    }
  }

  onMounted(() => {
    connection = createChatConnection({
      connected() {
        connected = true;
        connectionState.value = "Online";
        people.resetRevisions();
        void refreshView();
        refreshDirectory();
      },
      disconnected() {
        connected = false;
        connectionState.value = "Reconnecting";
        ready.value = false;
        for (const message of pending.values()) {
          if (message.state !== "sending") continue;
          clearSendTimer(message.id);
          message.state = "queued";
        }
      },
      expired: expire,
      event: receive,
    });
    people.tick();
    tick = setInterval(() => {
      people.tick();
      if (Date.parse(guest.expiresAt) <= Date.now()) expire();
    }, 1000);
    document.addEventListener("visibilitychange", scheduleRead);
    void loadWorkspace();
  });

  onScopeDispose(() => {
    lifetime.abort();
    viewRequest?.abort();
    connection?.stop();
    clearInterval(tick);
    clearTimeout(readTimer);
    clearTimeout(directoryTimer);
    for (const timer of sendTimers.values()) clearTimeout(timer);
    if (import.meta.client)
      document.removeEventListener("visibilitychange", scheduleRead);
  });

  watch([loading, () => activeConversation.value?.id], scheduleRead);

  return {
    rooms,
    roomName,
    target,
    timeline,
    activeConversation,
    conversationList,
    connectionState,
    ready,
    loading,
    olderLoading,
    problem,
    openingPeer,
    activePending,
    systemEvents,
    mafia,
    ...people,
    selectRoom,
    selectConversation,
    openConversation,
    loadOlder,
    send,
    retrySend,
    discardSend,
    refresh() {
      if (target.value) {
        refreshDirectory();
        void refreshView();
      } else {
        void loadWorkspace();
      }
    },
  };
}

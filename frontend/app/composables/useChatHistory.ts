import {
  chatApi,
  targetPath,
  type ChatMessage,
  type ChatTarget,
} from "~/services/chat-api";

export function compareMessageIds(left: string, right: string) {
  return left.length - right.length || left.localeCompare(right);
}

interface Timeline {
  messages: ChatMessage[];
  cursor?: string;
  initialized: boolean;
  hasOlder: boolean;
}

export function useChatHistory() {
  const timelines = reactive(new Map<string, Timeline>());

  function timeline(target: ChatTarget) {
    const key = targetPath(target);
    if (!timelines.has(key)) {
      timelines.set(key, { messages: [], initialized: false, hasOlder: false });
    }
    return timelines.get(key)!;
  }

  function merge(state: Timeline, incoming: ChatMessage[]) {
    if (!incoming.length) return;
    const messages = new Map(
      state.messages.map((message) => [message.id, message]),
    );
    for (const message of incoming) messages.set(message.id, message);
    state.messages = Array.from(messages.values()).sort((a, b) =>
      compareMessageIds(a.id, b.id),
    );
  }

  function receive(message: ChatMessage) {
    const target: ChatTarget | undefined = message.conversationId
      ? { kind: "conversation", id: message.conversationId }
      : message.roomName
        ? { kind: "room", id: message.roomName }
        : undefined;
    if (target) merge(timeline(target), [message]);
  }

  async function synchronize(target: ChatTarget, signal: AbortSignal) {
    const state = timeline(target);
    if (!state.initialized || state.cursor === undefined) {
      const page = await chatApi.history(target, signal);
      signal.throwIfAborted();
      merge(state, page.items);
      state.cursor = page.items.at(-1)?.id;
      state.hasOlder = page.hasMore;
      state.initialized = true;
      return;
    }
    let hasMore = true;
    while (hasMore) {
      const page = await chatApi.history(target, signal, "after", state.cursor);
      signal.throwIfAborted();
      merge(state, page.items);
      const last = page.items.at(-1);
      if (!last) break;
      state.cursor = last.id;
      hasMore = page.hasMore;
    }
  }

  async function loadOlder(target: ChatTarget, signal: AbortSignal) {
    const state = timeline(target);
    const first = state.messages[0];
    if (!first || !state.hasOlder) return;
    const page = await chatApi.history(target, signal, "before", first.id);
    signal.throwIfAborted();
    merge(state, page.items);
    state.hasOlder = page.hasMore;
  }

  return {
    getTimeline: (target: ChatTarget) => timelines.get(targetPath(target)),
    receive,
    synchronize,
    loadOlder,
  };
}

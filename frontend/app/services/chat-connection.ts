import { Client, type IMessage, type StompSubscription } from "@stomp/stompjs";
import {
  chatApi,
  isUnauthorized,
  targetPath,
  type ChatTarget,
} from "./chat-api";
import { parseChatEvent, type ChatEvent } from "./chat-events";

interface ConnectionCallbacks {
  connected: () => void;
  disconnected: () => void;
  expired: () => void;
  event: (event: ChatEvent) => void;
}

export function createChatConnection(callbacks: ConnectionCallbacks) {
  const url = new URL("/ws", window.location.href);
  url.protocol = url.protocol === "https:" ? "wss:" : "ws:";
  const client = new Client({
    brokerURL: url.href,
    reconnectDelay: 2500,
    connectionTimeout: 8000,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
  });
  let room:
    | { name: string; subscription: StompSubscription; selected: boolean }
    | undefined;
  let stopped = false;
  let retry: ReturnType<typeof setTimeout> | undefined;
  const lifetime = new AbortController();
  const commands = new Map<string, { complete: (error?: Error) => void }>();

  function failCommands() {
    for (const command of commands.values())
      command.complete(new Error("Connection interrupted."));
  }

  function receive(frame: IMessage) {
    const event = parseChatEvent(frame.body);
    if (!event || stopped) return;
    if (event.type === "sync.ready" || event.type === "room.selected") {
      commands.get(event.data.requestId)?.complete();
    } else if (event.type === "command.error" && event.data.requestId) {
      commands
        .get(event.data.requestId)
        ?.complete(new Error(event.data.message));
    } else {
      callbacks.event(event);
    }
  }

  client.beforeConnect = async () => {
    try {
      await chatApi.current(lifetime.signal);
      client.connectHeaders = await chatApi.csrfHeaders(lifetime.signal);
    } catch (error) {
      await client.deactivate();
      if (stopped) return;
      if (isUnauthorized(error)) callbacks.expired();
      else {
        callbacks.disconnected();
        retry = setTimeout(() => client.activate(), client.reconnectDelay);
      }
    }
  };
  client.onConnect = () => {
    if (stopped) return;
    client.subscribe("/user/queue/events", receive);
    callbacks.connected();
  };
  client.onStompError = () => client.forceDisconnect();
  client.onWebSocketClose = () => {
    room = undefined;
    failCommands();
    if (!stopped) callbacks.disconnected();
  };

  function command(destination: string) {
    const requestId = crypto.randomUUID();
    return new Promise<void>((resolve, reject) => {
      const timeout = setTimeout(
        () => complete(new Error("The server did not respond.")),
        8000,
      );
      function complete(error?: Error) {
        clearTimeout(timeout);
        commands.delete(requestId);
        if (error) reject(error);
        else resolve();
      }
      commands.set(requestId, { complete });
      try {
        client.publish({ destination, body: JSON.stringify({ requestId }) });
      } catch {
        complete(new Error("Connection interrupted."));
      }
    });
  }

  return {
    start: () => client.activate(),
    stop() {
      stopped = true;
      lifetime.abort();
      clearTimeout(retry);
      failCommands();
      void client.deactivate({ force: true });
    },
    async synchronize(roomName: string) {
      if (!client.connected) throw new Error("Connection interrupted.");
      if (room?.name !== roomName) {
        room?.subscription.unsubscribe();
        room = {
          name: roomName,
          subscription: client.subscribe(`/topic/rooms/${roomName}`, receive),
          selected: false,
        };
      }
      const current = room;
      if (!current.selected) {
        await Promise.all([
          command(`/app/rooms/${roomName}/select`),
          command("/app/sync"),
        ]);
        current.selected = true;
      } else {
        await command("/app/sync");
      }
    },
    send(target: ChatTarget, clientMessageId: string, content: string) {
      client.publish({
        destination: `/app${targetPath(target)}/messages`,
        body: JSON.stringify({ clientMessageId, content }),
      });
    },
  };
}

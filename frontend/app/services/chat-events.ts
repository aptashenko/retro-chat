import type { ChatMessage, GuestPresence, User } from "./chat-api";

type RoomEvent = {
  roomName: string;
  user: User;
  at: string;
  totalCount: number;
  revision: number;
};

export type ChatEvent =
  | { type: "message.created"; data: ChatMessage }
  | {
      type: "message.ack";
      data: { clientMessageId: string; message: ChatMessage };
    }
  | {
      type: "presence.changed";
      data: GuestPresence & { active: boolean; revision: number };
    }
  | { type: "room.member.joined" | "room.member.left"; data: RoomEvent }
  | { type: "conversation.read"; data: { conversationId: string } }
  | {
      type: "sync.ready" | "room.selected" | "mafia.ack";
      data: { requestId: string };
    }
  | { type: "mafia.changed"; data: { roomName: string } }
  | {
      type: "command.error";
      data: { requestId?: string; clientMessageId?: string; message: string };
    };

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function isUser(value: unknown): value is User {
  return (
    isRecord(value) &&
    typeof value.id === "string" &&
    typeof value.nickname === "string"
  );
}

function isMessage(value: unknown): value is ChatMessage {
  if (
    !isRecord(value) ||
    typeof value.id !== "string" ||
    !/^[1-9]\d*$/.test(value.id)
  )
    return false;
  return (
    (typeof value.roomName === "string" ||
      typeof value.conversationId === "string") &&
    isUser(value.sender) &&
    typeof value.content === "string" &&
    typeof value.createdAt === "string"
  );
}

export function parseChatEvent(body: string): ChatEvent | undefined {
  let event: unknown;
  try {
    event = JSON.parse(body);
  } catch {
    return;
  }
  if (!isRecord(event) || !isRecord(event.data)) return;
  const { type, data } = event;
  switch (type) {
    case "message.created":
      if (isMessage(data)) return { type, data };
      break;
    case "message.ack":
      if (typeof data.clientMessageId === "string" && isMessage(data.message)) {
        return {
          type,
          data: {
            clientMessageId: data.clientMessageId,
            message: data.message,
          },
        };
      }
      break;
    case "sync.ready":
    case "room.selected":
    case "mafia.ack":
      if (typeof data.requestId === "string")
        return { type, data: { requestId: data.requestId } };
      break;
    case "mafia.changed":
      if (typeof data.roomName === "string")
        return { type, data: { roomName: data.roomName } };
      break;
    case "command.error":
      if (typeof data.message === "string") {
        return {
          type,
          data: {
            message: data.message,
            requestId:
              typeof data.requestId === "string" ? data.requestId : undefined,
            clientMessageId:
              typeof data.clientMessageId === "string"
                ? data.clientMessageId
                : undefined,
          },
        };
      }
      break;
    case "presence.changed":
      if (
        isUser(data.user) &&
        (data.status === "ONLINE" || data.status === "OFFLINE") &&
        typeof data.active === "boolean" &&
        typeof data.expiresAt === "string" &&
        typeof data.revision === "number"
      ) {
        return {
          type,
          data: {
            ...data.user,
            status: data.status,
            active: data.active,
            expiresAt: data.expiresAt,
            revision: data.revision,
          },
        };
      }
      break;
    case "room.member.joined":
    case "room.member.left":
      if (
        typeof data.roomName === "string" &&
        isUser(data.user) &&
        typeof data.at === "string" &&
        typeof data.totalCount === "number" &&
        typeof data.revision === "number"
      ) {
        return {
          type,
          data: {
            roomName: data.roomName,
            user: data.user,
            at: data.at,
            totalCount: data.totalCount,
            revision: data.revision,
          },
        };
      }
      break;
    case "conversation.read":
      if (typeof data.conversationId === "string") {
        return { type, data: { conversationId: data.conversationId } };
      }
  }
}

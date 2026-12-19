export interface Guest {
  userId: string;
  nickname: string;
  expiresAt: string;
}

export interface Room {
  name: string;
  description: string;
  mafiaEnabled: boolean;
}

export interface User {
  id: string;
  nickname: string;
}

export interface GuestPresence extends User {
  status: "ONLINE" | "OFFLINE";
  expiresAt: string;
}

export type ChatTarget = { kind: "room" | "conversation"; id: string };

export interface ChatMessage {
  id: string;
  sender: User;
  content: string;
  createdAt: string;
  roomName?: string;
  conversationId?: string;
}

export interface MafiaLine {
  id: number;
  at: string;
  text: string;
}

export interface MafiaView {
  phase: "IDLE" | "LOBBY" | "NIGHT" | "DAY" | "FINISHED";
  round: number;
  turn: string | null;
  deadline: string | null;
  players: { nickname: string; alive: boolean }[];
  role: "MAFIA" | "TOWN" | null;
  canJoin: boolean;
  canStart: boolean;
  canLeave: boolean;
  voteTargets: string[];
  lines: MafiaLine[];
}

export interface ReadState {
  lastReadMessageId: string | null;
  unreadCount: number;
}

export interface Conversation extends ReadState {
  id: string;
  peer: User;
  lastMessage: ChatMessage | null;
}

interface Page<T> {
  items: T[];
  nextCursor: string | null;
}

interface PresencePage<T> extends Page<T> {
  revision: number;
}

interface HistoryPage {
  items: ChatMessage[];
  hasMore: boolean;
}

export class ChatApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

export function errorMessage(error: unknown, fallback: string) {
  return error instanceof ChatApiError ? error.message : fallback;
}

export function isUnauthorized(error: unknown) {
  return error instanceof ChatApiError && error.status === 401;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`/api/v1${path}`, {
    credentials: "same-origin",
    cache: "no-store",
    ...init,
  });
  if (!response.ok) {
    const body: unknown = await response.json().catch(() => null);
    const detail = body && typeof body === "object" ? body : {};
    throw new ChatApiError(
      response.status,
      "code" in detail && typeof detail.code === "string" ? detail.code : "",
      "message" in detail && typeof detail.message === "string"
        ? detail.message
        : "The server could not complete the request.",
    );
  }
  return response.status === 204 ? (undefined as T) : response.json();
}

async function csrfHeaders(
  signal?: AbortSignal,
): Promise<Record<string, string>> {
  const { headerName, token } = await request<{
    headerName: string;
    token: string;
  }>("/csrf", { signal });
  return { [headerName]: token };
}

async function mutate<T>(
  path: string,
  method: string,
  signal?: AbortSignal,
  body?: object,
) {
  const headers = await csrfHeaders(signal);
  return request<T>(path, {
    method,
    signal,
    headers: body
      ? { ...headers, "Content-Type": "application/json" }
      : headers,
    body: body && JSON.stringify(body),
  });
}

function withQuery(path: string, name: string, value?: string | null) {
  return value == null
    ? path
    : `${path}?${new URLSearchParams({ [name]: value })}`;
}

export function targetPath(target: ChatTarget) {
  const base = target.kind === "room" ? "rooms" : "conversations";
  return `/${base}/${encodeURIComponent(target.id)}`;
}

export const chatApi = {
  csrfHeaders,
  current: (signal?: AbortSignal) =>
    request<Guest>("/sessions/current", { signal }),
  login: (nickname: string, signal?: AbortSignal) =>
    mutate<Guest>("/sessions", "POST", signal, { nickname }),
  logout: (signal?: AbortSignal) =>
    mutate<undefined>("/sessions/current", "DELETE", signal),
  rooms: (signal: AbortSignal) => request<Room[]>("/rooms", { signal }),
  mafia: (room: string, signal: AbortSignal) =>
    request<MafiaView>(`/rooms/${encodeURIComponent(room)}/mafia`, { signal }),
  history: (
    target: ChatTarget,
    signal: AbortSignal,
    direction = "before",
    id?: string,
  ) =>
    request<HistoryPage>(
      withQuery(`${targetPath(target)}/messages`, direction, id),
      { signal },
    ),
  presence: (signal: AbortSignal, cursor: string | null) =>
    request<PresencePage<GuestPresence>>(
      withQuery("/presence", "cursor", cursor),
      { signal },
    ),
  members: (room: string, signal: AbortSignal, cursor: string | null) =>
    request<PresencePage<User> & { totalCount: number }>(
      withQuery(
        `${targetPath({ kind: "room", id: room })}/members`,
        "cursor",
        cursor,
      ),
      { signal },
    ),
  conversations: (signal: AbortSignal, cursor: string | null) =>
    request<Page<Conversation>>(withQuery("/conversations", "cursor", cursor), {
      signal,
    }),
  openConversation: (peerUserId: string, signal: AbortSignal) =>
    mutate<Conversation>("/conversations", "POST", signal, { peerUserId }),
  markRead: (id: string, throughMessageId: string, signal: AbortSignal) =>
    mutate<ReadState>(
      `${targetPath({ kind: "conversation", id })}/read`,
      "PATCH",
      signal,
      {
        throughMessageId,
      },
    ),
};

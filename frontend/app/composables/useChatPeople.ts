import { chatApi, type GuestPresence, type User } from "~/services/chat-api";
import type { ChatEvent } from "~/services/chat-events";

type GuestEvent = Extract<ChatEvent, { type: "presence.changed" }>;
type MemberEvent = Extract<
  ChatEvent,
  { type: "room.member.joined" | "room.member.left" }
>;

export function useChatPeople() {
  const guests = shallowRef(new Map<string, GuestPresence>());
  const members = shallowRef(new Map<string, User>());
  const memberCount = ref(0);
  const now = ref(0);
  let guestRevision = -1;
  let memberRevision = -1;
  let currentRoom = "";
  let guestChanges: GuestEvent[] | undefined;
  let memberChanges: MemberEvent[] | undefined;

  const activeGuests = computed(() =>
    Array.from(guests.value.values())
      .filter((guest) => Date.parse(guest.expiresAt) > now.value)
      .sort((a, b) => a.nickname.localeCompare(b.nickname)),
  );
  const roomMembers = computed(() =>
    Array.from(members.value.values()).sort((a, b) =>
      a.nickname.localeCompare(b.nickname),
    ),
  );

  function applyGuest(event: GuestEvent) {
    const { active, revision, ...presence } = event.data;
    if (revision <= guestRevision) return;
    guestRevision = revision;
    const next = new Map(guests.value);
    if (active) next.set(presence.id, presence);
    else next.delete(presence.id);
    guests.value = next;
  }

  function applyMember(event: MemberEvent) {
    const { user, revision, totalCount } = event.data;
    if (revision <= memberRevision) return;
    memberRevision = revision;
    memberCount.value = totalCount;
    const next = new Map(members.value);
    if (event.type === "room.member.joined") next.set(user.id, user);
    else next.delete(user.id);
    members.value = next;
  }

  function receive(event: ChatEvent) {
    if (event.type === "presence.changed") {
      if (guestChanges) guestChanges.push(event);
      else applyGuest(event);
    }
    if (
      (event.type === "room.member.joined" ||
        event.type === "room.member.left") &&
      event.data.roomName === currentRoom
    ) {
      if (memberChanges) memberChanges.push(event);
      else applyMember(event);
    }
  }

  async function loadGuests(signal: AbortSignal) {
    const queued: GuestEvent[] = [];
    guestChanges = queued;
    try {
      const next = new Map<string, GuestPresence>();
      let firstRevision: number | undefined;
      let cursor: string | null = null;
      do {
        const page = await chatApi.presence(signal, cursor);
        firstRevision ??= page.revision;
        for (const guest of page.items) next.set(guest.id, guest);
        cursor = page.nextCursor;
      } while (cursor);
      signal.throwIfAborted();
      if (guestChanges !== queued) return;
      guests.value = next;
      guestRevision = firstRevision ?? -1;
    } finally {
      if (guestChanges === queued) {
        guestChanges = undefined;
        for (const event of queued) applyGuest(event);
      }
    }
  }

  async function loadMembers(room: string, signal: AbortSignal) {
    if (currentRoom !== room) {
      members.value = new Map();
      memberCount.value = 0;
      memberRevision = -1;
      currentRoom = room;
    }
    const queued: MemberEvent[] = [];
    memberChanges = queued;
    try {
      const next = new Map<string, User>();
      let firstRevision: number | undefined;
      let total = 0;
      let cursor: string | null = null;
      do {
        const page = await chatApi.members(room, signal, cursor);
        firstRevision ??= page.revision;
        total = page.totalCount;
        for (const member of page.items) next.set(member.id, member);
        cursor = page.nextCursor;
      } while (cursor);
      signal.throwIfAborted();
      if (memberChanges !== queued) return;
      members.value = next;
      memberCount.value = total;
      memberRevision = firstRevision ?? -1;
    } finally {
      if (memberChanges === queued) {
        memberChanges = undefined;
        for (const event of queued) applyMember(event);
      }
    }
  }

  function resetRevisions() {
    guestRevision = -1;
    memberRevision = -1;
  }

  return {
    activeGuests,
    roomMembers,
    memberCount,
    loadGuests,
    loadMembers,
    receive,
    resetRevisions,
    tick: () => {
      now.value = Date.now();
    },
  };
}

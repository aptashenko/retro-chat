package io.retrochat.presence;

import io.retrochat.auth.GuestProfile;
import io.retrochat.auth.GuestSessionService;
import io.retrochat.common.UuidCursor;
import io.retrochat.room.RoomService;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
class PresenceQueries {
  private static final int PAGE_SIZE = 50;
  private static final String INVALID_CURSOR_MESSAGE = "Invalid presence cursor.";

  private final GuestSessionService guests;
  private final RoomService rooms;
  private final PresenceRegistry presence;

  PresenceQueries(GuestSessionService guests, RoomService rooms, PresenceRegistry presence) {
    this.guests = guests;
    this.rooms = rooms;
    this.presence = presence;
  }

  PresencePage activeGuests(String cursor) {
    long revision = presence.revision();
    var matches =
        guests.activeProfilesAfter(
            UuidCursor.decode(cursor, INVALID_CURSOR_MESSAGE), PAGE_SIZE + 1);
    var page = matches.subList(0, Math.min(matches.size(), PAGE_SIZE));
    Set<UUID> ids = page.stream().map(GuestProfile::id).collect(Collectors.toSet());
    Set<UUID> online = presence.onlineAmong(ids);
    var items =
        page.stream()
            .map(
                profile ->
                    new GuestView(
                        profile.id(),
                        profile.nickname(),
                        online.contains(profile.id())
                            ? PresenceRegistry.Status.ONLINE
                            : PresenceRegistry.Status.OFFLINE,
                        profile.lastSeenAt(),
                        profile.expiresAt()))
            .toList();
    String nextCursor = matches.size() > PAGE_SIZE ? UuidCursor.encode(page.getLast().id()) : null;
    return new PresencePage(items, nextCursor, revision);
  }

  RoomPage roomMembers(String room, String cursor) {
    rooms.requireId(room);
    var snapshot =
        presence.roomMembers(
            room, UuidCursor.decode(cursor, INVALID_CURSOR_MESSAGE), PAGE_SIZE + 1);
    var members = snapshot.items();
    var page = members.subList(0, Math.min(members.size(), PAGE_SIZE));
    String nextCursor = members.size() > PAGE_SIZE ? UuidCursor.encode(page.getLast().id()) : null;
    return new RoomPage(page, nextCursor, snapshot.totalCount(), snapshot.revision());
  }

  record GuestView(
      UUID id,
      String nickname,
      PresenceRegistry.Status status,
      Instant lastSeenAt,
      Instant expiresAt) {}

  record PresencePage(List<GuestView> items, String nextCursor, long revision) {}

  record RoomPage(
      List<PresenceRegistry.Member> items, String nextCursor, int totalCount, long revision) {}
}

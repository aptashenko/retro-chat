package io.retrochat.presence;

import io.retrochat.auth.GuestProfile;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class PresenceRegistry {
  private static final Comparator<UUID> ID_ORDER = Comparator.comparing(UUID::toString);

  private final Clock clock;
  private final Map<String, ConnectedGuest> sockets = new HashMap<>();
  private final List<Change> pending = new ArrayList<>();
  private long revision;

  public PresenceRegistry(Clock clock) {
    this.clock = clock;
  }

  public synchronized void opened(GuestProfile profile) {
    Instant now = clock.instant();
    if (now.isBefore(profile.expiresAt()) && !hasGuest(profile.id())) {
      changePresence(profile, Status.OFFLINE, true, now, false);
    }
  }

  public synchronized void connected(String sessionId, GuestProfile profile) {
    Instant now = clock.instant();
    if (!now.isBefore(profile.expiresAt()) || sockets.containsKey(sessionId)) {
      return;
    }
    boolean wasOnline = hasGuest(profile.id());
    sockets.put(sessionId, new ConnectedGuest(profile));
    if (!wasOnline) {
      changePresence(profile, Status.ONLINE, true, now, false);
    }
  }

  public synchronized boolean selectRoom(String sessionId, String room) {
    Instant now = clock.instant();
    ConnectedGuest guest = sockets.get(sessionId);
    if (guest == null || !now.isBefore(guest.profile.expiresAt())) {
      return false;
    }
    String previousRoom = guest.room;
    if (room.equals(previousRoom)) {
      return true;
    }
    boolean wasInRoom = hasRoomGuest(guest.profile.id(), room);
    guest.room = room;
    leaveRoomIfLast(guest, previousRoom, now);
    if (!wasInRoom) {
      changeRoom("room.member.joined", room, guest.profile, now);
    }
    return true;
  }

  public synchronized String selectedRoom(String sessionId) {
    ConnectedGuest guest = sockets.get(sessionId);
    return guest == null ? null : guest.room;
  }

  public synchronized void disconnected(String sessionId, boolean announceOffline) {
    ConnectedGuest guest = sockets.remove(sessionId);
    if (guest == null) {
      return;
    }
    Instant now = clock.instant();
    leaveRoomIfLast(guest, guest.room, now);
    if (announceOffline && !hasGuest(guest.profile.id())) {
      changePresence(
          guest.profile, Status.OFFLINE, now.isBefore(guest.profile.expiresAt()), now, true);
    }
  }

  public synchronized void revoked(GuestProfile profile) {
    changePresence(profile, Status.OFFLINE, false, clock.instant(), false);
  }

  public synchronized long revision() {
    return revision;
  }

  synchronized Set<UUID> onlineAmong(Collection<UUID> ids) {
    Instant now = clock.instant();
    return sockets.values().stream()
        .filter(
            guest -> now.isBefore(guest.profile.expiresAt()) && ids.contains(guest.profile.id()))
        .map(guest -> guest.profile.id())
        .collect(Collectors.toUnmodifiableSet());
  }

  synchronized RoomSnapshot roomMembers(String room, UUID cursor, int limit) {
    var members = currentMembers(room, clock.instant());
    var remaining = cursor == null ? members : members.tailMap(cursor, false);
    return new RoomSnapshot(
        remaining.values().stream().limit(limit).toList(), members.size(), revision);
  }

  synchronized List<Change> drainChanges() {
    List<Change> changes = List.copyOf(pending);
    pending.clear();
    return changes;
  }

  private boolean hasGuest(UUID id) {
    return sockets.values().stream().anyMatch(guest -> guest.profile.id().equals(id));
  }

  private boolean hasRoomGuest(UUID id, String room) {
    return sockets.values().stream()
        .anyMatch(guest -> guest.profile.id().equals(id) && room.equals(guest.room));
  }

  private void leaveRoomIfLast(ConnectedGuest guest, String room, Instant now) {
    if (room != null && !hasRoomGuest(guest.profile.id(), room)) {
      changeRoom("room.member.left", room, guest.profile, now);
    }
  }

  private void changeRoom(String type, String room, GuestProfile profile, Instant now) {
    var data =
        new RoomChange(room, member(profile), now, currentMembers(room, now).size(), ++revision);
    pending.add(new RoomNotification(type, data));
  }

  private void changePresence(
      GuestProfile profile, Status status, boolean active, Instant at, boolean updateLastSeen) {
    var data =
        new PresenceChange(member(profile), status, active, profile.expiresAt(), at, ++revision);
    pending.add(new GuestNotification(data, updateLastSeen));
  }

  private TreeMap<UUID, Member> currentMembers(String room, Instant now) {
    var members = new TreeMap<UUID, Member>(ID_ORDER);
    for (ConnectedGuest guest : sockets.values()) {
      if (room.equals(guest.room) && now.isBefore(guest.profile.expiresAt())) {
        members.put(guest.profile.id(), member(guest.profile));
      }
    }
    return members;
  }

  private static Member member(GuestProfile profile) {
    return new Member(profile.id(), profile.nickname());
  }

  private static final class ConnectedGuest {
    private final GuestProfile profile;
    private String room;

    private ConnectedGuest(GuestProfile profile) {
      this.profile = profile;
    }
  }

  public enum Status {
    ONLINE,
    OFFLINE
  }

  public record Member(UUID id, String nickname) {}

  record RoomSnapshot(List<Member> items, int totalCount, long revision) {}

  sealed interface Change permits RoomNotification, GuestNotification {}

  record RoomNotification(String type, RoomChange data) implements Change {}

  record GuestNotification(PresenceChange data, boolean updateLastSeen) implements Change {}

  record RoomChange(String roomName, Member user, Instant at, int totalCount, long revision) {}

  record PresenceChange(
      Member user, Status status, boolean active, Instant expiresAt, Instant at, long revision) {}
}

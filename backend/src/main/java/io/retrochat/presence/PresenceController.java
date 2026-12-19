package io.retrochat.presence;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PresenceController {
  private final PresenceQueries queries;

  PresenceController(PresenceQueries queries) {
    this.queries = queries;
  }

  @GetMapping("/api/v1/presence")
  PresenceQueries.PresencePage activeGuests(@RequestParam(required = false) String cursor) {
    return queries.activeGuests(cursor);
  }

  @GetMapping("/api/v1/rooms/{room}/members")
  PresenceQueries.RoomPage roomMembers(
      @PathVariable String room, @RequestParam(required = false) String cursor) {
    return queries.roomMembers(room, cursor);
  }
}

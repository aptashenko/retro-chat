package io.retrochat.room;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/rooms")
class RoomController {
  private final RoomService rooms;

  RoomController(RoomService rooms) {
    this.rooms = rooms;
  }

  @GetMapping
  List<RoomService.RoomView> list() {
    return rooms.list();
  }
}

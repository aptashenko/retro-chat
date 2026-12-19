package io.retrochat.message;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RoomMessageController {
  private final MessageService messages;

  RoomMessageController(MessageService messages) {
    this.messages = messages;
  }

  @GetMapping("/api/v1/rooms/{name}/messages")
  MessageService.HistoryPage history(
      @PathVariable String name,
      @RequestParam(required = false) String before,
      @RequestParam(required = false) String after) {
    return messages.history(name, before, after);
  }
}

package io.retrochat.conversation;

import io.retrochat.auth.GuestSession;
import io.retrochat.message.MessageService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/conversations")
class ConversationController {
  private final ConversationService conversations;
  private final MessageService messages;

  ConversationController(ConversationService conversations, MessageService messages) {
    this.conversations = conversations;
    this.messages = messages;
  }

  @GetMapping
  ConversationService.ConversationPage list(
      @AuthenticationPrincipal GuestSession guest, @RequestParam(required = false) String cursor) {
    return conversations.list(guest.userId(), cursor);
  }

  @PostMapping
  ResponseEntity<ConversationService.ConversationView> open(
      @AuthenticationPrincipal GuestSession guest, @Valid @RequestBody OpenRequest request) {
    var opened = conversations.open(guest, request.peerUserId());
    HttpStatus status = opened.created() ? HttpStatus.CREATED : HttpStatus.OK;
    return ResponseEntity.status(status).body(opened.conversation());
  }

  @GetMapping("/{id}/messages")
  MessageService.HistoryPage history(
      @AuthenticationPrincipal GuestSession guest,
      @PathVariable UUID id,
      @RequestParam(required = false) String before,
      @RequestParam(required = false) String after) {
    return messages.conversationHistory(guest.userId(), id, before, after);
  }

  @PatchMapping("/{id}/read")
  ConversationService.ReadState markRead(
      @AuthenticationPrincipal GuestSession guest,
      @PathVariable UUID id,
      @Valid @RequestBody ReadRequest request) {
    return conversations.markRead(guest, id, request.throughMessageId());
  }

  record OpenRequest(@NotNull UUID peerUserId) {}

  record ReadRequest(@NotNull String throughMessageId) {}
}

package io.retrochat.mafia;

import io.retrochat.auth.GuestSession;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MafiaController {
  private final MafiaService mafia;

  MafiaController(MafiaService mafia) {
    this.mafia = mafia;
  }

  @GetMapping("/api/v1/rooms/{room}/mafia")
  ResponseEntity<MafiaGame.View> view(
      @PathVariable String room, @AuthenticationPrincipal GuestSession guest) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(mafia.view(room, guest));
  }
}

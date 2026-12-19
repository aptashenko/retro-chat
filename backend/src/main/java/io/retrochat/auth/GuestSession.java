package io.retrochat.auth;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

public record GuestSession(UUID userId, Instant expiresAt) implements Principal {
  @Override
  public String getName() {
    return userId.toString();
  }
}

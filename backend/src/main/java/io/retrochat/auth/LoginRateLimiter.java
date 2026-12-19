package io.retrochat.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

final class LoginRateLimiter {
  private static final Duration WINDOW = Duration.ofMinutes(1);
  private static final int MAX_ADDRESSES = 10_000;

  private final Clock clock;
  private final int attemptLimit;
  private final Map<String, Window> addresses = new HashMap<>();
  private Instant nextCleanup = Instant.MIN;

  LoginRateLimiter(Clock clock, int attemptLimit) {
    if (attemptLimit < 1) {
      throw new IllegalArgumentException("The login attempt limit must be positive");
    }
    this.clock = clock;
    this.attemptLimit = attemptLimit;
  }

  synchronized long retryAfter(String address) {
    Instant now = clock.instant();
    if (!now.isBefore(nextCleanup)) {
      addresses.values().removeIf(window -> !now.isBefore(window.endsAt()));
      nextCleanup = now.plus(WINDOW);
    }

    Window window = addresses.get(address);
    if (window == null && addresses.size() >= MAX_ADDRESSES) {
      return WINDOW.toSeconds();
    }
    if (window == null || !now.isBefore(window.endsAt())) {
      addresses.put(address, new Window(now.plus(WINDOW), 1));
      return 0;
    }
    if (window.attempts() == attemptLimit) {
      return Math.max(1, (Duration.between(now, window.endsAt()).toMillis() + 999) / 1000);
    }
    addresses.put(address, new Window(window.endsAt(), window.attempts() + 1));
    return 0;
  }

  private record Window(Instant endsAt, int attempts) {}
}

package io.retrochat.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class LoginRateLimiterTest {
  @Test
  void limitsAttemptsAndReopensTheWindowAtItsBoundary() {
    Clock clock = mock(Clock.class);
    Instant start = Instant.parse("2026-01-01T00:00:00Z");
    when(clock.instant()).thenReturn(start);
    var limiter = new LoginRateLimiter(clock, 5);

    for (int attempt = 0; attempt < 5; attempt++) {
      assertThat(limiter.retryAfter("192.0.2.1")).isZero();
    }
    assertThat(limiter.retryAfter("192.0.2.1")).isEqualTo(60);
    assertThat(limiter.retryAfter("192.0.2.2")).isZero();
    when(clock.instant()).thenReturn(start.plusSeconds(59));
    assertThat(limiter.retryAfter("192.0.2.1")).isEqualTo(1);
    when(clock.instant()).thenReturn(start.plusSeconds(60));
    assertThat(limiter.retryAfter("192.0.2.1")).isZero();
  }
}

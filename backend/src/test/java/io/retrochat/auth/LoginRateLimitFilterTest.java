package io.retrochat.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class LoginRateLimitFilterTest {
  @Test
  void changingForwardedHeadersFromAnUntrustedPeerDoesNotResetTheLimit() throws Exception {
    var filter =
        new LoginRateLimitFilter(
            request -> true,
            new LoginRateLimiter(Clock.systemUTC(), 5),
            "127.0.0.1",
            new JsonMapper());
    for (int attempt = 1; attempt <= 6; attempt++) {
      var request = new MockHttpServletRequest();
      request.setRemoteAddr("192.0.2.20");
      request.addHeader("X-Forwarded-For", "192.0.2." + attempt);
      var response = new MockHttpServletResponse();
      var chain = new MockFilterChain();
      filter.doFilter(request, response, chain);
      assertThat(response.getStatus()).isEqualTo(attempt <= 5 ? 200 : 429);
    }
  }
}

package io.retrochat.auth;

import io.retrochat.common.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

final class LoginRateLimitFilter extends OncePerRequestFilter {
  private final RequestMatcher login;
  private final LoginRateLimiter limiter;
  private final String trustedProxy;
  private final ObjectMapper json;

  LoginRateLimitFilter(
      RequestMatcher login, LoginRateLimiter limiter, String trustedProxy, ObjectMapper json) {
    this.login = login;
    this.limiter = limiter;
    this.trustedProxy = trustedProxy;
    this.json = json;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !login.matches(request);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    long retryAfter = limiter.retryAfter(clientAddress(request));
    if (retryAfter != 0) {
      response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
      ApiError.write(
          response,
          json,
          HttpStatus.TOO_MANY_REQUESTS,
          "LOGIN_RATE_LIMIT",
          "Try signing in again later.");
      return;
    }
    chain.doFilter(request, response);
  }

  private String clientAddress(HttpServletRequest request) {
    String address = request.getRemoteAddr();
    String forwarded = request.getHeader("X-Forwarded-For");
    if (trustedProxy.isBlank()
        || forwarded == null
        || forwarded.length() > 45
        || !forwarded.matches("[0-9a-fA-F:.]+")) {
      return address;
    }
    try {
      InetAddress peer = InetAddress.getByName(address);
      return Arrays.asList(InetAddress.getAllByName(trustedProxy)).contains(peer)
          ? forwarded
          : address;
    } catch (UnknownHostException exception) {
      // When the proxy cannot be verified, use the socket peer and preserve the limit.
      return address;
    }
  }
}

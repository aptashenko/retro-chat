package io.retrochat.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import org.springframework.http.ResponseCookie;

final class GuestSessionCookie {
  static final String NAME = "RETROCHAT_SESSION";

  private GuestSessionCookie() {}

  static String read(HttpServletRequest request) {
    Cookie[] cookies = request.getCookies();
    if (cookies == null) {
      return null;
    }

    String token = null;
    for (Cookie cookie : cookies) {
      if (NAME.equals(cookie.getName())) {
        if (token != null) {
          return null;
        }
        token = cookie.getValue();
      }
    }
    return token;
  }

  static String format(String value, Duration maxAge, boolean secure) {
    return ResponseCookie.from(NAME, value)
        .path("/")
        .httpOnly(true)
        .sameSite("Lax")
        .secure(secure)
        .maxAge(maxAge)
        .build()
        .toString();
  }
}

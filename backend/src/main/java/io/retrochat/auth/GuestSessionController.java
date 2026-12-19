package io.retrochat.auth;

import io.retrochat.common.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1")
class GuestSessionController {
  private final GuestSessionService sessions;
  private final HttpSessionCsrfTokenRepository csrfTokens;
  private final boolean secureCookies;

  GuestSessionController(
      GuestSessionService sessions,
      HttpSessionCsrfTokenRepository csrfTokens,
      @Value("${retrochat.auth.secure-cookies}") boolean secureCookies) {
    this.sessions = sessions;
    this.csrfTokens = csrfTokens;
    this.secureCookies = secureCookies;
  }

  @GetMapping("/csrf")
  ResponseEntity<CsrfView> csrf(CsrfToken token) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new CsrfView(token.getHeaderName(), token.getToken()));
  }

  @PostMapping(path = "/sessions", consumes = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<GuestSessionService.SessionView> create(
      @AuthenticationPrincipal GuestSession existing,
      @Valid @RequestBody LoginRequest input,
      HttpServletRequest request,
      HttpServletResponse response) {
    if (existing != null) {
      throw new AuthProblem(
          HttpStatus.CONFLICT,
          "SESSION_ALREADY_ACTIVE",
          "This browser already has a guest session.");
    }
    if (!input.nickname().isString()) {
      throw new AuthProblem(
          HttpStatus.BAD_REQUEST, "INVALID_NICKNAME", "The nickname must be a string.");
    }
    HttpSession browserSession = request.getSession(false);
    if (browserSession == null) {
      throw staleCsrf();
    }

    GuestSessionService.IssuedSession issued;
    synchronized (WebUtils.getSessionMutex(browserSession)) {
      if (!browserSession.getId().equals(request.getRequestedSessionId())) {
        throw staleCsrf();
      }
      issued = sessions.create(input.nickname().stringValue());
      rotateCsrf(request, response);
    }
    response.addHeader(
        HttpHeaders.SET_COOKIE,
        GuestSessionCookie.format(issued.token(), GuestSessionService.LIFETIME, secureCookies));
    return ResponseEntity.status(HttpStatus.CREATED)
        .cacheControl(CacheControl.noStore())
        .body(issued.view());
  }

  @GetMapping("/sessions/current")
  ResponseEntity<GuestSessionService.SessionView> current(
      @AuthenticationPrincipal GuestSession session) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sessions.current(session));
  }

  @DeleteMapping("/sessions/current")
  ResponseEntity<Void> revoke(
      @AuthenticationPrincipal GuestSession session,
      HttpServletRequest request,
      HttpServletResponse response) {
    sessions.revoke(session);
    rotateCsrf(request, response);
    response.addHeader(
        HttpHeaders.SET_COOKIE, GuestSessionCookie.format("", Duration.ZERO, secureCookies));
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @ExceptionHandler(AuthProblem.class)
  ResponseEntity<ApiError> authProblem(AuthProblem problem) {
    return ResponseEntity.status(problem.status())
        .cacheControl(CacheControl.noStore())
        .body(new ApiError(problem.status().value(), problem.code(), problem.getMessage()));
  }

  private void rotateCsrf(HttpServletRequest request, HttpServletResponse response) {
    csrfTokens.saveToken(null, request, response);
    if (request.getSession(false) != null) {
      request.changeSessionId();
    }
  }

  private AuthProblem staleCsrf() {
    return new AuthProblem(HttpStatus.FORBIDDEN, "CSRF_REJECTED", "Refresh the CSRF token.");
  }

  record LoginRequest(@NotNull JsonNode nickname) {}

  record CsrfView(String headerName, String token) {}
}

package io.retrochat.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

final class GuestSessionFilter extends OncePerRequestFilter {
  private final GuestSessionService sessions;
  private final RequestMatcher authenticatedSurface;

  GuestSessionFilter(GuestSessionService sessions, RequestMatcher authenticatedSurface) {
    this.sessions = sessions;
    this.authenticatedSurface = authenticatedSurface;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !authenticatedSurface.matches(request);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    sessions
        .authenticate(GuestSessionCookie.read(request))
        .ifPresent(
            principal -> {
              var context = SecurityContextHolder.createEmptyContext();
              context.setAuthentication(
                  UsernamePasswordAuthenticationToken.authenticated(
                      principal, null, List.of(new SimpleGrantedAuthority("ROLE_GUEST"))));
              SecurityContextHolder.setContext(context);
            });
    chain.doFilter(request, response);
  }
}

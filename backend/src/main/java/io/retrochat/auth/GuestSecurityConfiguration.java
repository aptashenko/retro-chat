package io.retrochat.auth;

import io.retrochat.common.ApiError;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.util.HttpSessionMutexListener;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
class GuestSecurityConfiguration {
  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  HttpSessionCsrfTokenRepository csrfTokens() {
    return new HttpSessionCsrfTokenRepository();
  }

  @Bean
  ServletListenerRegistrationBean<HttpSessionMutexListener> csrfSessionMutex() {
    return new ServletListenerRegistrationBean<>(new HttpSessionMutexListener());
  }

  @Bean
  SecurityFilterChain guestSecurity(
      HttpSecurity http,
      GuestSessionService sessions,
      HttpSessionCsrfTokenRepository csrfTokens,
      Clock clock,
      ObjectMapper json,
      @Value("${retrochat.frontend.embedded:false}") boolean embeddedFrontend,
      @Value("${retrochat.auth.login-attempts-per-minute}") int loginAttemptsPerMinute,
      @Value("${retrochat.auth.trusted-proxy:}") String trustedProxy)
      throws Exception {
    var paths = PathPatternRequestMatcher.withDefaults();
    var login = paths.matcher(HttpMethod.POST, "/api/v1/sessions");
    var authenticatedSurface =
        new OrRequestMatcher(paths.matcher("/api/v1/**"), paths.matcher("/ws"));

    return http.securityContext(
            context -> context.securityContextRepository(new NullSecurityContextRepository()))
        .sessionManagement(management -> management.requireExplicitAuthenticationStrategy(true))
        .requestCache(cache -> cache.requestCache(new NullRequestCache()))
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens))
        .exceptionHandling(
            exceptions ->
                exceptions
                    .authenticationEntryPoint(
                        (request, response, cause) ->
                            ApiError.write(
                                response,
                                json,
                                HttpStatus.UNAUTHORIZED,
                                "AUTH_REQUIRED",
                                "A guest session is required."))
                    .accessDeniedHandler(
                        (request, response, cause) ->
                            ApiError.write(
                                response,
                                json,
                                HttpStatus.FORBIDDEN,
                                cause instanceof CsrfException ? "CSRF_REJECTED" : "ACCESS_DENIED",
                                "The request was not authorized.")))
        .authorizeHttpRequests(
            authorize -> {
              if (embeddedFrontend) {
                String[] assets = {"/", "/index.html", "/_payload.json", "/_nuxt/**"};
                authorize.requestMatchers(HttpMethod.GET, assets).permitAll();
                authorize.requestMatchers(HttpMethod.HEAD, assets).permitAll();
              }
              authorize
                  .dispatcherTypeMatchers(DispatcherType.ERROR)
                  .permitAll()
                  .requestMatchers(
                      HttpMethod.GET,
                      "/api/health",
                      "/api/health/liveness",
                      "/api/health/readiness",
                      "/api/v1/csrf")
                  .permitAll()
                  .requestMatchers(login)
                  .permitAll()
                  .requestMatchers(authenticatedSurface)
                  .authenticated()
                  .anyRequest()
                  .denyAll();
            })
        .addFilterAfter(
            new LoginRateLimitFilter(
                login, new LoginRateLimiter(clock, loginAttemptsPerMinute), trustedProxy, json),
            CsrfFilter.class)
        .addFilterBefore(
            new GuestSessionFilter(sessions, authenticatedSurface),
            AnonymousAuthenticationFilter.class)
        .build();
  }
}

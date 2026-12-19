package io.retrochat;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"retrochat.auth.secure-cookies=false", "retrochat.auth.trusted-proxy=127.0.0.1"})
class FlywayMigrationIT {
  @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @LocalServerPort private int port;
  @Autowired private JdbcClient jdbc;
  @Autowired private Flyway flyway;
  @Autowired private ObjectMapper json;

  @Test
  void appliesFirstMigrationToPostgresAndValidatesIt() {
    assertThat(flyway.info().applied())
        .extracting(migration -> migration.getVersion().getVersion())
        .contains("1", "4");
    flyway.validate();
    assertThat(jdbc.sql("SELECT count(*) FROM users").query(Long.class).single()).isNotNegative();
    assertThat(jdbc.sql("SELECT count(*) FROM guest_sessions").query(Long.class).single())
        .isNotNegative();
  }

  @Test
  void archiveMigrationPreservesMessagesFromExistingChannels() {
    var config =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .schemas("room_archive_upgrade")
            .defaultSchema("room_archive_upgrade");
    config.target("3").load().migrate();
    jdbc.sql(
            """
            INSERT INTO room_archive_upgrade.users (id, nickname, created_at, last_seen_at)
            VALUES ('20000000-0000-4000-8000-000000000001', 'ArchiveGuest', now(), now())
            """)
        .update();
    jdbc.sql(
            """
            INSERT INTO room_archive_upgrade.messages (sender_id, room_id, client_message_id, content)
            SELECT '20000000-0000-4000-8000-000000000001', id,
                   '20000000-0000-4000-8000-000000000002', 'v3 message'
            FROM room_archive_upgrade.rooms WHERE name = 'random'
            """)
        .update();
    var upgraded = config.target("4").load();
    upgraded.migrate();
    upgraded.validate();

    assertThat(
            jdbc.sql(
                    """
                    SELECT name FROM room_archive_upgrade.rooms
                    WHERE archived_at IS NULL ORDER BY name
                    """)
                .query(String.class)
                .list())
        .containsExactly("general", "mafia");
    assertThat(
            jdbc.sql(
                    """
                    SELECT m.content FROM room_archive_upgrade.messages m
                    JOIN room_archive_upgrade.rooms r ON r.id = m.room_id
                    WHERE r.name = 'random' AND r.archived_at IS NOT NULL
                    """)
                .query(String.class)
                .list())
        .containsExactly("v3 message");
  }

  @Test
  void listsOnlyOpenChannelsAndAllowsMafiaOnlyInItsOwnChannel() throws Exception {
    try (Browser browser = new Browser("192.0.2.60")) {
      assertThat(browser.login("RoomGuest", browser.csrf()).statusCode()).isEqualTo(201);
      var catalog = browser.request("GET", "/rooms", "", Map.of());
      assertThat(catalog.statusCode()).isEqualTo(200);
      var rooms = body(catalog);
      assertThat(rooms.size()).isEqualTo(2);
      assertThat(rooms.get(0).get("name").stringValue()).isEqualTo("general");
      assertThat(rooms.get(0).get("mafiaEnabled").booleanValue()).isFalse();
      assertThat(rooms.get(1).get("name").stringValue()).isEqualTo("mafia");
      assertThat(rooms.get(1).get("mafiaEnabled").booleanValue()).isTrue();
      assertError(
          browser.request("GET", "/rooms/general/mafia", "", Map.of()), 403, "MAFIA_DISABLED");
      assertError(
          browser.request("GET", "/rooms/random/messages", "", Map.of()), 404, "ROOM_NOT_FOUND");
      assertThat(browser.request("GET", "/rooms/mafia/mafia", "", Map.of()).statusCode())
          .isEqualTo(200);
    }
  }

  @Test
  void issuesPrivateCookieAndProtectsSessionChangesWithCsrf() throws Exception {
    try (Browser browser = new Browser("192.0.2.10");
        Browser other = new Browser("192.0.2.11")) {
      assertError(browser.current(), 401, "AUTH_REQUIRED");
      assertError(browser.login("Alice", Map.of()), 403, "CSRF_REJECTED");

      Map<String, String> initialCsrf = browser.csrf();
      assertError(other.login("Alice", initialCsrf), 403, "CSRF_REJECTED");
      var login = browser.login(" Alice ", initialCsrf);
      assertThat(login.statusCode()).isEqualTo(201);
      assertThat(login.headers().allValues("Set-Cookie"))
          .anySatisfy(
              cookie ->
                  assertThat(cookie)
                      .startsWith("RETROCHAT_SESSION=")
                      .contains("HttpOnly", "SameSite=Lax", "Path=/", "Max-Age=86400")
                      .doesNotContain("Domain="));
      String sessionCookie = sessionCookie(login);
      assertThat(login.body())
          .doesNotContain(sessionCookie.substring("RETROCHAT_SESSION=".length()));
      assertThat(body(login).get("nickname").stringValue()).isEqualTo("Alice");
      String userId = body(login).get("userId").stringValue();
      assertThat(body(browser.current()).get("userId").stringValue()).isEqualTo(userId);

      assertError(browser.logout(initialCsrf), 403, "CSRF_REJECTED");
      var authenticatedCsrf = browser.csrf();
      assertError(browser.login("Another", authenticatedCsrf), 409, "SESSION_ALREADY_ACTIVE");
      assertError(other.login("aLiCe", other.csrf()), 409, "NICKNAME_IN_USE");

      var logout = browser.logout(authenticatedCsrf);
      assertThat(logout.statusCode()).as("logout response: %s", logout.body()).isEqualTo(204);
      assertThat(logout.headers().allValues("Set-Cookie"))
          .anySatisfy(
              cookie -> assertThat(cookie).startsWith("RETROCHAT_SESSION=").contains("Max-Age=0"));
      assertError(browser.current(), 401, "AUTH_REQUIRED");
      assertError(browser.login("Alice", authenticatedCsrf), 403, "CSRF_REJECTED");
      assertError(browser.currentWithCookie(port, sessionCookie), 401, "AUTH_REQUIRED");

      var reclaimed = other.login("alice", other.csrf());
      assertThat(reclaimed.statusCode()).isEqualTo(201);
      assertThat(body(reclaimed).get("userId").stringValue()).isNotEqualTo(userId);
      assertError(browser.currentWithCookie(port, sessionCookie), 401, "AUTH_REQUIRED");
    }
  }

  @Test
  void rejectsInvalidInputsAndLimitsAttemptsForEachClientAddress() throws Exception {
    try (Browser browser = new Browser("192.0.2.20");
        Browser other = new Browser("192.0.2.21")) {
      var csrf = browser.csrf();
      assertError(browser.post("{\"nickname\":12345}", csrf), 400, "INVALID_NICKNAME");
      assertError(browser.login("a-", csrf), 400, "INVALID_NICKNAME");
      assertError(browser.login("a".repeat(21), csrf), 400, "INVALID_NICKNAME");
      assertError(browser.login("Nickname!", csrf), 400, "INVALID_NICKNAME");
      assertError(browser.post("{\"nickname\":", csrf), 400, "INVALID_REQUEST");

      var limited = browser.login("ValidNick", csrf);
      assertError(limited, 429, "LOGIN_RATE_LIMIT");
      assertThat(Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow()))
          .isBetween(1L, 60L);
      assertThat(other.login("ValidNick", other.csrf()).statusCode()).isEqualTo(201);
    }
  }

  @Test
  void concurrentAttemptsForTheSameCanonicalNicknameCreateOneUser() throws Exception {
    try (Browser first = new Browser("192.0.2.30");
        Browser second = new Browser("192.0.2.31");
        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var firstCsrf = first.csrf();
      var secondCsrf = second.csrf();
      var barrier = new CyclicBarrier(2);
      var firstLogin =
          executor.submit(
              () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return first.login("RaceGuest", firstCsrf);
              });
      var secondLogin =
          executor.submit(
              () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return second.login("rACEgUEST", secondCsrf);
              });
      var responses =
          List.of(firstLogin.get(15, TimeUnit.SECONDS), secondLogin.get(15, TimeUnit.SECONDS));
      assertThat(responses)
          .extracting(HttpResponse::statusCode)
          .containsExactlyInAnyOrder(201, 409);
      assertThat(
              jdbc.sql("SELECT count(*) FROM users WHERE lower(nickname) = 'raceguest'")
                  .query(Long.class)
                  .single())
          .isEqualTo(1);
    }
  }

  @Test
  void concurrentSignInsFromOneBrowserCanClaimOnlyOneIdentity() throws Exception {
    try (Browser browser = new Browser("192.0.2.35");
        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var csrf = browser.csrf();
      var barrier = new CyclicBarrier(2);
      var first =
          executor.submit(
              () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return browser.login("FirstTab", csrf);
              });
      var second =
          executor.submit(
              () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return browser.login("SecondTab", csrf);
              });
      var responses = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
      assertThat(responses)
          .extracting(HttpResponse::statusCode)
          .containsExactlyInAnyOrder(201, 403);
      assertThat(
              jdbc.sql("SELECT count(*) FROM users WHERE nickname IN ('FirstTab', 'SecondTab')")
                  .query(Long.class)
                  .single())
          .isEqualTo(1);
      assertThat(browser.current().statusCode()).isEqualTo(200);
    }
  }

  @Test
  void expiryMakesTheNicknameAvailableButDoesNotRestoreThePreviousIdentity() throws Exception {
    try (Browser browser = new Browser("192.0.2.40");
        Browser other = new Browser("192.0.2.41")) {
      var login = browser.login("ExpiredGuest", browser.csrf());
      assertThat(login.statusCode()).isEqualTo(201);
      assertThat(
              jdbc.sql(
                      """
              SELECT expires_at - created_at = interval '24 hours'
              FROM guest_sessions WHERE nickname_key = 'expiredguest'
              """)
                  .query(Boolean.class)
                  .single())
          .isTrue();
      jdbc.sql(
              """
              UPDATE guest_sessions
              SET created_at = now() - interval '25 hours', expires_at = now() - interval '1 hour'
              WHERE nickname_key = 'expiredguest'
              """)
          .update();
      assertError(browser.current(), 401, "AUTH_REQUIRED");
      var reclaimed = other.login("EXPIREDGUEST", other.csrf());
      assertThat(reclaimed.statusCode()).isEqualTo(201);
      assertThat(body(reclaimed).get("userId")).isNotEqualTo(body(login).get("userId"));
    }
  }

  @Test
  void aFreshApplicationInstanceAuthenticatesAnExistingGuestCookie() throws Exception {
    try (Browser browser = new Browser("192.0.2.50")) {
      var login = browser.login("PersistentGuest", browser.csrf());
      assertThat(login.statusCode()).isEqualTo(201);
      try (var application =
          new SpringApplicationBuilder(RetroChatApplication.class)
              .run(
                  "--server.port=0",
                  "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                  "--spring.datasource.username=" + POSTGRES.getUsername(),
                  "--spring.datasource.password=" + POSTGRES.getPassword())) {
        int restartedPort = ((WebServerApplicationContext) application).getWebServer().getPort();
        var response = browser.currentWithCookie(restartedPort, sessionCookie(login));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body(response)).isEqualTo(body(login));
      }
    }
  }

  private void assertError(HttpResponse<String> response, int status, String code) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(body(response).get("code").stringValue()).isEqualTo(code);
  }

  private JsonNode body(HttpResponse<String> response) {
    return json.readTree(response.body());
  }

  private static String sessionCookie(HttpResponse<String> login) {
    return login.headers().allValues("Set-Cookie").stream()
        .filter(cookie -> cookie.startsWith("RETROCHAT_SESSION="))
        .map(cookie -> cookie.split(";", 2)[0])
        .findFirst()
        .orElseThrow();
  }

  private final class Browser implements AutoCloseable {
    private final String address;
    private final HttpClient client =
        HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

    Browser(String address) {
      this.address = address;
    }

    Map<String, String> csrf() throws Exception {
      var token = request("GET", "/csrf", "", Map.of());
      assertThat(token.statusCode()).isEqualTo(200);
      assertThat(token.headers().firstValue("Cache-Control")).contains("no-store");
      var json = body(token);
      return Map.of(json.get("headerName").stringValue(), json.get("token").stringValue());
    }

    HttpResponse<String> login(String nickname, Map<String, String> csrf) throws Exception {
      return post(json.writeValueAsString(Map.of("nickname", nickname)), csrf);
    }

    HttpResponse<String> post(String body, Map<String, String> csrf) throws Exception {
      return request("POST", "/sessions", body, csrf);
    }

    HttpResponse<String> current() throws Exception {
      return request("GET", "/sessions/current", "", Map.of());
    }

    HttpResponse<String> logout(Map<String, String> csrf) throws Exception {
      return request("DELETE", "/sessions/current", "", csrf);
    }

    HttpResponse<String> currentWithCookie(int targetPort, String cookie) throws Exception {
      try (HttpClient stateless = HttpClient.newHttpClient()) {
        return stateless.send(
            requestBuilder(targetPort, "/sessions/current").header("Cookie", cookie).GET().build(),
            HttpResponse.BodyHandlers.ofString());
      }
    }

    private HttpResponse<String> request(
        String method, String path, String content, Map<String, String> headers) throws Exception {
      var request = requestBuilder(port, path).header("X-Forwarded-For", address);
      headers.forEach(request::header);
      if (method.equals("POST")) {
        request.header("Content-Type", "application/json");
      }
      request.method(
          method,
          content.isEmpty()
              ? HttpRequest.BodyPublishers.noBody()
              : HttpRequest.BodyPublishers.ofString(content));
      return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder requestBuilder(int targetPort, String path) {
      return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + targetPort + "/api/v1" + path))
          .timeout(Duration.ofSeconds(10));
    }

    @Override
    public void close() {
      client.close();
    }
  }
}

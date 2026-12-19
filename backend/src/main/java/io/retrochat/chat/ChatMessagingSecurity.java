package io.retrochat.chat;

import io.retrochat.auth.GuestSession;
import io.retrochat.auth.GuestSessionService;
import io.retrochat.room.RoomService;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.socket.EnableWebSocketSecurity;
import org.springframework.security.core.Authentication;

@Configuration(proxyBeanMethods = false)
@EnableWebSocketSecurity
class ChatMessagingSecurity {
  private static final Pattern ROOM_TOPIC = Pattern.compile("/topic/rooms/([a-z0-9-]{1,32})");
  private static final Pattern ROOM_COMMAND =
      Pattern.compile("/app/rooms/[a-z0-9-]{1,32}/(?:select|messages|mafia)");
  private static final Pattern PRIVATE_COMMAND =
      Pattern.compile(
          "/app/conversations/[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}/messages");

  @Bean
  AuthorizationManager<Message<?>> messageAuthorizationManager(
      ChatConnections connections, RoomService rooms, GuestSessionService sessions) {
    return (authentication, message) ->
        new AuthorizationDecision(
            allowed(authentication.get(), message, connections, rooms, sessions));
  }

  private static boolean allowed(
      Authentication authentication,
      Message<?> message,
      ChatConnections connections,
      RoomService rooms,
      GuestSessionService sessions) {
    if (authentication == null
        || !authentication.isAuthenticated()
        || !(authentication.getPrincipal() instanceof GuestSession guest)) {
      return false;
    }
    var headers = message.getHeaders();
    var type = SimpMessageHeaderAccessor.getMessageType(headers);
    String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
    if (type == null || sessionId == null) {
      return false;
    }
    String destination = SimpMessageHeaderAccessor.getDestination(headers);
    String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(headers);

    return switch (type) {
      case CONNECT -> connections.isActive(sessionId) && sessions.isActive(guest);
      case SUBSCRIBE ->
          connections.isActive(sessionId)
              && subscriptionAllowed(destination, rooms)
              && connections.subscribe(sessionId, subscriptionId, destination);
      case MESSAGE ->
          connections.isActive(sessionId)
              && destination != null
              && ("/app/sync".equals(destination)
                  || ROOM_COMMAND.matcher(destination).matches()
                  || PRIVATE_COMMAND.matcher(destination).matches());
      case UNSUBSCRIBE -> {
        connections.unsubscribe(sessionId, subscriptionId);
        yield true;
      }
      case DISCONNECT, HEARTBEAT -> true;
      default -> false;
    };
  }

  private static boolean subscriptionAllowed(String destination, RoomService rooms) {
    if (destination == null) {
      return false;
    }
    if ("/user/queue/events".equals(destination)) {
      return true;
    }
    var topic = ROOM_TOPIC.matcher(destination);
    return topic.matches() && rooms.exists(topic.group(1));
  }
}

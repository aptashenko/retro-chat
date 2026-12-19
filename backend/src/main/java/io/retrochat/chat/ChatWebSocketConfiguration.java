package io.retrochat.chat;

import io.retrochat.auth.GuestSession;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.converter.ByteArrayMessageConverter;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.server.HandshakeInterceptor;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
@EnableScheduling
class ChatWebSocketConfiguration implements WebSocketMessageBrokerConfigurer {
  private final ChatConnections connections;
  private final TaskScheduler scheduler;
  private final List<String> allowedOrigins;
  private final JsonMapper json;

  ChatWebSocketConfiguration(
      ChatConnections connections,
      @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler scheduler,
      JsonMapper json,
      @Value("${retrochat.chat.allowed-origins}") String origins) {
    this.connections = connections;
    this.scheduler = scheduler;
    this.json = json;
    this.allowedOrigins = Arrays.stream(origins.split(",")).map(String::strip).distinct().toList();
    if (allowedOrigins.isEmpty()
        || allowedOrigins.stream().anyMatch(origin -> !isHttpOrigin(origin))) {
      throw new IllegalArgumentException(
          "Configure explicit HTTP(S) origins for RetroChat WebSocket");
    }
  }

  @Override
  public void registerStompEndpoints(StompEndpointRegistry registry) {
    registry.setPreserveReceiveOrder(true);
    registry
        .addEndpoint("/ws")
        .setAllowedOrigins(allowedOrigins.toArray(String[]::new))
        .addInterceptors(
            new HandshakeInterceptor() {
              @Override
              public boolean beforeHandshake(
                  ServerHttpRequest request,
                  ServerHttpResponse response,
                  WebSocketHandler handler,
                  Map<String, Object> attributes) {
                String origin = request.getHeaders().getOrigin();
                if (origin != null && !allowedOrigins.contains(origin)) {
                  response.setStatusCode(HttpStatus.FORBIDDEN);
                  return false;
                }
                return true;
              }

              @Override
              public void afterHandshake(
                  ServerHttpRequest request,
                  ServerHttpResponse response,
                  WebSocketHandler handler,
                  Exception exception) {}
            });
  }

  @Override
  public void configureMessageBroker(MessageBrokerRegistry registry) {
    registry.setApplicationDestinationPrefixes("/app");
    registry.setPreservePublishOrder(true);
    registry
        .enableSimpleBroker("/topic", "/queue")
        .setTaskScheduler(scheduler)
        .setHeartbeatValue(new long[] {20_000, 20_000});
  }

  @Override
  public boolean configureMessageConverters(List<MessageConverter> converters) {
    converters.add(new ByteArrayMessageConverter());
    converters.add(new JacksonJsonMessageConverter(json));
    return false;
  }

  @Override
  public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
    registration.setMessageSizeLimit(16 * 1024);
    registration.setSendBufferSizeLimit(64 * 1024);
    registration.setSendTimeLimit(10_000);
    registration.setTimeToFirstMessage(15_000);
    registration.addDecoratorFactory(
        handler ->
            new WebSocketHandlerDecorator(handler) {
              @Override
              public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                if (!(session.getPrincipal() instanceof Authentication authentication)
                    || !(authentication.getPrincipal() instanceof GuestSession guest)
                    || !connections.register(session, guest)) {
                  session.close(CloseStatus.POLICY_VIOLATION.withReason("Connection not allowed"));
                  return;
                }
                try {
                  super.afterConnectionEstablished(session);
                } catch (Exception exception) {
                  connections.remove(session.getId());
                  throw exception;
                }
              }

              @Override
              public void afterConnectionClosed(WebSocketSession session, CloseStatus status)
                  throws Exception {
                connections.remove(session.getId());
                super.afterConnectionClosed(session, status);
              }
            });
  }

  @Override
  public void configureClientOutboundChannel(ChannelRegistration registration) {
    registration.interceptors(
        new ChannelInterceptor() {
          @Override
          public Message<?> preSend(Message<?> message, MessageChannel channel) {
            var headers = message.getHeaders();
            if (SimpMessageType.MESSAGE.equals(SimpMessageHeaderAccessor.getMessageType(headers))
                && !connections.isActive(SimpMessageHeaderAccessor.getSessionId(headers))) {
              return null;
            }
            return message;
          }
        });
  }

  private static boolean isHttpOrigin(String value) {
    URI uri = URI.create(value);
    return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
        && uri.getHost() != null
        && uri.getUserInfo() == null
        && uri.getPath().isEmpty()
        && uri.getQuery() == null
        && uri.getFragment() == null;
  }
}

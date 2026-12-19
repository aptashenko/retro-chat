package io.retrochat.chat;

import io.retrochat.common.ApiProblem;
import io.retrochat.mafia.MafiaService;
import io.retrochat.message.MessageService;
import io.retrochat.room.RoomService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.stereotype.Controller;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Controller
class ChatController {
  private static final String USER_EVENTS = "/queue/events";
  private static final Pattern UUID_FORMAT =
      Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
  private static final Pattern MAFIA_PREFIX =
      Pattern.compile("^/mafia(?:\\s|$)", Pattern.CASE_INSENSITIVE);

  private final ChatConnections connections;
  private final RoomService rooms;
  private final MessageService messages;
  private final SimpMessagingTemplate broker;
  private final ConversationEvents conversationEvents;
  private final MafiaService mafia;
  private final ObjectMapper json;

  ChatController(
      ChatConnections connections,
      RoomService rooms,
      MessageService messages,
      SimpMessagingTemplate broker,
      ConversationEvents conversationEvents,
      MafiaService mafia,
      ObjectMapper json) {
    this.connections = connections;
    this.rooms = rooms;
    this.messages = messages;
    this.broker = broker;
    this.conversationEvents = conversationEvents;
    this.mafia = mafia;
    this.json = json;
  }

  @MessageMapping("/sync")
  @SendToUser(value = USER_EVENTS, broadcast = false)
  ChatEvent sync(@Payload(required = false) byte[] payload) {
    return command(
        payload,
        "requestId",
        (requestId, body) -> new ChatEvent("sync.ready", Map.of("requestId", requestId)));
  }

  @MessageMapping("/rooms/{room}/select")
  @SendToUser(value = USER_EVENTS, broadcast = false)
  ChatEvent selectRoom(
      @DestinationVariable String room,
      @Header("simpSessionId") String sessionId,
      @Payload(required = false) byte[] payload) {
    return command(
        payload,
        "requestId",
        (requestId, body) -> {
          rooms.requireId(room);
          connections.selectRoom(sessionId, room);
          return new ChatEvent("room.selected", Map.of("requestId", requestId, "roomName", room));
        });
  }

  @MessageMapping("/rooms/{room}/messages")
  @SendToUser(value = USER_EVENTS, broadcast = false)
  ChatEvent sendRoomMessage(
      @DestinationVariable String room,
      @Header("simpSessionId") String sessionId,
      @Payload(required = false) byte[] payload) {
    return command(
        payload,
        "clientMessageId",
        (clientMessageId, body) -> {
          var sender = connections.authorizeRoomSend(sessionId, room);
          var saved = messages.saveRoomMessage(sender, room, clientMessageId, chatContent(body));
          if (saved.created()) {
            broker.convertAndSend(
                "/topic/rooms/" + room, new ChatEvent("message.created", saved.message()));
          }
          return messageAck(clientMessageId, saved.message());
        });
  }

  @MessageMapping("/rooms/{room}/mafia")
  @SendToUser(value = USER_EVENTS, broadcast = false)
  ChatEvent mafiaCommand(
      @DestinationVariable String room,
      @Header("simpSessionId") String sessionId,
      @Payload(required = false) byte[] payload) {
    return command(
        payload,
        "requestId",
        (requestId, body) -> {
          var guest = connections.authorizeRoomSend(sessionId, room);
          UUID turn = body.hasNonNull("turn") ? readUuid(body, "turn") : null;
          mafia.command(room, guest, readString(body, "command"), turn);
          return new ChatEvent("mafia.ack", Map.of("requestId", requestId));
        });
  }

  @EventListener
  void mafiaChanged(MafiaService.Changed event) {
    broker.convertAndSend(
        "/topic/rooms/" + event.roomName(),
        new ChatEvent("mafia.changed", Map.of("roomName", event.roomName())));
  }

  @MessageMapping("/conversations/{conversationId}/messages")
  @SendToUser(value = USER_EVENTS, broadcast = false)
  ChatEvent sendPrivateMessage(
      @DestinationVariable UUID conversationId,
      @Header("simpSessionId") String sessionId,
      @Payload(required = false) byte[] payload) {
    return command(
        payload,
        "clientMessageId",
        (clientMessageId, body) -> {
          var sender = connections.authorizePrivateSend(sessionId);
          var saved =
              messages.savePrivateMessage(
                  sender, conversationId, clientMessageId, chatContent(body));
          if (saved.created()) {
            var event = new ChatEvent("message.created", saved.message());
            conversationEvents.send(sender.userId(), event);
            conversationEvents.send(saved.peerId(), event);
          }
          return messageAck(clientMessageId, saved.message());
        });
  }

  private static ChatEvent messageAck(UUID clientMessageId, MessageService.MessageView message) {
    return new ChatEvent(
        "message.ack", Map.of("clientMessageId", clientMessageId, "message", message));
  }

  private ChatEvent command(
      byte[] payload, String idField, BiFunction<UUID, JsonNode, ChatEvent> action) {
    UUID id = null;
    try {
      JsonNode body = readObject(payload);
      id = readUuid(body, idField);
      return action.apply(id, body);
    } catch (ApiProblem problem) {
      var error = new LinkedHashMap<String, Object>();
      error.put("code", problem.code());
      error.put("message", problem.getMessage());
      if (id != null) {
        error.put(idField, id);
      }
      return new ChatEvent("command.error", error);
    }
  }

  private JsonNode readObject(byte[] payload) {
    if (payload != null && payload.length > 0) {
      try {
        JsonNode node = json.readTree(payload);
        if (node != null && node.isObject()) {
          return node;
        }
      } catch (JacksonException exception) {
        throw new ApiProblem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Use a JSON object.");
      }
    }
    throw new ApiProblem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Use a JSON object.");
  }

  private static UUID readUuid(JsonNode body, String field) {
    String value = readString(body, field);
    if (!UUID_FORMAT.matcher(value).matches()) {
      throw new ApiProblem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", field + " must be a UUID.");
    }
    return UUID.fromString(value);
  }

  private static String chatContent(JsonNode body) {
    String content = readString(body, "content");
    if (MAFIA_PREFIX.matcher(content.stripLeading()).find()) {
      throw new ApiProblem(
          HttpStatus.BAD_REQUEST, "INVALID_MAFIA_COMMAND", "Use the Mafia controls in #mafia.");
    }
    return content;
  }

  private static String readString(JsonNode body, String field) {
    JsonNode value = body.get(field);
    if (value == null || !value.isString()) {
      throw new ApiProblem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", field + " must be a string.");
    }
    return value.stringValue();
  }

  record ChatEvent(String type, Object data) {}
}

package io.retrochat.room;

import io.retrochat.common.ApiProblem;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoomService {
  private static final String MAFIA_ROOM = "mafia";
  private static final String ACTIVE_ROOM = "FROM rooms WHERE name = :name AND archived_at IS NULL";

  private final JdbcClient jdbc;

  public RoomService(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public List<RoomView> list() {
    return jdbc.sql("SELECT name, description FROM rooms WHERE archived_at IS NULL ORDER BY name")
        .query(
            (row, index) -> {
              String name = row.getString("name");
              return new RoomView(name, row.getString("description"), MAFIA_ROOM.equals(name));
            })
        .list();
  }

  public UUID requireId(String name) {
    return requireId("SELECT id " + ACTIVE_ROOM, name);
  }

  public void requireMafia(String name) {
    requireId(name);
    if (!MAFIA_ROOM.equals(name)) {
      throw new ApiProblem(
          HttpStatus.FORBIDDEN, "MAFIA_DISABLED", "Mafia is available only in #mafia.");
    }
  }

  public boolean exists(String name) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 " + ACTIVE_ROOM + ")")
        .param("name", name)
        .query(Boolean.class)
        .single();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public UUID lockForMessageWrite(String name) {
    return requireId("SELECT id " + ACTIVE_ROOM + " FOR NO KEY UPDATE", name);
  }

  private UUID requireId(String sql, String name) {
    return jdbc.sql(sql)
        .param("name", name)
        .query(UUID.class)
        .optional()
        .orElseThrow(
            () -> new ApiProblem(HttpStatus.NOT_FOUND, "ROOM_NOT_FOUND", "Room not found."));
  }

  public record RoomView(String name, String description, boolean mafiaEnabled) {}
}

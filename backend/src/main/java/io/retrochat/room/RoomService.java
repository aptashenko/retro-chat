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
  private final JdbcClient jdbc;

  public RoomService(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public List<RoomView> list() {
    return jdbc.sql("SELECT name, description FROM rooms ORDER BY name")
        .query((row, index) -> new RoomView(row.getString("name"), row.getString("description")))
        .list();
  }

  public UUID requireId(String name) {
    return requireId("SELECT id FROM rooms WHERE name = :name", name);
  }

  public boolean exists(String name) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM rooms WHERE name = :name)")
        .param("name", name)
        .query(Boolean.class)
        .single();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public UUID lockForMessageWrite(String name) {
    return requireId("SELECT id FROM rooms WHERE name = :name FOR NO KEY UPDATE", name);
  }

  private UUID requireId(String sql, String name) {
    return jdbc.sql(sql)
        .param("name", name)
        .query(UUID.class)
        .optional()
        .orElseThrow(
            () -> new ApiProblem(HttpStatus.NOT_FOUND, "ROOM_NOT_FOUND", "Room not found."));
  }

  public record RoomView(String name, String description) {}
}

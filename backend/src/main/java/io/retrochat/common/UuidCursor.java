package io.retrochat.common;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.UUID;
import org.springframework.http.HttpStatus;

public final class UuidCursor {
  private UuidCursor() {}

  public static String encode(UUID id) {
    byte[] bytes =
        ByteBuffer.allocate(16)
            .putLong(id.getMostSignificantBits())
            .putLong(id.getLeastSignificantBits())
            .array();
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public static UUID decode(String cursor, String errorMessage) {
    if (cursor == null) {
      return null;
    }
    if (cursor.length() != 22) {
      throw invalidCursor(errorMessage);
    }
    byte[] value;
    try {
      value = Base64.getUrlDecoder().decode(cursor);
    } catch (IllegalArgumentException exception) {
      throw invalidCursor(errorMessage);
    }
    if (value.length != 16) {
      throw invalidCursor(errorMessage);
    }
    var bytes = ByteBuffer.wrap(value);
    return new UUID(bytes.getLong(), bytes.getLong());
  }

  private static ApiProblem invalidCursor(String errorMessage) {
    return new ApiProblem(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", errorMessage);
  }
}

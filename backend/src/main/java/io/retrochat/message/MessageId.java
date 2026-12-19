package io.retrochat.message;

import io.retrochat.common.ApiProblem;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

public final class MessageId {
  private static final Pattern POSITIVE_ID = Pattern.compile("[1-9][0-9]{0,18}");

  private MessageId() {}

  public static long parse(String value, String code) {
    if (value != null && POSITIVE_ID.matcher(value).matches()) {
      try {
        return Long.parseLong(value);
      } catch (NumberFormatException exception) {
        throw new ApiProblem(
            HttpStatus.BAD_REQUEST, code, "Message ID exceeds the supported range.");
      }
    }
    throw new ApiProblem(HttpStatus.BAD_REQUEST, code, "Use a positive message ID.");
  }
}

package com.barezen.json;

/**
 * A JSON parse or write failure, carrying the byte position it happened at.
 *
 * <p>{@link RuntimeException} by decision: a handler that parses a request body wants a catchable refusal, not a
 * checked exception threaded through every signature. The message names the position and the reason, and the reason is
 * built from the refusal itself rather than echoed from the input, so a control character in the parsed text can never
 * travel into a log line inside an exception message.
 */
public final class JsonException extends RuntimeException {

  private JsonException(String message) {
    super(message);
  }

  static JsonException at(int position, String reason) {
    return new JsonException("invalid JSON at character " + position + ": " + reason);
  }

  static JsonException write(String reason) {
    return new JsonException("cannot write JSON: " + reason);
  }
}

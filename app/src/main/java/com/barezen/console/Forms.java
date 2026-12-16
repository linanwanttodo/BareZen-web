package com.barezen.console;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * The form reader the console needs, and nothing else.
 *
 * <p>A form rather than JSON because this is what an HTML page has always sent, and percent-decoding is the JDK's,
 * not a local guess. Malformed escapes return null so the caller can answer 400 instead of turning client input into
 * a 500 (ADR-0030's same reasoning about bodies). The JSON this application writes goes through {@code barezen-json}
 * (ADR-0058) instead of a local writer.
 */
final class Forms {

  private Forms() {
  }

  /** Read one field out of an {@code application/x-www-form-urlencoded} body. */
  static String value(byte[] body, String name) {
    if (body == null || body.length == 0) {
      return null;
    }
    String text = new String(body, StandardCharsets.UTF_8);
    try {
      for (String pair : text.split("&")) {
        int separator = pair.indexOf('=');
        if (separator < 0) {
          continue;
        }
        String key = URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8);
        if (key.equals(name)) {
          return URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8);
        }
      }
      return null;
    } catch (IllegalArgumentException malformed) {
      return null;
    }
  }
}

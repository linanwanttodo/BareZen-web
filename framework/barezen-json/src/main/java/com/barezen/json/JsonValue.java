package com.barezen.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One JSON value: an object, an array, or one of the five scalar kinds, immutable after construction.
 *
 * <p>The tree is the whole public model. Objects keep their members in the order they were read or built, which is
 * what makes {@link Json#write} byte-deterministic and a diff of two renderings meaningful; arrays keep their element
 * order; numbers keep the exact text they arrived in, so a reader that never needed floating point never has one.
 *
 * <p>Instances are safe to share between threads: every container is copied on the way in and on the way out, so
 * nothing handed to or read from a value can be changed behind a holder's back.
 */
public final class JsonValue {

  /** The shared null value; JSON has one null, so the model does too. */
  public static final JsonValue NULL = new JsonValue(Kind.NULL, null, null, null);
  /** The shared true value. */
  public static final JsonValue TRUE = new JsonValue(Kind.TRUE, null, null, null);
  /** The shared false value. */
  public static final JsonValue FALSE = new JsonValue(Kind.FALSE, null, null, null);

  private static final JsonValue[] NO_ELEMENTS = new JsonValue[0];
  private static final Map<String, JsonValue> NO_MEMBERS = Map.of();

  enum Kind {
    OBJECT, ARRAY, STRING, NUMBER, TRUE, FALSE, NULL
  }

  final Kind kind;
  final Map<String, JsonValue> members;
  final List<JsonValue> elements;
  final String text;

  JsonValue(Kind kind, Map<String, JsonValue> members, List<JsonValue> elements, String text) {
    this.kind = kind;
    this.members = members;
    this.elements = elements;
    this.text = text;
  }

  /**
   * A string value.
   *
   * @param value the string, never null; a lone surrogate is refused at write time, when an encoding would fail
   * @return the value
   * @throws NullPointerException if {@code value} is null
   */
  public static JsonValue of(String value) {
    Objects.requireNonNull(value, "the string value; JSON spells absence as null, not as a Java null string");
    return new JsonValue(Kind.STRING, null, null, value);
  }

  /**
   * A number value from text, kept verbatim.
   *
   * @param numberText the number exactly as it should be written, never null; validated against the RFC 8259 number
   *     grammar so a malformed number cannot sit inside an otherwise valid tree
   * @return the value
   * @throws NullPointerException if {@code numberText} is null
   * @throws IllegalArgumentException if the text is not a JSON number
   */
  public static JsonValue ofNumber(String numberText) {
    Objects.requireNonNull(numberText, "the number text; JSON spells absence as null");
    Grammar.checkNumber(numberText);
    return new JsonValue(Kind.NUMBER, null, null, numberText);
  }

  /**
   * A number value from a {@code long}, written in its plain decimal form.
   *
   * @param value the number
   * @return the value
   */
  public static JsonValue of(long value) {
    return ofNumber(Long.toString(value));
  }

  /**
   * A number value from an {@code int}, written in its plain decimal form.
   *
   * @param value the number
   * @return the value
   */
  public static JsonValue of(int value) {
    return ofNumber(Integer.toString(value));
  }

  /**
   * A number value from a {@code double}, written through {@link Double#toString}.
   *
   * <p>Only finite doubles are accepted: JSON has no spelling for NaN or infinity, and a framework that silently wrote
   * {@code "NaN"} would emit a document every strict reader refuses.
   *
   * @param value the number, finite
   * @return the value
   * @throws IllegalArgumentException if the value is NaN or infinite
   */
  public static JsonValue of(double value) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      throw new IllegalArgumentException("a JSON number must be finite; " + value + " has no JSON spelling");
    }
    return ofNumber(Double.toString(value));
  }

  /**
   * The builder for an object, keeping insertion order.
   *
   * @return a fresh builder
   */
  public static Builder.Object object() {
    return new Builder.Object();
  }

  /**
   * The builder for an array, keeping element order.
   *
   * @return a fresh builder
   */
  public static Builder.Array array() {
    return new Builder.Array();
  }

  /** @return true when this value is an object */
  public boolean isObject() {
    return kind == Kind.OBJECT;
  }

  /** @return true when this value is an array */
  public boolean isArray() {
    return kind == Kind.ARRAY;
  }

  /** @return true when this value is the null value */
  public boolean isNull() {
    return kind == Kind.NULL;
  }

  /** @return true when this value is true */
  public boolean isTrue() {
    return kind == Kind.TRUE;
  }

  /** @return true when this value is false */
  public boolean isFalse() {
    return kind == Kind.FALSE;
  }

  /**
   * The members of an object, in document order.
   *
   * @return an immutable map; empty for any other kind
   */
  public Map<String, JsonValue> members() {
    return members == null ? NO_MEMBERS : members;
  }

  /**
   * The elements of an array, in order.
   *
   * @return an immutable list; empty for any other kind
   */
  public List<JsonValue> elements() {
    return elements == null ? List.of(NO_ELEMENTS) : elements;
  }

  /**
   * The string content of a string value.
   *
   * @return the string, or empty for any other kind
   */
  public Optional<String> asString() {
    return kind == Kind.STRING ? Optional.of(text) : Optional.empty();
  }

  /**
   * The number exactly as it was read or built.
   *
   * @return the source text, or empty for any other kind
   */
  public Optional<String> asNumberText() {
    return kind == Kind.NUMBER ? Optional.of(text) : Optional.empty();
  }

  /**
   * The number as a {@code long}, when it is an integer in {@code long} range.
   *
   * @return the value, or empty for a non-number or a fractional or out-of-range number
   */
  public Optional<Long> asLong() {
    if (kind != Kind.NUMBER) {
      return Optional.empty();
    }
    try {
      return Optional.of(Long.parseLong(text));
    } catch (NumberFormatException notAnInteger) {
      return Optional.empty();
    }
  }

  /**
   * The number as a {@code double}.
   *
   * @return the value, or empty for a non-number; a number beyond double range answers the infinity the conversion
   *     produces, which is why the text accessor exists
   */
  public Optional<Double> asDouble() {
    if (kind != Kind.NUMBER) {
      return Optional.empty();
    }
    return Optional.of(Double.parseDouble(text));
  }

  /**
   * The boolean content.
   *
   * @return true or false, or empty for any other kind
   */
  public Optional<Boolean> asBoolean() {
    if (kind == Kind.TRUE) {
      return Optional.of(Boolean.TRUE);
    }
    if (kind == Kind.FALSE) {
      return Optional.of(Boolean.FALSE);
    }
    return Optional.empty();
  }

  /**
   * Navigate to a child by a dot-separated path, for example {@code "user.tags.0"}.
   *
   * <p>A segment is an object member name or an array index in decimal. An empty path answers this value; a missing
   * segment, a non-index segment on an array, or a navigation into a scalar answers empty. A member name holding a
   * dot needs array-and-object steps rather than this convenience, which is the boundary of what one string can say.
   *
   * @param path the dotted path, never null
   * @return the value at the path, or empty
   */
  public Optional<JsonValue> at(String path) {
    Objects.requireNonNull(path, "the path to navigate; a null path asks for a guess");
    JsonValue current = this;
    int start = 0;
    while (true) {
      int dot = path.indexOf('.', start);
      String segment = dot < 0 ? path.substring(start) : path.substring(start, dot);
      if (current.isObject()) {
        current = current.members.get(segment);
      } else if (current.isArray()) {
        current = elementAt(current, segment);
      } else {
        return Optional.empty();
      }
      if (current == null) {
        return Optional.empty();
      }
      if (dot < 0) {
        return Optional.of(current);
      }
      start = dot + 1;
    }
  }

  private static JsonValue elementAt(JsonValue array, String segment) {
    if (segment.isEmpty()) {
      return null;
    }
    for (int index = 0; index < segment.length(); index++) {
      char digit = segment.charAt(index);
      if (digit < '0' || digit > '9') {
        return null;
      }
    }
    try {
      int position = Integer.parseInt(segment);
      List<JsonValue> list = array.elements;
      return position >= 0 && position < list.size() ? list.get(position) : null;
    } catch (NumberFormatException beyondArrayLength) {
      return null;
    }
  }

  @Override
  public String toString() {
    return switch (kind) {
      case OBJECT -> "object(" + members.size() + " members)";
      case ARRAY -> "array(" + elements.size() + " elements)";
      case STRING -> "string(" + text.length() + " chars)";
      case NUMBER -> "number(" + text + ")";
      default -> kind.name().toLowerCase(java.util.Locale.ROOT);
    };
  }

  /** The two builders, one shape each: nothing here accumulates state that outlives its {@code build()}. */
  static final class Builder {

    private Builder() {}

    /** An object under construction; keys are checked for duplicates as they arrive, not at build time. */
    public static final class Object {

      private final Map<String, JsonValue> members = new LinkedHashMap<>();

      /**
       * Add one member.
       *
       * @param name the member name, never null
       * @param value the member value, never null
       * @return this builder
       * @throws NullPointerException if a name or value is null
       * @throws IllegalArgumentException if the name is already present
       */
      public Object put(String name, JsonValue value) {
        Objects.requireNonNull(name, "the member name; a member with no name is not a member");
        Objects.requireNonNull(value, "the member value for '" + name + "'; JSON spells absence as null");
        if (members.containsKey(name)) {
          throw new IllegalArgumentException("duplicate member '" + name + "'; an object holds each name once,"
              + " which is the same rule the reader enforces");
        }
        members.put(name, value);
        return this;
      }

      /** @return the finished object value */
      public JsonValue build() {
        return new JsonValue(Kind.OBJECT,
            java.util.Collections.unmodifiableMap(new LinkedHashMap<>(members)), null, null);
      }
    }

    /** An array under construction. */
    public static final class Array {

      private final List<JsonValue> items = new ArrayList<>();

      /**
       * Append one element.
       *
       * @param value the element, never null
       * @return this builder
       * @throws NullPointerException if the value is null
       */
      public Array add(JsonValue value) {
        Objects.requireNonNull(value, "the array element; JSON spells absence as null");
        items.add(value);
        return this;
      }

      /** @return the finished array value */
      public JsonValue build() {
        return new JsonValue(Kind.ARRAY, null, List.copyOf(items), null);
      }
    }
  }

  /** The RFC 8259 number grammar, shared by the reader and {@link #ofNumber}. */
  static final class Grammar {

    private Grammar() {}

    /**
     * Check one number text against the grammar: optional minus, integer part without leading zero, optional
     * fraction and exponent, all ASCII.
     *
     * @param text the candidate
     * @throws IllegalArgumentException when the text is not exactly one JSON number
     */
    static void checkNumber(String text) {
      int position = 0;
      int length = text.length();
      if (position < length && text.charAt(position) == '-') {
        position++;
      }
      int integerEnd = digits(text, position, 1);
      if (integerEnd < 0) {
        throw new IllegalArgumentException("a JSON number requires an integer part: " + quoted(text));
      }
      position = integerEnd;
      if (position < length && text.charAt(position) == '.') {
        position++;
        int fractionEnd = digits(text, position, 1);
        if (fractionEnd < 0) {
          throw new IllegalArgumentException("a fraction needs at least one digit: " + quoted(text));
        }
        position = fractionEnd;
      }
      if (position < length && (text.charAt(position) == 'e' || text.charAt(position) == 'E')) {
        position++;
        if (position < length && (text.charAt(position) == '+' || text.charAt(position) == '-')) {
          position++;
        }
        int exponentEnd = digits(text, position, 1);
        if (exponentEnd < 0) {
          throw new IllegalArgumentException("an exponent needs at least one digit: " + quoted(text));
        }
        position = exponentEnd;
      }
      if (position != length) {
        throw new IllegalArgumentException("trailing characters after the number: " + quoted(text));
      }
    }

    /**
     * Read ASCII digits starting at {@code position}; {@code minimum} digits are required.
     *
     * @return the index after the last digit, or -1 when fewer than {@code minimum} digits were found
     */
    static int digits(String text, int position, int minimum) {
      int start = position;
      int length = text.length();
      while (position < length && text.charAt(position) >= '0' && text.charAt(position) <= '9') {
        position++;
      }
      return position - start >= minimum ? position : -1;
    }

    static String quoted(String held) {
      return "\"" + held + "\"";
    }
  }
}

package com.barezen.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The module entry point: parse JSON text into an immutable {@link JsonValue} tree, and write a tree back to text.
 *
 * <p><b>The grammar is RFC 8259, strictly.</b> A parser is the input boundary of whatever application runs it, so the
 * same rule the adapters apply to request targets applies here: what the standard does not define is refused, not
 * interpreted. Leading zeros, {@code NaN}, {@code Infinity}, single quotes, trailing commas, raw control characters in
 * strings, unknown escapes and empty input all fail with a {@link JsonException} naming the character position.
 *
 * <p>Three refusals are decisions beyond the grammar, each with a named reason:
 *
 * <ul>
 *   <li><b>duplicate object keys fail the parse.</b> RFC 8259 says names should be unique and leaves behaviour to
 *       implementations; folding silently keeps one of two values, which is the same "which one won" ambiguity
 *       {@code Headers} refuses by keeping every field line. A document with a repeated name is a document two readers
 *       would answer differently, so it is refused at this one boundary instead of answered arbitrarily downstream;
 *   <li><b>nesting deeper than 64 levels fails the parse.</b> A recursive descent parser is a stack, and a document
 *       built as {@code [[[[...]]]]} is the cheapest denial of service there is: a few thousand brackets can exhaust
 *       the thread's stack before any allocation limit is consulted. The bound is far above any honest document this
 *       framework's consumers produce and far below where a 512 KiB thread stack dies;
 *   <li><b>a lone surrogate escape fails the parse, and a lone surrogate string fails the write.</b> A surrogate half
 *       without its pair has no character, so no encoding — UTF-8 on the wire included — can carry it. Refusing at the
 *       boundary keeps the failure where the text is available for diagnosis, rather than as a replacement character
 *       quietly substituted downstream.
 * </ul>
 *
 * <p><b>Numbers are kept as text.</b> {@code long} and {@code double} cannot hold every JSON number — an eighteen-digit
 * identifier and {@code 1e999} are both valid documents — so the tree keeps what arrived and typed accessors convert
 * on demand. A consumer that reads {@code asLong} states the range it needs; nothing here rounds on its behalf.
 *
 * <p>Instances are stateless; the parser is a stack-local object per call, so {@link #parse} is safe to call
 * concurrently.
 */
public final class Json {

  /** The maximum nesting depth of objects and arrays combined. */
  public static final int MAX_DEPTH = 64;

  private Json() {}

  /**
   * Parse JSON text into a value tree.
   *
   * @param json the text to parse, never null
   * @return the root value, never null
   * @throws NullPointerException if {@code json} is null
   * @throws JsonException if the text is not a single valid JSON document under this module's rules
   */
  public static JsonValue parse(String json) {
    Objects.requireNonNull(json, "the JSON text to parse; there is nothing to read from a null string");
    Reader reader = new Reader(json);
    reader.skipWhitespace();
    JsonValue value = reader.readValue(0);
    reader.skipWhitespace();
    if (!reader.atEnd()) {
      throw JsonException.at(reader.position, "unexpected content after the document");
    }
    return value;
  }

  /**
   * Write a value tree as compact JSON text.
   *
   * <p>Objects are written in member order, arrays in element order, numbers exactly as their text says, strings with
   * the two-character escapes and the {@code \\u00xx} form for control characters. No whitespace is emitted, so the
   * same tree always produces the same bytes.
   *
   * @param value the tree to write, never null
   * @return the JSON text, never null
   * @throws NullPointerException if {@code value} is null
   * @throws JsonException if a string in the tree holds a lone surrogate, which no encoding can carry
   */
  public static String write(JsonValue value) {
    Objects.requireNonNull(value, "the value to write; there is nothing to write from a null tree");
    StringBuilder out = new StringBuilder();
    Writer.append(out, value);
    return out.toString();
  }

  private static final class Reader {

    private final String input;
    private int position;

    Reader(String input) {
      this.input = input;
    }

    boolean atEnd() {
      return position >= input.length();
    }

    void skipWhitespace() {
      while (position < input.length()) {
        char character = input.charAt(position);
        if (character != ' ' && character != '\t' && character != '\n' && character != '\r') {
          return;
        }
        position++;
      }
    }

    JsonValue readValue(int depth) {
      if (depth >= Json.MAX_DEPTH) {
        throw JsonException.at(position, "nesting deeper than " + Json.MAX_DEPTH + " levels; a recursive parser is"
            + " a stack, and an unbounded document is how it is spent");
      }
      if (atEnd()) {
        throw JsonException.at(position, "unexpected end of input");
      }
      char character = input.charAt(position);
      switch (character) {
        case '{':
          return readObject(depth);
        case '[':
          return readArray(depth);
        case '"':
          return JsonValue.of(readString());
        case 't':
          expectLiteral("true");
          return JsonValue.TRUE;
        case 'f':
          expectLiteral("false");
          return JsonValue.FALSE;
        case 'n':
          expectLiteral("null");
          return JsonValue.NULL;
        default:
          if (character == '-' || (character >= '0' && character <= '9')) {
            return readNumber();
          }
          throw JsonException.at(position, "unexpected character " + JsonValue.Grammar.quoted(String.valueOf(character)));
      }
    }

    private JsonValue readObject(int depth) {
      position++;
      skipWhitespace();
      if (peek() == '}') {
        position++;
        return JsonValue.object().build();
      }
      List<String> seen = new ArrayList<>();
      Map<String, JsonValue> members = new java.util.LinkedHashMap<>();
      while (true) {
        skipWhitespace();
        if (peek() != '"') {
          throw JsonException.at(position, "an object member must begin with a quoted name");
        }
        String name = readString();
        if (members.containsKey(name)) {
          throw JsonException.at(position, "duplicate key " + JsonValue.Grammar.quoted(name)
              + "; two members of one name would let two readers answer the same document differently");
        }
        seen.add(name);
        skipWhitespace();
        if (peek() != ':') {
          throw JsonException.at(position, "expected ':' after the member name");
        }
        position++;
        skipWhitespace();
        members.put(name, readValue(depth + 1));
        skipWhitespace();
        char next = peek();
        if (next == ',') {
          position++;
        } else if (next == '}') {
          position++;
          return new JsonValue(JsonValue.Kind.OBJECT, java.util.Collections.unmodifiableMap(members), null, null);
        } else {
          throw JsonException.at(position, "expected ',' or '}' after a member");
        }
      }
    }

    private JsonValue readArray(int depth) {
      position++;
      skipWhitespace();
      if (peek() == ']') {
        position++;
        return JsonValue.array().build();
      }
      List<JsonValue> items = new ArrayList<>();
      while (true) {
        skipWhitespace();
        items.add(readValue(depth + 1));
        skipWhitespace();
        char next = peek();
        if (next == ',') {
          position++;
        } else if (next == ']') {
          position++;
          return new JsonValue(JsonValue.Kind.ARRAY, null, List.copyOf(items), null);
        } else {
          throw JsonException.at(position, "expected ',' or ']' after an element");
        }
      }
    }

    private String readString() {
      position++;
      StringBuilder out = new StringBuilder();
      while (true) {
        if (atEnd()) {
          throw JsonException.at(position, "unterminated string");
        }
        char character = input.charAt(position++);
        if (character == '"') {
          return out.toString();
        }
        if (character == '\\') {
          readEscape(out);
        } else if (character < 0x20) {
          throw JsonException.at(position - 1, "an unescaped control character; RFC 8259 requires \\u00"
              + String.format("%02x", (int) character) + " or the two-character escape");
        } else {
          out.append(character);
        }
      }
    }

    private void readEscape(StringBuilder out) {
      if (atEnd()) {
        throw JsonException.at(position, "unterminated escape");
      }
      char escape = input.charAt(position++);
      switch (escape) {
        case '"':
          out.append('"');
          return;
        case '\\':
          out.append('\\');
          return;
        case '/':
          out.append('/');
          return;
        case 'b':
          out.append('\b');
          return;
        case 'f':
          out.append('\f');
          return;
        case 'n':
          out.append('\n');
          return;
        case 'r':
          out.append('\r');
          return;
        case 't':
          out.append('\t');
          return;
        case 'u':
          out.appendCodePoint(readUnicodeEscape());
          return;
        default:
          throw JsonException.at(position - 1, "unknown escape \\" + escape
              + "; RFC 8259 defines none beyond the two-character set and \\uXXXX");
      }
    }

    /**
     * Read one {@code \\uXXXX} escape as a code point: a high surrogate must be followed by its low pair, and a low
     * surrogate alone is refused. A lone half names no character, so it would be silently lost by any encoder.
     */
    private int readUnicodeEscape() {
      int first = hexDigits();
      if (first >= 0xD800 && first <= 0xDBFF) {
        if (position + 1 >= input.length() || input.charAt(position) != '\\'
            || input.charAt(position + 1) != 'u') {
          throw JsonException.at(position - 6, "a high surrogate escape must be followed by its low pair;"
              + " a lone half names no character and cannot be encoded");
        }
        position += 2;
        int second = hexDigits();
        if (second < 0xDC00 || second > 0xDFFF) {
          throw JsonException.at(position - 6, "the second escape must be a low surrogate; got another high half");
        }
        return Character.toCodePoint((char) first, (char) second);
      }
      if (first >= 0xDC00 && first <= 0xDFFF) {
        throw JsonException.at(position - 6, "a low surrogate escape without its high half names no character");
      }
      return first;
    }

    private int hexDigits() {
      if (input.length() - position < 4) {
        throw JsonException.at(position, "a Unicode escape requires exactly four hexadecimal digits");
      }
      int value = 0;
      for (int index = 0; index < 4; index++) {
        char digit = input.charAt(position + index);
        int contribution;
        if (digit >= '0' && digit <= '9') {
          contribution = digit - '0';
        } else if (digit >= 'a' && digit <= 'f') {
          contribution = digit - 'a' + 10;
        } else if (digit >= 'A' && digit <= 'F') {
          contribution = digit - 'A' + 10;
        } else {
          throw JsonException.at(position + index,
              "a Unicode escape requires four ASCII hexadecimal digits; got " + JsonValue.Grammar.quoted(String.valueOf(digit)));
        }
        value = (value << 4) | contribution;
      }
      position += 4;
      return value;
    }

    private JsonValue readNumber() {
      int start = position;
      if (peek() == '-') {
        position++;
      }
      int integerEnd;
      if (peek() == '0') {
        position++;
        integerEnd = position;
      } else {
        integerEnd = JsonValue.Grammar.digits(input, position, 1);
        if (integerEnd < 0) {
          throw JsonException.at(position, "a number requires an integer part");
        }
        position = integerEnd;
      }
      if (!atEnd() && input.charAt(position) == '.') {
        position++;
        int fractionEnd = JsonValue.Grammar.digits(input, position, 1);
        if (fractionEnd < 0) {
          throw JsonException.at(position, "a fraction needs at least one digit");
        }
        position = fractionEnd;
      }
      if (!atEnd() && (input.charAt(position) == 'e' || input.charAt(position) == 'E')) {
        position++;
        if (!atEnd() && (input.charAt(position) == '+' || input.charAt(position) == '-')) {
          position++;
        }
        int exponentEnd = JsonValue.Grammar.digits(input, position, 1);
        if (exponentEnd < 0) {
          throw JsonException.at(position, "an exponent needs at least one digit");
        }
        position = exponentEnd;
      }
      return new JsonValue(JsonValue.Kind.NUMBER, null, null, input.substring(start, position));
    }

    private void expectLiteral(String literal) {
      if (!input.regionMatches(position, literal, 0, literal.length())) {
        throw JsonException.at(position, "expected " + JsonValue.Grammar.quoted(literal));
      }
      position += literal.length();
    }

    private char peek() {
      if (atEnd()) {
        throw JsonException.at(position, "unexpected end of input");
      }
      return input.charAt(position);
    }
  }

  private static final class Writer {

    private Writer() {}

    static void append(StringBuilder out, JsonValue value) {
      switch (value.kind) {
        case OBJECT -> appendObject(out, value.members);
        case ARRAY -> appendArray(out, value.elements);
        case STRING -> appendString(out, value.text);
        case NUMBER -> out.append(value.text);
        case TRUE -> out.append("true");
        case FALSE -> out.append("false");
        case NULL -> out.append("null");
      }
    }

    private static void appendObject(StringBuilder out, Map<String, JsonValue> members) {
      out.append('{');
      boolean first = true;
      for (Map.Entry<String, JsonValue> member : members.entrySet()) {
        if (!first) {
          out.append(',');
        }
        first = false;
        appendString(out, member.getKey());
        out.append(':');
        append(out, member.getValue());
      }
      out.append('}');
    }

    private static void appendArray(StringBuilder out, List<JsonValue> elements) {
      out.append('[');
      for (int index = 0; index < elements.size(); index++) {
        if (index > 0) {
          out.append(',');
        }
        append(out, elements.get(index));
      }
      out.append(']');
    }

    private static void appendString(StringBuilder out, String held) {
      out.append('"');
      for (int index = 0; index < held.length(); index++) {
        char character = held.charAt(index);
        switch (character) {
          case '"' -> out.append("\\\"");
          case '\\' -> out.append("\\\\");
          case '\b' -> out.append("\\b");
          case '\f' -> out.append("\\f");
          case '\n' -> out.append("\\n");
          case '\r' -> out.append("\\r");
          case '\t' -> out.append("\\t");
          default -> {
            if (character < 0x20) {
              out.append(String.format("\\u%04x", (int) character));
            } else if (character >= 0xD800 && character <= 0xDFFF) {
              throw JsonException.write("the string holds a lone surrogate at index " + index
                  + "; a surrogate half names no character and no encoding can carry it");
            } else {
              out.append(character);
            }
          }
        }
      }
      out.append('"');
    }
  }
}

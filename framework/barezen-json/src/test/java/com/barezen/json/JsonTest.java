package com.barezen.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The JSON contract: strict RFC 8259 grammar, duplicate keys refused, depth bounded, lone surrogates refused, and
 * numbers kept as the text they arrived in.
 *
 * <p>Grouped by rule rather than by method, because a method-level test of {@code parse} would pass whether duplicate
 * keys were refused or silently folded.
 */
class JsonTest {

  @Nested
  @DisplayName("objects parse as an ordered, immutable map")
  class ObjectParsing {

    @Test
    void parsesAnObjectWithMembersInDocumentOrder() {
      JsonValue value = Json.parse("{\"b\":2,\"a\":1}");

      assertThat(value.isObject()).isTrue();
      assertThat(value.members().keySet()).containsExactly("b", "a");
      assertThat(value.members().get("a").asNumberText()).contains("1");
    }

    @Test
    void parsesAnEmptyObject() {
      JsonValue value = Json.parse("{}");

      assertThat(value.isObject()).isTrue();
      assertThat(value.members()).isEmpty();
    }

    @Test
    void refusesADuplicateKeyInsteadOfSilentlyKeepingOneValue() {
      assertThatThrownBy(() -> Json.parse("{\"a\":1,\"a\":2}"))
          .isInstanceOf(JsonException.class)
          .hasMessageContaining("duplicate key");
    }
  }

  @Nested
  @DisplayName("arrays parse as an ordered, immutable list")
  class ArrayParsing {

    @Test
    void parsesAnArrayWithElementsInOrder() {
      JsonValue value = Json.parse("[1,\"two\",null,true,false,{\"x\":0},[]]");

      assertThat(value.isArray()).isTrue();
      assertThat(value.elements()).hasSize(7);
      assertThat(value.elements().get(0).asNumberText()).contains("1");
      assertThat(value.elements().get(1).asString()).contains("two");
      assertThat(value.elements().get(2).isNull()).isTrue();
      assertThat(value.elements().get(3).isTrue()).isTrue();
      assertThat(value.elements().get(4).isFalse()).isTrue();
      assertThat(value.elements().get(5).isObject()).isTrue();
      assertThat(value.elements().get(6).isArray()).isTrue();
    }

    @Test
    void parsesAnEmptyArray() {
      assertThat(Json.parse("[]").elements()).isEmpty();
    }
  }

  @Nested
  @DisplayName("scalars parse and keep their source text for numbers")
  class ScalarParsing {

    @Test
    void parsesTheFiveScalarKinds() {
      assertThat(Json.parse("null").isNull()).isTrue();
      assertThat(Json.parse("true").isTrue()).isTrue();
      assertThat(Json.parse("false").isFalse()).isTrue();
      assertThat(Json.parse("42").asNumberText()).contains("42");
      assertThat(Json.parse("\"hi\"").asString()).contains("hi");
    }

    @Test
    void keepsTheNumberAsTheTextItArrivedIn() {
      assertThat(Json.parse("3.14").asNumberText()).contains("3.14");
      assertThat(Json.parse("-0.5e10").asNumberText()).contains("-0.5e10");
      assertThat(Json.parse("1E+2").asNumberText()).contains("1E+2");
    }

    @Test
    void refusesLeadingZerosAndLoneMinusAndLoneDot() {
      assertThatThrownBy(() -> Json.parse("01")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("-")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse(".5")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("1.")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("1e")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("+1")).isInstanceOf(JsonException.class);
    }

    @Test
    void refusesNaNAndInfinitySpellings() {
      assertThatThrownBy(() -> Json.parse("NaN")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("Infinity")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("-Infinity")).isInstanceOf(JsonException.class);
    }
  }

  @Nested
  @DisplayName("strings decode escapes and refuse what RFC 8259 does not define")
  class StringParsing {

    @Test
    void decodesEveryTwoCharacterEscape() {
      assertThat(Json.parse("\"a\\\"b\\\\c\\/d\\be\\ff\\ng\\rh\\ti\"").asString())
          .contains("a\"b\\c/d\be\ff\ng\rh\ti");
    }

    @Test
    void decodesUnicodeEscapesIncludingSurrogatePairs() {
      assertThat(Json.parse("\"\\u0041\"").asString()).contains("A");
      assertThat(Json.parse("\"\\u00e9\"").asString()).contains("é");
      assertThat(Json.parse("\"\\ud83d\\ude00\"").asString()).contains("\ud83d\ude00");
    }

    @Test
    void refusesALoneSurrogateEscapeBecauseNoEncodingCanCarryIt() {
      assertThatThrownBy(() -> Json.parse("\"\\ud83d\"")).isInstanceOf(JsonException.class)
          .hasMessageContaining("surrogate");
      assertThatThrownBy(() -> Json.parse("\"\\ude00\"")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("\"\\ud83dx\"")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("\"\\ud83d\\ud83d\"")).isInstanceOf(JsonException.class);
    }

    @Test
    void refusesRawControlCharactersAndUnknownEscapes() {
      assertThatThrownBy(() -> Json.parse("\"a\nb\"")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("\"a\tb\"")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("\"\\x41\"")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("\"\\'\"")).isInstanceOf(JsonException.class);
    }

    @Test
    void refusesAnUnterminatedStringAndShortUnicodeEscape() {
      assertThatThrownBy(() -> Json.parse("\"abc")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("\"\\u12\"")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("\"\\u12g4\"")).isInstanceOf(JsonException.class);
    }
  }

  @Nested
  @DisplayName("structure and whitespace rules")
  class StructureRules {

    @Test
    void ignoresWhitespaceBetweenTokens() {
      JsonValue value = Json.parse("  { \"a\" : [ 1 , 2 ] }\n\t ");

      assertThat(value.members().get("a").elements()).hasSize(2);
    }

    @Test
    void refusesTrailingContentAndEmptyInput() {
      assertThatThrownBy(() -> Json.parse("{} trailing")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("   ")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("{\"a\":1,}")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("[1,]")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("{")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("[")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("{\"a\"}")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("{\"a\":}")).isInstanceOf(JsonException.class);
      assertThatThrownBy(() -> Json.parse("[1 2]")).isInstanceOf(JsonException.class);
    }

    @Test
    void refusesNestingDeeperThanTheBoundBecauseRecursionIsAStack() {
      StringBuilder deep = new StringBuilder();
      for (int level = 0; level < 64; level++) {
        deep.append('[');
      }
      for (int level = 0; level < 64; level++) {
        deep.append(']');
      }
      assertThat(Json.parse(deep.toString()).elements()).hasSize(1);

      StringBuilder tooDeep = new StringBuilder();
      for (int level = 0; level < 65; level++) {
        tooDeep.append('[');
      }
      for (int level = 0; level < 65; level++) {
        tooDeep.append(']');
      }
      assertThatThrownBy(() -> Json.parse(tooDeep.toString())).isInstanceOf(JsonException.class)
          .hasMessageContaining("nesting deeper than");
    }
  }

  @Nested
  @DisplayName("the value tree is typed and immutable")
  class ValueType {

    @Test
    void accessorsAreTypedAndAbsentOnesAnswerEmpty() {
      JsonValue value = Json.parse("{\"name\":\"ada\",\"count\":7,\"flag\":true,\"gone\":null,\"list\":[1,2]}");

      assertThat(value.at("name")).hasValueSatisfying(v -> assertThat(v.asString()).contains("ada"));
      assertThat(value.at("count")).hasValueSatisfying(v -> assertThat(v.asLong()).contains(7L));
      assertThat(value.at("count")).hasValueSatisfying(v -> assertThat(v.asDouble()).contains(7.0d));
      assertThat(value.at("flag")).hasValueSatisfying(v -> assertThat(v.asBoolean()).contains(true));
      assertThat(value.at("gone")).hasValueSatisfying(v -> assertThat(v.isNull()).isTrue());
      assertThat(value.at("list")).hasValueSatisfying(v -> assertThat(v.elements()).hasSize(2));
      assertThat(value.at("missing")).isEmpty();
      assertThat(value.at("name")).hasValueSatisfying(v -> assertThat(v.asLong()).isEmpty());
      assertThat(value.at("name")).hasValueSatisfying(v -> assertThat(v.asBoolean()).isEmpty());
      assertThat(value.at("gone")).hasValueSatisfying(v -> assertThat(v.asString()).isEmpty());
    }

    @Test
    void atNavigatesThroughObjectsAndArrays() {
      JsonValue value = Json.parse("{\"a\":{\"b\":[10,20,{\"c\":\"end\"}]}}");

      assertThat(value.at("a.b.1")).hasValueSatisfying(v -> assertThat(v.asLong()).contains(20L));
      assertThat(value.at("a.b.2.c")).hasValueSatisfying(v -> assertThat(v.asString()).contains("end"));
      assertThat(value.at("a.b.9")).isEmpty();
      assertThat(value.at("a.x")).isEmpty();
    }

    @Test
    void membersAndElementsAreDefensiveCopies() {
      JsonValue value = Json.parse("{\"a\":[1]}");

      List<JsonValue> elements = value.at("a").orElseThrow().elements();
      assertThatThrownBy(elements::clear).isInstanceOf(UnsupportedOperationException.class);
      Map<String, JsonValue> members = value.members();
      assertThatThrownBy(() -> members.put("b", JsonValue.NULL)).isInstanceOf(UnsupportedOperationException.class);
      assertThat(value.at("a").orElseThrow().elements()).hasSize(1);
    }
  }

  @Nested
  @DisplayName("writing produces compact, deterministic, escaped output")
  class Writing {

    @Test
    void writesParsedInputBackByteIdenticallyForCanonicalShapes() {
      assertThat(Json.write(Json.parse("{\"a\":1,\"b\":[true,null],\"c\":\"x\"}")))
          .isEqualTo("{\"a\":1,\"b\":[true,null],\"c\":\"x\"}");
    }

    @Test
    void keepsNumbersAsTheirSourceText() {
      assertThat(Json.write(Json.parse("1E+2"))).isEqualTo("1E+2");
      assertThat(Json.write(Json.parse("-0.5e10"))).isEqualTo("-0.5e10");
    }

    @Test
    void escapesStringsOnTheWayOut() {
      assertThat(Json.write(Json.parse("\"quote\\\"back\\\\slash\\\"\"")))
          .isEqualTo("\"quote\\\"back\\\\slash\\\"\"");
      assertThat(Json.write(Json.parse("\"line\\nfeed\""))).isEqualTo("\"line\\nfeed\"");
      assertThat(Json.write(Json.parse("\"tab\\tchar\""))).isEqualTo("\"tab\\tchar\"");
      assertThat(Json.write(Json.parse("\"\\u0001\""))).isEqualTo("\"\\u0001\"");
    }

    @Test
    void ordersObjectMembersInInsertionOrderNotHashOrder() {
      JsonValue object = JsonValue.object()
          .put("zeta", JsonValue.of(1))
          .put("alpha", JsonValue.of(2))
          .build();

      assertThat(Json.write(object)).isEqualTo("{\"zeta\":1,\"alpha\":2}");
    }

    @Test
    void writesBuiltTrees() {
      JsonValue tree = JsonValue.object()
          .put("name", JsonValue.of("ada"))
          .put("tags", JsonValue.array().add(JsonValue.of("x")).add(JsonValue.of("y")).build())
          .put("ok", JsonValue.TRUE)
          .put("nothing", JsonValue.NULL)
          .build();

      assertThat(Json.write(tree))
          .isEqualTo("{\"name\":\"ada\",\"tags\":[\"x\",\"y\"],\"ok\":true,\"nothing\":null}");
    }

    @Test
    void refusesALoneSurrogateAtWriteTimeBecauseItCannotBeEncoded() {
      assertThatThrownBy(() -> Json.write(JsonValue.of("\ud83d"))).isInstanceOf(JsonException.class)
          .hasMessageContaining("surrogate");
    }
  }

  @Nested
  @DisplayName("failures are JsonException naming the position, never a raw runtime exception")
  class FailureSemantics {

    @Test
    void namesTheCharacterPositionOfTheFailure() {
      assertThatThrownBy(() -> Json.parse("{\"a\":1,\"b\":tru}"))
          .isInstanceOf(JsonException.class)
          .hasMessageContaining("11");
    }

    @Test
    void refusesNullInput() {
      assertThatThrownBy(() -> Json.parse(null)).isInstanceOf(NullPointerException.class);
      assertThatThrownBy(() -> Json.write(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void failureMessagesCarryNoControlCharacterFromTheInput() {
      String withRawNewline = "\"abc\"\n\"def\"";
      assertThatThrownBy(() -> Json.parse(withRawNewline)).isInstanceOf(JsonException.class)
          .hasMessageNotContaining("\n");
      String withUnexpectedChar = "{\"a\":1\u0007}";
      assertThatThrownBy(() -> Json.parse(withUnexpectedChar)).isInstanceOf(JsonException.class)
          .hasMessageNotContaining("\u0007");
    }
  }
}

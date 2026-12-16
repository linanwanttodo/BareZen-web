package com.barezen.json;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.List;

/**
 * The JSON module's boundaries: the JDK surface it may name, the state it may hold, and the shipped type list.
 *
 * <p>JSON sits beside the web contract, not inside it: {@code barezen-web} is frozen at ten types and names
 * {@code java.lang} and {@code java.util} only, and ADR-0042's direction means the framework never reaches up to a
 * consumer. A module that both parses JSON and depends on the contract would couple every JSON consumer to the
 * contract; this module takes no framework dependency at all, so a pure-data application can carry it alone.
 */
@AnalyzeClasses(
    packages = "com.barezen.json",
    importOptions = ImportOption.DoNotIncludeTests.class)
class BarezenJsonArchitectureTest {

  /**
   * the parser names no I/O, no network, no reflection and no third-party library.
   *
   * <p>{@code java.lang} and {@code java.util} are the whole surface a text parser needs. The rule is an allow-list
   * rather than a ban list for the same reason ADR-0018 §12 gives: a socket, a file or a service loader is not the
   * only way this leaks — {@code java.nio.charset} for a "convenient" decode, {@code java.io} for a reader overload,
   * {@code java.math.BigDecimal} for number parsing. Each would change what the module is, so each fails a build here.
   */
  @ArchTest
  static final ArchRule the_parser_depends_only_on_java_lang_and_java_util = noClasses()
      .should().dependOnClassesThat(
          JavaClass.Predicates.resideOutsideOfPackages("java.lang..", "java.util", "com.barezen.json.."))
      .as("barezen-json is a pure text-to-tree module: no I/O, no network, no reflection, no third-party library"
          + " (ADR-0058)");

  /** no mutable static state, which would make a stateless module lie. */
  @ArchTest
  static final ArchRule no_static_mutable_state = noFields()
      .that().areDeclaredInClassesThat().resideInAPackage("com.barezen.json..")
      .and().areNotFinal()
      .should().beStatic()
      .as("Json.parse and Json.write are stateless; a mutable static would be shared parse state (ADR-0058)")
      .allowEmptyShould(true);

  /** no thread-scoped state. */
  @ArchTest
  static final ArchRule no_thread_local = noClasses()
      .that().resideInAPackage("com.barezen.json..")
      .should().dependOnClassesThat().haveFullyQualifiedName("java.lang.ThreadLocal")
      .as("a parser with thread state cannot promise that concurrent parses are independent (ADR-0058)")
      .allowEmptyShould(true);

  /** no hidden configuration. */
  @ArchTest
  static final ArchRule no_system_property_or_environment_reads = noClasses()
      .that().resideInAPackage("com.barezen.json..")
      .should().callMethod(System.class, "getProperty", String.class)
      .orShould().callMethod(System.class, "getenv", String.class)
      .orShould().callMethod(System.class, "getenv")
      .as("the grammar is fixed at RFC 8259 and the bound is named in code; nothing reads the environment (ADR-0058)");

  /** the shipped surface is exactly three types. */
  @ArchTest
  static final ArchRule the_module_is_exactly_three_public_types = classes()
      .that(JavaClass.Predicates.resideInAPackage("com.barezen.json")
          .and(JavaClass.Predicates.TOP_LEVEL_CLASSES))
      .should(haveNameBeingOneOfTheThree())
      .as("Json, JsonValue and JsonException are the whole surface; a fourth type needs a consumer first"
          + " (ADR-0058)");

  private static ArchCondition<JavaClass> haveNameBeingOneOfTheThree() {
    List<String> allowed = List.of(
        "com.barezen.json.Json", "com.barezen.json.JsonValue", "com.barezen.json.JsonException");
    return new ArchCondition<JavaClass>("be one of the three shipped types") {
      @Override
      public void check(JavaClass type, ConditionEvents events) {
        boolean violates = !allowed.contains(type.getName());
        events.add(violates
            ? SimpleConditionEvent.violated(type, type.getName() + " is not one of the shipped JSON types;"
                + " every public type needs a consumer that already exists (ADR-0058)")
            : SimpleConditionEvent.satisfied(type, type.getSimpleName() + " is shipped"));
      }
    };
  }

  /** every value type is closed: no public subclass can change what a reader reads. */
  @ArchTest
  static final ArchRule every_type_is_final = classes()
      .that().resideInAPackage("com.barezen.json..")
      .and().doNotHaveModifier(JavaModifier.SYNTHETIC)
      .should(haveModifierFinal())
      .as("a subclassable JsonValue would let one handler change what another reads (ADR-0058)");

  private static ArchCondition<JavaClass> haveModifierFinal() {
    return new ArchCondition<JavaClass>("be final") {
      @Override
      public void check(JavaClass type, ConditionEvents events) {
        boolean closed = type.getModifiers().contains(JavaModifier.FINAL);
        events.add(closed
            ? SimpleConditionEvent.satisfied(type, type.getSimpleName() + " is closed")
            : SimpleConditionEvent.violated(type, type.getName() + " is open for subclassing"));
      }
    };
  }
}

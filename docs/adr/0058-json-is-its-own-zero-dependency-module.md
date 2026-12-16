# ADR-0058: JSON Is Its Own Zero-Dependency Module, Strict at the Grammar and Order-Preserving at the Tree

## Status

accepted
Date: 2026-11-28
Decides: where JSON parsing and writing live in a framework whose contract is frozen at ten types, what grammar the parser accepts (RFC 8259 in full, with named refusals), what a parsed number is, what a parsed tree preserves and refuses, how deep recursion may go, what the writer emits, and what the failure shape is
Related: ADR-0018 §12 (the web contract names `java.lang` and `java.util` only, and lists "a JSON library" among the things it does not carry), ADR-0051 (the capability-module pattern: one dependency, a BOM entry, a leaf consumer), ADR-0042 (plugins sit above the contract, never inside it), ADR-0001 (the JDK is the only foundation, so no Jackson, no Gson), ADR-0057 (the console and the TestKit each carry private JSON code that this module replaces for new consumers)

## Context

Three places in this repository need JSON and none of them can share anything. The console application parses form
bodies and writes JSON views with a private parser inside `app/`. The TestKit navigates response bodies with a
package-private `JsonValue` in `barezen-testkit`. The OpenAPI generator builds JSON by hand with its own string
escaping. Each is closed to the application developer: an application receiving a JSON request body on the web
contract has been given nothing, because the contract itself cannot carry the answer — ADR-0018 §12 freezes
`barezen-web` at ten public types that name `java.lang` and `java.util` and nothing else, and the ArchUnit
allow-list (`the_contract_is_exactly_the_ten_contracted_types`) fails the build on an eleventh type.

The two escape hatches the repository already has are both wrong here. A capability module like
`barezen-content` takes the one dependency its job needs (`barezen-web`), but a JSON module does not need the
contract at all: parsing a tree of text has nothing to ask a `Router`. And the plugin direction (ADR-0042) puts
extensions above the framework, which a parsing primitive is not — it is a leaf capability an application composes
in, the way it composes `barezen-content`.

## Problem

- Where a JSON parser lives when the contract is frozen and a dependency on the contract would be a liability, not a feature.
- Which grammar the parser accepts, and where strictness stops (duplicate keys, control characters, surrogate halves, trailing content).
- What a parsed number is when `long` and `double` both lose information.
- What the tree preserves (member order, number spelling) and what it refuses (NaN, infinity, lone surrogates, unbounded nesting).
- What the failure shape is for a consumer that wants to answer a malformed body with a 400 rather than a 500.

## Options Considered

**A — widen the web contract with a JSON type.** Refused by rule, not by taste: the ten-type allow-list is
ADR-0018 §12's own enforcement, and the record lists "a JSON library" among the things the contract does not carry.
Relaxing it for this module would let the next one in too.

**B — a plugin or extension above the framework.** Refused: ADR-0042's direction is for components that consume the
contract, and a JSON parser consumes none of it. It would also make the dependency arrow point the wrong way for a
pure-data application that wants to parse a config file and never opens a socket.

**C — chosen: a new module `framework/barezen-json` with zero dependencies.** Not even `barezen-web`. The module
speaks `java.lang` and `java.util` and nothing else, so a config-file reader can carry it alone and an HTTP
application composes it with the contract at its own assembly. It joins the BOM and the reactor like every
capability module before it, and nothing in the framework depends on it.

## Decision

### 1. The grammar is RFC 8259, all of it, and the refusals are named

The parser accepts the full grammar: objects, arrays, the five value kinds, four whitespace characters, all escape
sequences including surrogate pairs, and the number grammar including exponents. It refuses, each with the character
position named: duplicate object keys (two members of one name would let two readers answer the same document
differently), raw control characters inside strings (a tab pasted into JSON is a corruption, not formatting),
trailing content after the root value, a lone surrogate escape (a high surrogate must be followed by its low pair; a
low surrogate must not arrive alone — no encoding can carry a half, so it is refused at parse rather than mangled at
write), numbers with leading zeros, a bare `.5`, `1.`, `1e`, `+1`, and any non-finite form. Whitespace between
tokens is accepted everywhere the grammar allows it, not only where the first draft thought to look.

### 2. A number is its source text

`JsonValue.ofNumber(String)` keeps the document's own spelling, and `asNumberText()` returns it. `asLong()` and
`asDouble()` are conversions a consumer asks for explicitly, and a `double` conversion of `1E+400` answers
`Infinity` — which is the consumer's loss to notice, not the parser's to hide, because every JSON number does not
fit in any primitive. `of(double)` refuses NaN and infinite values at construction ("a JSON number must be
finite"), since a tree holding one could not be written.

### 3. The tree preserves what the bytes said

Object members iterate in document order (`LinkedHashMap`, not `Map.copyOf`, which discards insertion order — this
was a real bug caught by its test before it shipped). Arrays keep their element order. The builder refuses
duplicate member names, so a tree can never contain what the parser refuses. Every collection is immutable and
unmodifiable; `members()` and `elements()` are views that throw on mutation rather than copies that lie.

### 4. Recursion is bounded at 64 levels, because a recursive parser is a stack

`MAX_DEPTH = 64` bounds nesting; a document deeper than that is refused with the depth named. A `[[[[...` bomb is a
denial of service against any unbounded recursive descent parser, and the bound converts it into a 400. The limit
is a named constant, not a configuration read — nothing in this module reads the environment (ADR-0013's rule,
enforced here by an ArchUnit rule as well).

### 5. The writer is canonical and refuses what no encoding can carry

`Json.write` emits no insignificant whitespace, escapes `"`, `\`, and the control characters, emits escapes in the
shortest form, preserves number text verbatim, and throws `JsonException` (write shape) on a lone surrogate rather
than emitting the replacement character or an unpaired `\uD800` sequence. Round-tripping a parsed document through
`write` yields identical bytes to the canonical form; it does not yield the input's whitespace, which the grammar
declares insignificant.

### 6. The public surface is exactly three final types

`Json` (static `parse`/`write` and `MAX_DEPTH`), `JsonValue` (the tree, its factories, and dot-path `at()`
navigation returning `Optional`), `JsonException` (runtime, carrying the character position for parse failures and
a reason for write failures). The module's ArchUnit test enforces the closed list, finality of every type, the
`java.lang`/`java.util`-only dependency surface, no static mutable state, no `ThreadLocal`, and no environment
read — the same rule set `barezen-content` carries, minus the contract dependency this module deliberately does not
have.

## Consequences

- `barezen-json` joins the BOM and the reactor (12 framework modules). Its dependency direction is zero arrows; an
  application that never parses JSON does not carry it.
- The console and TestKit keep their private JSON code. This module does not refactor them in the same
  change: each is a working consumer with its own tests, and replacing three parsers in one commit would mix a new
  capability with a migration. New consumers use this module; existing ones migrate when their own phase opens.
  (This sentence records the decision as taken; both private consumers have since migrated — see the migration
  bullets below.)
- **The console migrated second** (same day, its own commit). The console's private writer is deleted; its JSON
  views are `JsonValue` trees rendered by `Json.write`, and the form reader moves to a local `Forms` class — a form
  is not JSON, so parsing one was never the writer's job. The writer only ever emitted flat string objects, and
  those views stay string-typed (`"count":"0"`, not `"count":0`); `ConsoleTest`'s assertions pass unmodified, which
  is the byte-equivalence proof. The TestKit's private reader was then migrated in its own commit (see below).
- **The TestKit migrated third** (2026-12-16, its own commit, recorded as an amendment to ADR-0044). The
  package-private `com.barezen.testkit.JsonValue` and its `JsonReaderTest` (21 tests) are deleted; `Assertions`
  reads through `Json.parse` and the public `JsonValue`, and `barezen-testkit` gains a compile edge to
  `barezen-json`. The reader's semantics were a strict subset of this module's, so `AssertionsTest`'s JSON cases pass
  unmodified; the one observable change is the malformed-body exception (`IllegalArgumentException` →
  `JsonException`). The module's suite drops from 81 to 61 tests.
- **The OpenAPI generator migrated first** (same day, its own commit). `OpenApiJson` now builds a `JsonValue` tree
  and renders it with `Json.write`; the package-private `JsonWriter` and its 7 tests are deleted. ADR-0043's
  byte-determinism promise survives because the emitter preserves member order and emits no insignificant
  whitespace; the proof is that `OpenApiDocumentTest`'s exact-text and determinism assertions pass unmodified, and
  `barezen-plugins` stays at 118 green tests (125 − 7 deleted writer tests).
- Duplicate keys, lone surrogates and nesting over 64 are refusals, not warnings. An application that needs to
  accept duplicates would have to define which member wins, and that answer belongs to the application — not to a
  parser that two modules share.
- The depth bound is fixed. A deployment needing deeper documents is the reopening trigger, and it must arrive with
  a stack-safety argument, not a larger number.

## Security implications

- The nesting bound converts a `[-bomb into a refused document instead of a `StackOverflowError`, which on the web
  contract would otherwise surface as a 500 driven by client input.
- Duplicate-key refusal removes the "last member wins" ambiguity that request-smuggling style attacks exploit when
  two layers parse the same body differently.
- Lone-surrogate refusal at parse and write prevents emitting byte sequences that no charset defines, which is
  otherwise a route to decoder-dependent behaviour in downstream consumers.
- The parser names no I/O, no network, no reflection and no third-party library (rule-enforced), so a JSON body
  cannot reach a file, a socket or a class loader through this module.
- Error messages carry the parse position and a reason, never a fragment of the input containing control
  characters — a test asserts the input's own characters do not appear raw in the message.

## Testing

- `JsonTest` — 29 tests in six groups. Object parsing (3): document order, the empty object, duplicate-key refusal.
  Array parsing (2): mixed types in order, the empty array. Scalar parsing (4): the five kinds via the `Optional`
  accessors, number text preservation, and the refusal set (`01`, `-`, `.5`, `1.`, `1e`, `+1`, NaN, Infinity,
  `-Infinity`). String parsing (5): every escape through a real parse, surrogate pairs accepted and lone halves
  refused, raw control characters refused with a `\u00xx` hint, unterminated strings. Structure rules (5):
  whitespace between tokens (the case the first draft missed), trailing content, the empty input, trailing commas,
  unbalanced brackets, and the 64-deep document accepted where 65 is refused. Value type (4): the `Optional`
  accessors, `at()` navigation including numeric array segments, immutability throwing on mutation, duplicate
  builder members refused. Writing (5): canonical round-trip, number spelling preserved, escapes on the way out,
  insertion order preserved, built trees, lone-surrogate write refusal. Failure semantics (1): the position named,
  null refused, and messages carrying no raw control characters from the input.
- `BarezenJsonArchitectureTest` — 6 rules: the parser depends only on `java.lang` and `java.util`; no static
  mutable state; no thread-local; no property or environment read; exactly three public top-level types; every type
  final (compiler-synthetic switch-map classes excluded by modifier).
- Full verification of the module plus its consumers runs in the phase gate (task recorded alongside the commit);
  the examples module carries the wire-level proof through the TestKit.

## Non-goals

Streaming parsing, `BigDecimal`-based number preservation, JSON Pointer or JSONPath, schema validation, a writer
with configurable whitespace, reading duplicate keys, accepting unbounded depth, binding to Java classes (data
binding is a different module with a real consumer first), and any dependency — including the framework's own web
contract.

## Reopening trigger

- **A consumer needing duplicate-key tolerance** opens the "which member wins" question, which must be answered
  before the parser changes.
- **A document deeper than 64 levels in a real deployment** opens the depth decision with a stack-safety argument.
- **A streaming consumer** (a body too large to buffer) opens ADR-0030's conditions first; the parser follows the
  body decision, it does not lead it.
- **Data binding** (JSON to Java classes) is a new capability module when an application names the shapes it binds.

## Related Decisions

ADR-0018 §12 (the frozen contract this sits beside), ADR-0051 (the capability-module pattern this follows), ADR-0042
(the plugin direction this refused), ADR-0001 (JDK-only, which is why there is no Jackson), ADR-0013 (no
environment reads, enforced twice here — by code and by rule), ADR-0030 (the buffered-body decision any streaming
consumer must reopen first).

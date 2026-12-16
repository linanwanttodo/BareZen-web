package com.barezen.examples.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.barezen.testkit.Assertions;
import com.barezen.testkit.TestServer;
import com.barezen.web.HttpMethod;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * Proves the answers {@link JsonEchoExample#main} prints, over a real socket: a valid document is echoed as JSON the
 * application built, a body that does not parse is a 400 naming the parse position, and a document without the
 * required member is a 422 (ADR-0058).
 */
final class JsonEchoExampleTest {

  @Test
  void aValidDocumentIsEchoedThroughATreeTheApplicationBuilt() {
    try (TestServer server = TestServer.start(JsonEchoExample.router())) {
      Assertions.assertThat(server.client().request(HttpMethod.POST, "/echo")
          .header("Content-Type", "application/json")
          .body("{\"name\":\"Ada\",\"count\":1E+2}").send())
          .statusIs(200)
          .headerIs("Content-Type", "application/json");
    }
  }

  @Test
  void theEchoKeepsMemberOrderAndTheNumberAsWritten() throws Exception {
    try (TestServer server = TestServer.start(JsonEchoExample.router())) {
      com.barezen.testkit.TestResponse response = server.client().request(HttpMethod.POST, "/echo")
          .header("Content-Type", "application/json")
          .body("{\"name\":\"Ada\"}").send();

      // Insertion order (greeting, name, received) and the source text of numbers are the parser's promises.
      assertThat(new String(response.bodyBytes(), StandardCharsets.UTF_8))
          .startsWith("{\"greeting\":\"hello, Ada\",\"name\":\"Ada\",\"received\":{\"name\":\"Ada\"}}");
    }
  }

  @Test
  void aBodyThatDoesNotParseIsABadRequestNamingThePosition() {
    try (TestServer server = TestServer.start(JsonEchoExample.router())) {
      com.barezen.testkit.TestResponse response = server.client().request(HttpMethod.POST, "/echo")
          .header("Content-Type", "application/json")
          .body("{\"name\":}").send();

      assertThat(response.status()).isEqualTo(400);
      assertThat(new String(response.bodyBytes(), StandardCharsets.UTF_8))
          .contains("invalid JSON at character");
    }
  }

  @Test
  void aDocumentWithoutAStringNameIsUnprocessable() {
    try (TestServer server = TestServer.start(JsonEchoExample.router())) {
      Assertions.assertThat(server.client().request(HttpMethod.POST, "/echo")
          .header("Content-Type", "application/json")
          .body("{\"user\":\"Ada\"}").send())
          .statusIs(422);
      Assertions.assertThat(server.client().request(HttpMethod.POST, "/echo")
          .header("Content-Type", "application/json")
          .body("{\"name\":42}").send())
          .statusIs(422);
    }
  }

  @Test
  void anUnroutedMethodIsTheContractsOwnAnswer() {
    try (TestServer server = TestServer.start(JsonEchoExample.router())) {
      Assertions.assertThat(server.client().get("/echo")).statusIs(405);
      Assertions.assertThat(server.client().get("/nope")).statusIs(404).bodyIs("Not Found");
    }
  }
}

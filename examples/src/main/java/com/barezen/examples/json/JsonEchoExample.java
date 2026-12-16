package com.barezen.examples.json;

import com.barezen.http.jdk.JdkHttpServerAdapter;
import com.barezen.json.Json;
import com.barezen.json.JsonException;
import com.barezen.json.JsonValue;
import com.barezen.web.Handler;
import com.barezen.web.Headers;
import com.barezen.web.HttpMethod;
import com.barezen.web.Request;
import com.barezen.web.Response;
import com.barezen.web.Router;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * JSON on the contract: parse a request body with {@link Json#parse}, validate it against the application's own
 * shape, and write the answer with {@link Json#write}.
 *
 * <p>The module exists because the contract carries no JSON type — {@code barezen-web} is frozen at ten types that
 * name {@code java.lang} and {@code java.util} only (ADR-0018 §12) — so parsing is the application's call, made here
 * in one handler. The behaviour worth running rather than reading is the failure shape: a body that does not parse is
 * a 400 with the parser's position, a body that parses but lacks a required member is a 422, and a valid document is
 * echoed through a tree the application built itself — members in insertion order, numbers preserved as written.
 */
public final class JsonEchoExample {

  private JsonEchoExample() {
  }

  /**
   * The one handler: read the body, parse it as JSON, require a string {@code name}, and answer with a document the
   * application assembled.
   *
   * <p>Three answers, each from a different layer. A {@link JsonException} is a malformed document — the bytes are not
   * JSON at RFC 8259, so the client sent something no reader can accept, and the answer is 400 with the parse position.
   * A parsed document without a string {@code name} is well-formed but not what this route accepts, so the answer is
   * 422. Anything else becomes a response built from {@link JsonValue#object} members — the echo of {@code name} plus
   * a {@code greeting}, in the order they were put.
   */
  static Handler echo() {
    return (Request request, Map<String, String> parameters) -> {
      JsonValue document;
      try {
        document = Json.parse(new String(request.body(), StandardCharsets.UTF_8));
      } catch (JsonException malformed) {
        return new Response(400,
            Headers.of("Content-Type", "text/plain; charset=utf-8"),
            (malformed.getMessage() + "\n").getBytes(StandardCharsets.UTF_8));
      }
      String name = document.at("name").flatMap(JsonValue::asString).orElse(null);
      if (name == null) {
        return new Response(422,
            Headers.of("Content-Type", "text/plain; charset=utf-8"),
            "the document needs a string member \"name\"\n".getBytes(StandardCharsets.UTF_8));
      }
      JsonValue answer = JsonValue.object()
          .put("greeting", JsonValue.of("hello, " + name))
          .put("name", JsonValue.of(name))
          .put("received", document)
          .build();
      return new Response(200,
          Headers.of("Content-Type", "application/json"),
          Json.write(answer).getBytes(StandardCharsets.UTF_8));
    };
  }

  static Router router() {
    return Router.builder()
        .route(HttpMethod.POST, "/echo", echo())
        .build();
  }

  public static void main(String[] args) throws Exception {
    Router routes = router();
    JdkHttpServerAdapter server = new JdkHttpServerAdapter(new InetSocketAddress("127.0.0.1", 0), routes);
    server.start();
    try {
      int port = server.port().orElseThrow();
      HttpClient client = HttpClient.newHttpClient();
      URI address = URI.create("http://127.0.0.1:" + port + "/echo");

      HttpResponse<String> valid = client.send(HttpRequest.newBuilder(address)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(
              "{\"name\":\"Ada\",\"tag\":\"\\u5f20\",\"count\":1E+2}", StandardCharsets.UTF_8))
          .build(), HttpResponse.BodyHandlers.ofString());
      System.out.println("POST a valid document -> " + valid.statusCode() + ", " + valid.body());

      HttpResponse<String> malformed = client.send(HttpRequest.newBuilder(address)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString("{\"name\":}", StandardCharsets.UTF_8))
          .build(), HttpResponse.BodyHandlers.ofString());
      System.out.println("POST a malformed body -> " + malformed.statusCode() + ", " + malformed.body().trim());

      HttpResponse<String> missingName = client.send(HttpRequest.newBuilder(address)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString("{\"user\":\"Ada\"}", StandardCharsets.UTF_8))
          .build(), HttpResponse.BodyHandlers.ofString());
      System.out.println("POST without a name   -> " + missingName.statusCode() + ", "
          + missingName.body().trim());
    } catch (IOException | InterruptedException failure) {
      throw new IllegalStateException("the JSON example could not talk to its own server: " + failure.getMessage(),
          failure);
    } finally {
      server.stop();
    }
  }
}

package com.barezen.plugins.openapi;

import com.barezen.json.Json;
import com.barezen.json.JsonValue;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The deterministic projection from {@link ApiDocument} to OpenAPI 3.0.3 JSON text.
 *
 * <p>One rule governs this class: <b>it renders the document's order and adds nothing.</b> Every collection it
 * walks — paths, operations, responses, parameters, security requirements, schemas, servers, tags — arrives
 * already ordered by {@link ApiDocument} and {@link Operation}, so the only degrees of freedom left here are
 * the key order within each emitted object, which is fixed by the sequence of {@code put} calls below and nothing
 * else. The tree is then written by {@link Json#write}, whose emitter keeps member order and emits no insignificant
 * whitespace (ADR-0058). Two builds of the same declarations therefore produce byte-identical text, which is the
 * Stage 2.14-D promise; if this class ever sorted, hashed, or branched on anything but the model, that promise would
 * die here first.
 *
 * <p>Key order inside an object follows the specification's own field order (a human diffing two documents
 * reads them top-down), with two subset choices recorded in ADR-0043: {@code required} is emitted from
 * {@link Schema#requiredNames()} rather than stored, and a REFERENCE schema emits exactly {@code $ref} — no
 * siblings, because the target states its own shape (the same rule {@link Schema}'s construction enforces).
 *
 * <p>Package-private: the public surface is the document ({@link ApiDocument#toJson()}); the bytes protocol is
 * an implementation detail no application should depend on (ADR-0043).
 */
final class OpenApiJson {

  private OpenApiJson() {}

  static String render(ApiDocument document) {
    var root = JsonValue.object();
    root.put("openapi", JsonValue.of(ApiDocument.SPEC_VERSION));

    root.put("info", JsonValue.object()
        .put("title", JsonValue.of(document.title()))
        .put("version", JsonValue.of(document.version()))
        .build());

    if (!document.servers().isEmpty()) {
      var servers = JsonValue.array();
      for (String url : document.servers()) {
        servers.add(JsonValue.object().put("url", JsonValue.of(url)).build());
      }
      root.put("servers", servers.build());
    }

    var paths = JsonValue.object();
    for (Map.Entry<String, List<Operation>> path : document.paths().entrySet()) {
      var operations = JsonValue.object();
      for (Operation operation : path.getValue()) {
        operations.put(operation.method().text().toLowerCase(Locale.ROOT), renderOperation(operation));
      }
      paths.put(path.getKey(), operations.build());
    }
    root.put("paths", paths.build());

    if (!document.schemas().isEmpty() || !document.securitySchemes().isEmpty()) {
      var components = JsonValue.object();
      if (!document.schemas().isEmpty()) {
        var schemas = JsonValue.object();
        for (Map.Entry<String, Schema> component : document.schemas().entrySet()) {
          schemas.put(component.getKey(), renderSchema(component.getValue()));
        }
        components.put("schemas", schemas.build());
      }
      if (!document.securitySchemes().isEmpty()) {
        var schemes = JsonValue.object();
        for (Map.Entry<String, Security.Scheme> scheme : document.securitySchemes().entrySet()) {
          // the one scheme this subset can honestly describe (ADR-0042's security note; ADR-0036's bearer session)
          schemes.put(scheme.getKey(), JsonValue.object()
              .put("type", JsonValue.of("http"))
              .put("scheme", JsonValue.of("bearer"))
              .build());
        }
        components.put("securitySchemes", schemes.build());
      }
      root.put("components", components.build());
    }

    if (!document.tags().isEmpty()) {
      // tags as labels only: the spec's Tag Object can carry description and externalDocs, and a generator that
      // emitted an empty description field would be inventing one (ADR-0043's subset boundary)
      var tags = JsonValue.array();
      for (String tag : document.tags()) {
        tags.add(JsonValue.object().put("name", JsonValue.of(tag)).build());
      }
      root.put("tags", tags.build());
    }

    return Json.write(root.build());
  }

  private static JsonValue renderOperation(Operation operation) {
    var w = JsonValue.object();
    w.put("operationId", JsonValue.of(ApiDocument.operationId(operation)));
    w.put("summary", JsonValue.of(operation.metadata().summary()));
    if (!operation.metadata().tags().isEmpty()) {
      var tags = JsonValue.array();
      operation.metadata().tags().forEach(tag -> tags.add(JsonValue.of(tag)));
      w.put("tags", tags.build());
    }
    if (!operation.parameters().isEmpty()) {
      var parameters = JsonValue.array();
      for (Parameter parameter : operation.parameters()) {
        parameters.add(renderParameter(parameter));
      }
      w.put("parameters", parameters.build());
    }
    if (operation.requestBody() != null) {
      RequestBody body = operation.requestBody();
      var requestBody = JsonValue.object();
      if (body.description() != null) {
        requestBody.put("description", JsonValue.of(body.description()));
      }
      requestBody.put("required", body.required() ? JsonValue.TRUE : JsonValue.FALSE);
      requestBody.put("content", JsonValue.object()
          .put(RequestBody.JSON_MEDIA_TYPE, JsonValue.object()
              .put("schema", renderSchema(body.schema()))
              .build())
          .build());
      w.put("requestBody", requestBody.build());
    }
    if (!operation.security().isEmpty()) {
      var security = JsonValue.array();
      for (Security.Requirement requirement : operation.security()) {
        var scopes = JsonValue.array();
        for (String scope : requirement.scopes()) {
          scopes.add(JsonValue.of(scope));
        }
        security.add(JsonValue.object()
            .put(requirement.schemeName(), scopes.build())
            .build());
      }
      w.put("security", security.build());
    }
    var responses = JsonValue.object();
    for (Map.Entry<String, ApiResponse> response : operation.responses().entrySet()) {
      var rendered = JsonValue.object();
      rendered.put("description", JsonValue.of(response.getValue().description()));
      if (response.getValue().bodySchema() != null) {
        rendered.put("content", JsonValue.object()
            .put(RequestBody.JSON_MEDIA_TYPE, JsonValue.object()
                .put("schema", renderSchema(response.getValue().bodySchema()))
                .build())
            .build());
      }
      responses.put(response.getKey(), rendered.build());
    }
    w.put("responses", responses.build());
    return w.build();
  }

  private static JsonValue renderParameter(Parameter parameter) {
    var w = JsonValue.object();
    w.put("name", JsonValue.of(parameter.name()));
    w.put("in", JsonValue.of(parameter.location().text()));
    w.put("required", parameter.required() ? JsonValue.TRUE : JsonValue.FALSE);
    if (parameter.description() != null) {
      w.put("description", JsonValue.of(parameter.description()));
    }
    w.put("schema", renderSchema(parameter.schema()));
    return w.build();
  }

  /**
   * Emits one schema node. A REFERENCE prints its {@code $ref} name and stops — the node is one string deep
   * however cyclic the graph behind it is, which is Schema's no-reflection cycle-safety promise made visible in
   * the emitter (ADR-0043); nothing in this method recurses through a name.
   */
  private static JsonValue renderSchema(Schema schema) {
    if (schema.type() == Schema.SchemaType.REFERENCE) {
      return JsonValue.object()
          .put("$ref", JsonValue.of("#/components/schemas/" + schema.refName()))
          .build();
    }
    var w = JsonValue.object();
    w.put("type", JsonValue.of(schema.type().text()));
    if (schema.format() != null) {
      w.put("format", JsonValue.of(schema.format()));
    }
    if (schema.type() == Schema.SchemaType.OBJECT && !schema.properties().isEmpty()) {
      var properties = JsonValue.object();
      for (Schema.Property property : schema.properties()) {
        properties.put(property.name(), renderSchema(property.schema()));
      }
      w.put("properties", properties.build());
      List<String> required = schema.requiredNames();
      if (!required.isEmpty()) {
        var names = JsonValue.array();
        required.forEach(name -> names.add(JsonValue.of(name)));
        w.put("required", names.build());
      }
    }
    if (schema.type() == Schema.SchemaType.ARRAY) {
      w.put("items", renderSchema(schema.items()));
    }
    if (schema.nullable()) {
      w.put("nullable", JsonValue.TRUE);
    }
    return w.build();
  }
}

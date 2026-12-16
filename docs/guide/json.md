# JSON：严格的解析器、保留顺序的树与规范写出

## 这份文档讲什么

`barezen-json` 是框架的独立能力模块（[ADR-0058](../adr/0058-json-is-its-own-zero-dependency-module.md)），公开表面只有三个类型：

- `Json`：静态入口，`parse` 读入文本、`write` 写出文本，`MAX_DEPTH` 是嵌套上限。
- `JsonValue`：解析得到的树，一个值要么是对象、数组、字符串、数字，要么是 `true`、`false`、`null`。
- `JsonException`：运行时异常，解析失败携带字符位置，写出失败携带原因。

这个模块**不依赖** `barezen-web`：web 契约被冻结在十个类型且只允许 `java.lang` 与 `java.util`（ADR-0018 第 12 项），而一个纯数据应用也应该能单独解析 JSON。HTTP 应用在装配处把两者接起来，见第 5 节。

## 1. 解析：RFC 8259 全量文法，拒绝项都有名字

```java
import com.barezen.json.Json;
import com.barezen.json.JsonException;
import com.barezen.json.JsonValue;

JsonValue document = Json.parse("{\"name\":\"Ada\",\"tags\":[\"a\",\"b\"],\"count\":1E+2}");
```

解析器接受文法允许的一切：四种空白、全部转义（含 `\u` 代理对）、指数形式数字。它在解析时拒绝，并在消息里给出**字符位置**：

- 重复的对象键——两个同名成员会让两个读者对同一份文档给出不同答案；
- 字符串里的裸控制字符——粘贴进 JSON 的制表符是损坏，不是排版；
- 孤立代理项——高代理必须后跟低代理，低代理不能独自出现，没有任何编码能承载半个字符；
- 根值之后的尾随内容、未闭合的字符串、尾逗号；
- `01`、`.5`、`1.`、`1e`、`+1` 这类不合法数字。

嵌套深度上限是 `Json.MAX_DEPTH`（64）。递归下降解析器的本质是栈，无界文档就是花掉它的方式，超深文档被当作 400 类输入拒绝，而不是 `StackOverflowError`。

## 2. 数字保留源文本

JSON 数字不保证落进任何基本类型。`asNumberText()` 返回文档里的原文，`asLong()` 与 `asDouble()` 是应用显式要求的转换：

```java
JsonValue count = document.at("count").orElseThrow();
count.asNumberText();   // Optional["1E+2"]
count.asDouble();       // Optional[100.0]
```

`JsonValue.of(double)` 拒绝 `NaN` 与无穷：树里放下一个后就写不出来了。

## 3. 树保留字节说过的话

对象成员按文档顺序迭代（内部是 `LinkedHashMap`，不是 `Map.copyOf`），数组保持元素顺序；`members()` 与 `elements()` 返回不可变视图，改动会抛 `UnsupportedOperationException`。构建器拒绝重复成员名，所以手写的树不可能包含解析器会拒绝的结构。

导航用点路径，数组段是十进制下标：

```java
document.at("tags.1").flatMap(JsonValue::asString);   // Optional["b"]
```

## 4. 构造与写出

```java
JsonValue answer = JsonValue.object()
    .put("greeting", JsonValue.of("hello, Ada"))
    .put("count", JsonValue.of(2))
    .build();
String text = Json.write(answer);   // {"greeting":"hello, Ada","count":2}
```

写出是规范的：没有多余空白，转义取最短形式，数字原文照抄；字符串含孤立代理项时抛出 `JsonException`，因为写出它等于输出任何字符集都不定义的字节序列。

## 5. 在 web 契约上使用

契约不携带 JSON 类型，所以处理器自己做这一层。`examples/json` 的 `POST /echo` 是完整示例：

```java
JsonValue document;
try {
  document = Json.parse(new String(request.body(), StandardCharsets.UTF_8));
} catch (JsonException malformed) {
  return new Response(400, Headers.of("Content-Type", "text/plain; charset=utf-8"),
      (malformed.getMessage() + "\n").getBytes(StandardCharsets.UTF_8));
}
```

三种答案对应三层判断：解析失败是 400 并带位置；解析成功但缺少本路由要求的成员是 422；其余按应用自己构建的树写回 200。请求体的字符集转换由应用负责——`barezen-json` 只接收 `String`，字节到文本的编码选择属于通信层。

## 6. 边界

- 不支持流式解析；大请求体的先后顺序由 ADR-0030 的缓冲决定。
- 不支持 JSON Pointer / JSONPath / Schema 校验 / 数据绑定，这些都等真实消费者先出现。
- OpenAPI 文档生成已迁到本模块：`OpenApiJson` 构建 `JsonValue` 树后由 `Json.write` 渲染，模块内旧的包私有
  `JsonWriter` 连同它的 7 个测试一起删除；`OpenApiDocumentTest` 的字节级断言原样通过，证明确定性没有变化。
- 控制台已迁到本模块：私有 JSON 写手删除，页面视图改为 `JsonValue` 树 + `Json.write`，表单读取独立成
  `Forms` 类（表单不是 JSON）；`ConsoleTest` 的断言原样通过，视图仍是字符串形态（`"count":"0"`）。
  TestKit 已迁到本模块（2026-12-16）：包私有读取器连同其 21 个测试删除，`Assertions` 通过 `Json.parse`
  读取响应体，`barezen-testkit` 增加对 `barezen-json` 的向下依赖；`AssertionsTest` 的 JSON 断言原样通过，
  ADR-0044 以同日修订记录这次迁移。

对应决策：[ADR-0058](../adr/0058-json-is-its-own-zero-dependency-module.md)、[ADR-0018](../adr/0018-http-is-a-contract-not-a-server.md) 第 12 项、[ADR-0051](../adr/0051-static-content-is-one-handler-per-file.md)（能力模块先例）、[ADR-0001](../adr/0001-core-third-party-dependency-is-slf4j-api-only.md)（没有 Jackson 的原因）。
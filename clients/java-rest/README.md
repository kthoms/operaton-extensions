# Java REST API Client

Typed Java client for the Operaton REST API, generated from its OpenAPI document, for Operaton 1.0 to 2.2.

## When to use

Use it from a Java 17+ application that drives an Operaton engine over HTTP: start process instances with typed
variables and a business key, correlate messages, query and complete tasks, deploy models, read history,
fetch and lock external tasks. Every operation of the REST API is a method (`TaskApi.getTasks`,
`ProcessDefinitionApi.startProcessInstanceByKey`, `MessageApi.deliverMessage`, ...), every request and answer is a class
(`StartProcessInstanceDto`, `VariableValueDto`, ...). The client has two runtime dependencies besides Jackson
(`jackson-databind-nullable`, `jspecify`), uses `java.net.http` and no Spring Boot, and calls the engine through
the engine's own REST API, so it works against an engine in a different process, container or version.

When **not** to use it:

- Code that runs inside the engine (listeners, delegates, plugins) uses the engine's Java API, not HTTP.
- An external task worker with long polling, back-off and handler callbacks is a different job; this client has the
  fetch-and-lock and complete operations, but no worker loop.
- Another language: see the other clients in this repository.

## Installation

Maven, with the `VERSION` of the [release](https://github.com/kthoms/operaton-extensions/releases):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.client.java-rest</groupId>
  <artifactId>java-rest-client</artifactId>
  <version>VERSION</version>
</dependency>
```

Java 17 or newer. The artifact has no Operaton dependency: it needs no engine jar, only the engine's HTTP address.

## Usage

### A complete first program

With an engine on `http://localhost:8080/engine-rest` (for example `docker run -p 127.0.0.1:8080:8080 operaton/operaton:2.2.3`),
this prints the engine's version and the latest version of every process definition:

```java
import io.github.kthoms.operaton.client.javarest.ApiClient;
import io.github.kthoms.operaton.client.javarest.ApiException;
import io.github.kthoms.operaton.client.javarest.OperatonClientConfig;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;

public class FirstProgram {

    public static void main(String[] args) throws ApiException {
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl("http://localhost:8080/engine-rest")
                .build()
                .apiClient();

        System.out.println("Operaton " + new VersionApi(client).getRestAPIVersion().getVersion());

        new ProcessDefinitionApi(client)
                .getProcessDefinitions(ProcessDefinitionApi.APIGetProcessDefinitionsRequest.newBuilder()
                        .latestVersion(true)
                        .build())
                .forEach(definition -> System.out.println(definition.getKey() + " v" + definition.getVersion()));
    }
}
```

All classes are in `io.github.kthoms.operaton.client.javarest` (hand-written: `OperatonClientConfig`, `OperatonDates`,
`BinaryContent`, `MultipartFormData`, `OperatonRestApi`), `.api` (one class per resource: `TaskApi`, `ProcessDefinitionApi`,
...) and `.model` (requests and answers). The snippets below assume `client` is the `ApiClient` of this program.

Operations with many query parameters (`TaskApi.getTasks` has about 120) take a request object with a builder
(`TaskApi.APIGetTasksRequest.newBuilder()...build()`); every operation also has the plain method with all
parameters.

### Authentication

The engine's REST API has none, basic or bearer authentication (the latter through a gateway or filter in front of it).
Credentials are sent on every request and never printed (`OperatonClientConfig.toString()` hides them).

```java
ApiClient client = OperatonClientConfig.builder()
        .baseUrl("https://engine.example.com/engine-rest")
        .basicAuth("demo", "demo")
        .build()
        .apiClient();
```

```java
ApiClient client = OperatonClientConfig.builder()
        .baseUrl("https://engine.example.com/engine-rest")
        .bearerToken(System.getenv("ENGINE_TOKEN"))
        .build()
        .apiClient();
```

Basic and bearer are mutually exclusive: `build()` refuses both. The unit tests check the `Authorization` header of
none, basic (UTF-8 user and password) and bearer against a local HTTP server; the engine image used in the integration
tests has no authentication by default.

### Dates

The engine reads exactly one form: `2030-01-23T13:42:42.000+0200`. It answers `400` to `Z`, to `+02:00` and to a date without
milliseconds, and it reads microseconds as milliseconds, which shifts the time without any error. The client sends every
`OffsetDateTime` in that form, in a body, in a query parameter and in a form field: three fraction digits (finer digits are cut off
towards the past, not rounded), offset without colon. Reading accepts `+0200`, `+02:00`, `Z` and zero to nine fraction digits. A date
without a time zone cannot be passed (`OffsetDateTime` is the only type) and `OperatonDates.parse` refuses text without one.

Some filters are plain strings in the OpenAPI document, among them the date filters of `GET /task` (`dueAfter`, `dueBefore`,
`createdOn`, ...). Format the date with `OperatonDates.format`:

```java
TaskApi tasks = new TaskApi(client);

// a typed date in a body: sent as 2031-02-03T13:42:42.123+0530, whatever the offset
OffsetDateTime due = OffsetDateTime.parse("2031-02-03T13:42:42.123456+05:30");
tasks.updateTask(taskId, new TaskDto().name("Review order").due(due));

// the date filters of GET /task are plain strings in the OpenAPI document: format the date for them
List<TaskWithAttachmentAndCommentDto> dueThatDay = tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
        .dueAfter(OperatonDates.format(due.minusMinutes(1)))
        .dueBefore(OperatonDates.format(due.plusMinutes(1)))
        .build());

// reading accepts +0200, +02:00, Z and 0 to 9 fraction digits
OffsetDateTime read = tasks.getTask(taskId).getDue();
```

### Variables

`VariableValueDto` keeps the engine's types: string, integer, 64-bit integer (`Long`, also beyond 2^53), double, boolean and null.
A string that looks like a date stays a string. The text of a `Json` or `Object` variable is not parsed; ask for
`deserializeValues=false` to get the stored text back (with `true` the engine returns a JSON tree for `Json`).

```java
ProcessInstanceWithVariablesDto started = new ProcessDefinitionApi(client)
        .startProcessInstanceByKey(
                "order-approval",
                new StartProcessInstanceDto()
                        .businessKey("order-4711")
                        .putVariablesItem("customer", new VariableValueDto().type("String").value("ACME Corp."))
                        .putVariablesItem("quantity", new VariableValueDto().type("Integer").value(3))
                        .putVariablesItem("serial", new VariableValueDto().type("Long").value(9007199254740993L))
                        .putVariablesItem("price", new VariableValueDto().type("Double").value(19.99))
                        .putVariablesItem("express", new VariableValueDto().type("Boolean").value(true))
                        .putVariablesItem("note", new VariableValueDto().type("Null").value(null))
                        .putVariablesItem(
                                "payload", new VariableValueDto().type("Json").value("{\"items\": [1, 2]}")));

// deserializeValues=false: Json and Object variables come back as the text that is stored
Map<String, VariableValueDto> variables =
        new ProcessInstanceApi(client).getProcessInstanceVariables(started.getId(), false);
Object serial = variables.get("serial").getValue(); // a Long, all digits kept
```

### Errors

Every answer outside 2xx raises `ApiException` (a checked exception) with the HTTP status, the response headers and the
body. When the body is the engine's error, `getEngineErrorType()` and `getEngineErrorMessage()` return its `type` and
`message`; otherwise they return `null` and `getResponseBody()` still has the whole body. No status is lost and nothing is retried.
A connection that is refused or times out raises `ApiException` with the cause.

```java
try {
    new TaskApi(client).getTask("no-such-task");
} catch (ApiException e) {
    System.out.println(e.getCode()); // 404
    System.out.println(e.getEngineErrorType()); // TaskNotFoundException
    System.out.println(e.getEngineErrorMessage()); // No matching task with id no-such-task
    System.out.println(e.getResponseBody()); // the whole body, also when it is not the engine's error
}
```

Which status the engine answers is the engine's: for example `404` with type `TaskNotFoundException` for an unknown task, `400`
for a malformed request, and `500` with type `RestException` for completing a task that no longer exists.

### Binary answers, text answers and upload

Files (`BinaryContent`) are kept in memory: the class holds the bytes and the file name, so nothing is written to disk and
nothing is read through a temporary file. A diagram, a deployment resource and a binary variable arrive byte for byte. Text
answers (stack traces, error details) are `String`s. Uploads keep the file name, from memory (`BinaryContent.of`) and from a file
(`BinaryContent.fromPath`):

```java
// answers: byte for byte, in memory
BinaryContent diagram = new ProcessDefinitionApi(client).getProcessDefinitionDiagram(definitionId);
Files.write(Path.of("diagram.png"), diagram.getBytes());
System.out.println(diagram.getFileName() + " " + diagram.getContentType() + " " + diagram.size());

// stack traces and other text answers are plain Strings
String stacktrace = new JobApi(client).getStacktrace(jobId);

// upload: the file name is kept, from memory or from a file
new DeploymentApi(client)
        .createDeployment(
                null, "my-source", null, null, "orders", null,
                BinaryContent.of("order-approval.bpmn", bpmnBytes));
new DeploymentApi(client)
        .createDeployment(
                null, "my-source", null, null, "orders", null,
                BinaryContent.fromPath(Path.of("order-approval.bpmn")));

// a binary variable
new ProcessInstanceApi(client)
        .setProcessInstanceVariableBinary(
                processInstanceId, "contract", BinaryContent.of("contract.pdf", pdfBytes), "File");
```

The OpenAPI document has **one** file per `POST /deployment/create` call. The engine takes more files in one deployment, and it
attaches a diagram only to a model that is deployed together with it (the file is named
`<model file name without .bpmn>.<process key>.png`). For that, build the request with `MultipartFormData` and send it with the
client's own `HttpClient`:

```java
MultipartFormData form = new MultipartFormData()
        .addText("deployment-name", "orders")
        .addFile("data", BinaryContent.of("order-approval.bpmn", bpmnBytes))
        .addFile("diagram", BinaryContent.of("order-approval.order-approval.png", "image/png", pngBytes));
HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(client.getBaseUri() + "/deployment/create"))
        .header("Content-Type", form.contentType())
        .header("Accept", "application/json")
        .POST(form.publisher());
if (client.getRequestInterceptor() != null) {
    client.getRequestInterceptor().accept(request); // the authentication of the client
}
HttpResponse<byte[]> response = client.getHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
if (response.statusCode() != 200) {
    throw new IllegalStateException("deployment failed: " + response.statusCode());
}
DeploymentWithDefinitionsDto deployment =
        client.getObjectMapper().readValue(response.body(), DeploymentWithDefinitionsDto.class);
```

### Timeouts and retries

```java
ApiClient client = OperatonClientConfig.builder()
        .baseUrl("http://localhost:8080/engine-rest")
        .connectTimeout(Duration.ofSeconds(3))
        .readTimeout(Duration.ofSeconds(20))
        .build()
        .apiClient();
```

Defaults: 10 seconds to connect, 60 seconds for the response headers (`OperatonRestApi.DEFAULT_CONNECT_TIMEOUT`,
`DEFAULT_READ_TIMEOUT`). The read timeout counts until the response headers arrive, not for the whole body. The client does
not retry; a retry of a request that is not idempotent (starting a process instance) can run it twice.

### Limitations

- One file per deployment call in the generated operation; more files: see the multipart snippet above.
- The CSV forms of two reports (`GET /history/process-instance/report`, `GET /task/report/candidate-group-count`) are not reachable:
  the operations return the JSON form. Send the request through `client.getHttpClient()` for CSV.
- `ApiException` is checked (the generator's `native` library has no unchecked variant).
- An empty `200` or `204` answer of an operation that has a return type gives `null`.
- Files are in memory; a very large download or upload needs memory of its size.
- The operations and models are those of the 2.2.3 document. An operation that an older engine does not have is answered by the
  engine with an error status, which raises `ApiException`; fields the client does not know are ignored when reading.

## Configuration

`OperatonClientConfig.builder()`:

| Option | Type | Default | Meaning |
|---|---|---|---|
| `baseUrl` | `String` | required | Absolute `http` or `https` URL of the REST API, for example `http://localhost:8080/engine-rest`; trailing slashes are removed. |
| `basicAuth(user, password)` | `String`, `String` | none | Basic authentication. |
| `bearerToken` | `String` | none | Sends `Authorization: Bearer <token>`. Not together with `basicAuth`. |
| `connectTimeout` | `Duration` | 10 s | Time to establish the connection; positive. |
| `readTimeout` | `Duration` | 60 s | Time to wait for the response headers per request; positive. |
| `httpClientBuilder` | `HttpClient.Builder` | `ApiClient.createDefaultHttpClientBuilder()` | Your own builder (proxy, TLS, executor); the connect timeout is set on it. |

`apiClient()` returns a new `ApiClient` each time; an `ApiClient` is mutable and not synchronized, so use one per thread or
configure it once and share it read-only.

## Compatibility

The client is generated from the REST API document of Operaton 2.2.3 (`OperatonRestApi.REST_API_VERSION`) and verified against
the minors below (`OperatonRestApi.COMPATIBLE_OPERATON_MINORS`, `extension.yml`). Each minor is checked by the integration tests
against `operaton/operaton:<version>`, unchanged, at its latest patch.

| Operaton | Verified with |
|---|---|
| 1.0 | `operaton/operaton:1.0.3` |
| 1.1 | `operaton/operaton:1.1.5` |
| 2.0 | `operaton/operaton:2.0.0` |
| 2.1 | `operaton/operaton:2.1.6` |
| 2.2 | `operaton/operaton:2.2.3` |

Each run has 104 unit tests and 17 integration tests, none skipped.

## Example

[`example/`](example/README.md) is a plain Java program (no Spring Boot): an order is approved and shipped, and the program deploys
the model, starts it with variables, queries and completes the tasks, sets a due date, reads the history and handles
the engine's error. From this folder:

```bash
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
./mvnw -pl example exec:java
```

## Development

From this folder (it has its own Maven Wrapper); the integration tests need Docker:

```bash
./mvnw -B verify                                                        # unit tests, integration tests, example
./mvnw -B -pl java-rest-client -am verify -Doperaton.version=2.0.0      # against another Operaton minor
```

`-Doperaton.version=<x.y.z>` chooses the engine image (`operaton/operaton:<x.y.z>`) of the integration tests. With
`OPERATON_URL` (the REST API's base URL) and `OPERATON_VERSION` they use a running engine instead. Operaton is not a dependency of
the client, so this property changes nothing about the build of the jar: the client's dependency tree is identical for every minor.

### How the code is made

The code is generated by `openapi-generator-maven-plugin` (generator `java`, library `native`) in `generate-sources` from
`openapi.json` of `org.operaton.bpm:operaton-engine-rest-openapi`, version `operaton-rest-api.version` in
`java-rest-client/pom.xml`, which the build unpacks from Maven Central. Nothing generated is committed and generated code is never edited
by hand: changes go through `openapi/config.yaml` and `openapi/templates/`. Updating the REST API version or the generator is a
change of the two version properties, followed by the tests.

What the generator does by default and the client changes (every one is covered by a unit test and, where the engine is
involved, an integration test):

| Default | Change | How |
|---|---|---|
| Dates in the RFC 3339 form (`Z`, microseconds) | The engine's one form, truncation, reading accepts all forms | `ApiClient.mustache`: `OperatonDates` replaces the Jackson time module and `valueToString`; `OperatonDates` is hand-written |
| Inline schema names made up from the position (`*_sorting_inner`) | Names pinned | `inlineSchemaNameMappings` in `config.yaml` |
| About 120 parameters of `getTasks` and similar | Request objects | `useSingleRequestParameter` |
| Files as `java.io.File`, answers written to temporary files | `BinaryContent` in memory | `typeMappings`, `importMappings`, `api.mustache` |
| Multipart bodies with Apache `httpmime` and a pipe thread | `MultipartFormData` and `UrlEncodedFormData` in memory | `api.mustache` |
| Text answers fail on other content types | Decoded with the charset of the answer | `api.mustache` |
| Bodies decoded with the platform charset | UTF-8 | `api.mustache` |
| Unknown enum values break reading, nullable enums return `null` | `UNKNOWN_DEFAULT_OPEN_API` | `enumUnknownDefaultCase`, `modelEnum.mustache`, `modelInnerEnum.mustache` |
| `ApiException` without the engine's error | `getEngineErrorType()`, `getEngineErrorMessage()` | `apiException.mustache` |
| No default timeouts | 10 s connect, 60 s read | `ApiClient.mustache`, `OperatonRestApi` |
| `javax.annotation`, `jakarta` and `jsr305` annotations | None; `org.jspecify` nullness | `generatedAnnotation.mustache`, `useJspecify`; `useJakartaEe` |
| Generation timestamp in every file | None | `hideGenerationTimestamp` |
| Generator's header | The repository's license header | `licenseInfo.mustache` |

### Best-guess decisions

- **Why there is no Spring Boot starter.** The client has no engine to register into and nothing to configure at start-up: a starter would
  only wrap `OperatonClientConfig`. The scaffold's starter module was deleted with its registrations; an application builds
  the `ApiClient` once and shares it as a bean in its own configuration.
- **Checked `ApiException`.** The `native` library of the generator has no unchecked option; the exception is part of every signature.
- **In-memory files.** A `BinaryContent` is bytes plus a name. Streaming is not offered; the memory cost is stated under Limitations.
- **Default timeouts.** 10 s and 60 s: a request never waits forever; a long-running operation raises `readTimeout`.
- **Null on empty answers.** An empty `200`/`204` is not an error, so the return type's value is `null`.
- **Dates truncate towards the past.** `.123456` is sent as `.123`, never rounded up.
- **Versions.** The client is generated from 2.2.3 and declares 1.0 to 2.2, because the integration tests pass unchanged on
  every one of them.
- **One minor-independent build.** The parent POM imports the Operaton BOM for `operaton.version`; the client declares its own
  Jackson, `jackson-databind-nullable` and `jspecify` versions so that the BOM of a minor cannot change them.
- **The REST API pin is invisible to Dependabot.** The document's version is inside the `artifactItem` of the unpack goal, so
  Dependabot does not update it; `operaton-rest-api.version` is changed by hand when a newer document is wanted.

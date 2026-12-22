# Java REST API Client

Calls the whole engine from Java: a typed client for the Operaton REST API, 1.0 to 2.2, generated from its OpenAPI document.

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

With an engine on `http://localhost:8080/engine-rest` (for example `docker run -p 127.0.0.1:8080:8080 operaton/operaton:2.2.2`),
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
`BinaryContent`, `MultipartFormData`, `HttpExchange`, `OperatonRestApi`), `.api` (one class per resource: `TaskApi`,
`ProcessDefinitionApi`, ...) and `.model` (requests and answers). The snippets below assume `client` is the `ApiClient` of this
program, and they leave out the `import` lines (the classes of these three packages, `java.time`, `java.util` and, for the
HTTP snippets, `java.net` and `java.net.http`). Every snippet of this file was compiled and run against an engine.

Create each API object (`TaskApi`, ...) once and reuse it. It takes its client's settings when it is created: a later change of
the `ApiClient` (a timeout, a proxy) is not picked up by an API object that already exists. After the configuration, treat the
`ApiClient` and the API objects as read-only: then they are safe to share between threads (the `java.net.http.HttpClient`, the
Jackson mapper and the exchange code share no mutable state). There is no static default client and no `Configuration` class:
the only way to get an `ApiClient` is `OperatonClientConfig`.

Operations with many query parameters (`TaskApi.getTasks` has about 120) take a request object with a builder
(`TaskApi.APIGetTasksRequest.newBuilder()...build()`); every operation also has the plain method with all
parameters.

### Authentication

The engine's REST API has none, basic or bearer authentication (the latter through a gateway or filter in front of it).
Credentials are sent on every request and appear in no message, `toString()` or log of the client (tests print the configuration,
its builder, the client, an API object and every error with a planted secret).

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

Basic and bearer are mutually exclusive: `build()` refuses both. What is refused, always without repeating the value: a `null` or
empty user, password or token; a user name with `:`; a bearer token that is not printable ASCII or has whitespace or a line break
(a token read from a file usually ends in one: strip it); and a base URL with user info (`https://user:pass@host`: use `basicAuth`),
a query or a fragment. The user and password of basic authentication are encoded as UTF-8, which is what the engine's image
decodes. The unit tests check the `Authorization` header of none, basic and bearer against a local HTTP server; the engine image
used in the integration tests has no authentication by default.

**Credentials go over `https`.** Plain `http` is accepted for this machine (`localhost`, `127.0.0.1`, `[::1]`) and refused for any
other host, because the credentials and every variable would travel in clear text. On a network you trust you can opt in; the risk
is that everyone on the path reads and changes the traffic:

```java
// plain http to a host that is not this machine is refused; on a network you trust, say so
ApiClient client = OperatonClientConfig.builder()
        .baseUrl("http://engine.internal:8080/engine-rest")
        .allowInsecureHttp(true)
        .build()
        .apiClient();
System.out.println(client.getBaseUri());
```

**A token that expires.** The token is read once, when the client is built. To renew it, build a new configuration with the new
token (`OperatonClientConfig.builder()...bearerToken(newToken).build().apiClient()`) and create new API objects from that client;
there is no callback that supplies the token per request.

**Proxy, TLS, redirects.** The client uses `java.net.http.HttpClient`, whose default proxy selector reads the JVM's system properties
(`http.proxyHost`, `https.proxyHost`, `http.nonProxyHosts`, or `-Djava.net.useSystemProxies=true`); it does **not** read the
`HTTP_PROXY`/`HTTPS_PROXY` environment variables. For anything else (an explicit proxy, a trust store, an executor) pass your own
`HttpClient.Builder`. Redirects are never followed, also with your builder (the configuration sets `followRedirects(NEVER)` on it):
a `3xx` answer raises `ApiException` with the status and the headers, so that credentials and variables are not forwarded to
another host.

```java
ApiClient client = OperatonClientConfig.builder()
        .baseUrl("https://engine.example.com/engine-rest")
        .httpClientBuilder(HttpClient.newBuilder()
                .proxy(ProxySelector.of(new InetSocketAddress("proxy.example.com", 3128)))
                .sslContext(SSLContext.getDefault())) // your trust store here
        .build()
        .apiClient(); // redirects stay off: the configuration sets followRedirects(NEVER) on your builder
System.out.println(client.getBaseUri());
```

### Dates

The engine reads exactly one form: `2030-01-23T13:42:42.000+0200`. It answers `400` to `Z`, to `+02:00` and to a date without
milliseconds, and it reads microseconds as milliseconds, which shifts the time without any error. The client sends every
`OffsetDateTime` in that form, in a body, in a query parameter and in a form field: three fraction digits (finer digits are cut off
towards the past, not rounded), offset without colon. Reading accepts `+0200`, `+02:00`, `Z` and zero to nine fraction digits. A date
without a time zone cannot be passed (`OffsetDateTime` is the only type) and `OperatonDates.parse` refuses text without one.

Some filters are plain strings in the OpenAPI document, among them the date filters of `GET /task` (`dueAfter`, `dueBefore`,
`createdOn`, ...) and `dueDates` of `GET /job`. The client cannot format them for you: format the date with `OperatonDates.format`:

```java
TaskApi tasks = new TaskApi(client);
OffsetDateTime due = OffsetDateTime.parse("2031-02-03T13:42:42.123456+05:30");

// a typed date in a body is sent as 2031-02-03T13:42:42.123+0530, whatever the offset (see "Updating a task" for the whole update)
// the date filters of GET /task are plain strings in the OpenAPI document: format the date for them
List<TaskWithAttachmentAndCommentDto> dueThatDay = tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
        .dueAfter(OperatonDates.format(due.minusMinutes(1)))
        .dueBefore(OperatonDates.format(due.plusMinutes(1)))
        .build());

// reading accepts +0200, +02:00, Z and 0 to 9 fraction digits
OffsetDateTime read = tasks.getTask(taskId).getDue();
System.out.println("found " + dueThatDay.size() + ", due " + read);
```

`GET /job` takes `dueDates` as a string of the form `gt_<date>` or `lt_<date>`:

```java
// GET /job dueDates is a string: "<op>_<date>" pairs; format the date with OperatonDates
String dueDates = "gt_" + OperatonDates.format(OffsetDateTime.now().minusDays(1));
List<JobDto> jobs = new JobApi(client)
        .getJobs(JobApi.APIGetJobsRequest.newBuilder().dueDates(dueDates).build());
System.out.println("jobs " + jobs.size());
```

Dates in the untyped `value` of a `VariableValueDto` (or of any field the document types as a bare object) can be
`OffsetDateTime`, `ZonedDateTime`, `Instant`, `java.util.Date` or `Calendar`: all are written in the engine's form. A `LocalDateTime`
is refused with an error (it has no time zone, so its instant is not known). An offset with seconds (some historic zones) is
converted to the same instant in UTC. **A date in a variable needs `type: "Date"`**; without a type the engine stores a String:

```java
// a date in a variable needs type "Date"; without a type the engine stores a String
VariableValueDto typed = new VariableValueDto().type("Date").value(OffsetDateTime.parse("2031-02-03T13:42:42.123+05:30"));
VariableValueDto alsoTyped = new VariableValueDto().type("Date").value(new java.util.Date()); // Date, Calendar, Instant, ZonedDateTime too
VariableValueDto untyped = new VariableValueDto().value(OffsetDateTime.now()); // a String variable

new ProcessInstanceApi(client).setProcessInstanceVariable(processInstanceId, "deadline", typed);
System.out.println(new ProcessInstanceApi(client).getProcessInstanceVariable(processInstanceId, "deadline", true).getType());
```

### Updating a task

`TaskApi.updateTask` is a `PUT`: it **replaces the whole task**. A field that is not sent is cleared (the assignee is dropped, the
priority becomes 0). So to change one field, start from the task that was read and copy every field the engine accepts:

```java
TaskApi tasks = new TaskApi(client);
TaskWithAttachmentAndCommentDto task = tasks.getTask(taskId);

// updateTask replaces the whole task: start from the task that was read and copy every field the engine accepts
tasks.updateTask(
        taskId,
        new TaskDto()
                .name(task.getName())
                .description(task.getDescription())
                .priority(task.getPriority())
                .assignee(task.getAssignee())
                .owner(task.getOwner())
                .delegationState(
                        task.getDelegationState() == null
                                ? null
                                : TaskDto.DelegationStateEnum.fromValue(
                                        task.getDelegationState().getValue()))
                .due(OffsetDateTime.parse("2031-02-03T13:42:42.123456+05:30")) // the one field that changes
                .followUp(task.getFollowUp())
                .parentTaskId(task.getParentTaskId())
                .caseInstanceId(task.getCaseInstanceId())
                .tenantId(task.getTenantId()));
```

### Variables

`VariableValueDto` keeps the engine's types: string, integer, 64-bit integer (`Long`, also beyond 2^53), double, boolean and null.
The Java type of a number that is read follows its size: `Integer`, then `Long`, then `BigInteger`, so read it as a `Number`
(`((Number) value).longValue()`). `NaN` and `Infinity` are not JSON numbers: they are refused with an error and never sent.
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

```java
Map<String, VariableValueDto> variables =
        new ProcessInstanceApi(client).getProcessInstanceVariables(processInstanceId, true);

// the Java type of a number follows its size: Integer, Long or BigInteger. Read it as a Number:
Object value = variables.get("quantity").getValue();
long quantity = ((Number) value).longValue();
System.out.println(value.getClass().getSimpleName() + " " + quantity);
```

Fields that the document types as a bare object (the `variableValue` filter of `GET /history/variable-instance` and of its query
object, the values in `HistoricDetailDto` and in the decision input and output instances) take and return a string, a number or a boolean as
they are. The engine compares a `variableValue` filter as a String, so only a String variable can be found by it.

### Errors

Every answer outside 2xx raises `ApiException` (a checked exception) with the HTTP status, the response headers and the
body. When the body is the engine's error, `getEngineErrorType()` and `getEngineErrorMessage()` return its `type` and
`message`; otherwise they return `null` and `getResponseBody()` still has the whole body. No status is lost and nothing is retried.
The `...WithHttpInfo` variants of the operations (the ones that return the HTTP response as `ApiResponse`) raise for the same
statuses as the plain ones: every status outside 2xx, redirects included; they only add the status and the headers of a successful
answer.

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

What else raises `ApiException`:

- **An answer that cannot be read**: a `2xx` that is broken, valid JSON of the wrong shape (a string where an object is expected, a bad
  date), empty, the JSON `null`, HTML, not valid UTF-8, with an unknown charset in its `Content-Type`, or a body that ends before its
  announced length or is not valid gzip. The exception has the status, the headers, the URL (without its query) and the body that
  was read, and the cause. An unreadable `2xx` is never turned into an empty list, an empty map or `null`; only `204` without a body
  gives `null` for an operation that has a return type (for example completing a task). Three text operations answer `204` on every
  engine although the document lists only `200`: `JobApi.getStacktrace` (a job without a failure), `HistoricJobLogApi.getStacktraceHistoricJobLog`
  and `HistoricExternalTaskLogApi.getErrorDetailsHistoricExternalTaskLog` (a creation entry). They return `null` (nothing), never an error and never an
  empty string; the integration tests run all three. An operation without a return value that is
  answered `2xx` with `text/html` is an error too (a login page of a gateway: the engine never answers HTML there).
- **A connection that fails**: the message names the reason (refused, host name not resolved, TLS handshake, timeout), also when the
  JDK wraps it, and the cause chain is the exception's cause.
- **A missing required parameter** (`null`): `ApiException` with code `400` and no request sent. The same for a path parameter
  that is empty, `.` or `..` (see below).
- **A redirect** (`3xx`), see Authentication.

The response headers (a `Set-Cookie`, a `Location` with a token) are readable on the exception, `getResponseHeaders()`, and are
not part of its message or `toString()`.

**Path parameters.** A path parameter is percent-encoded so that it stays one path segment (a `/` in an id does not reach another
resource). The values `""`, `.` and `..` cannot be encoded away (an HTTP client resolves `..` and `DELETE /process-instance/x/variables/..`
would delete the instance), so every operation refuses them with `ApiException` code `400` before sending anything.

**What the client cannot tell.** An operation that returns bytes or text accepts any content type, so a login page of a gateway
answered with `200` cannot be told from the real answer: where a gateway sits in front of the engine, check the `Content-Type`
of a binary or text answer (`getXxxWithHttpInfo(...).getHeaders()`).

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
        .createDeployment(DeploymentApi.APICreateDeploymentRequest.newBuilder()
                .deploymentName("orders")
                .data(BinaryContent.of("order-approval.bpmn", bpmnBytes))
                .build());
new DeploymentApi(client)
        .createDeployment(DeploymentApi.APICreateDeploymentRequest.newBuilder()
                .deploymentName("orders")
                .data(BinaryContent.fromPath(Path.of("order-approval.bpmn")))
                .build());

// a binary variable
new ProcessInstanceApi(client)
        .setProcessInstanceVariableBinary(
                processInstanceId, "contract", BinaryContent.of("contract.pdf", pdfBytes), "File");
System.out.println("uploaded");
```

**File names.** The engine keeps the name as it arrives: spaces, umlauts and other characters (sent as UTF-8) arrive unchanged, and the
integration tests read the resource name back. A name with a double quote or a control character (a line break) is refused with an
`IllegalArgumentException` instead of being changed, by `BinaryContent.of`, `fromPath` and `MultipartFormData.addFile`.

The request object of an operation with many parameters (`createDeployment` has six) names each one; the positional method takes all
of them in order.

The OpenAPI document has **one** file per `POST /deployment/create` call. The engine takes more files in one deployment, and it
attaches a diagram only to a model that is deployed together with it (the file is named
`<model file name without .bpmn>.<process key>.png`). For that, build the request with `MultipartFormData` and send it with
`HttpExchange.send`. It uses the client's authentication, read timeout and `HttpClient`, and it raises the engine's error as an
`ApiException`, like a generated operation (this is the code the integration tests run):

```java
MultipartFormData form = new MultipartFormData()
        .addText("deployment-name", "orders")
        .addFile("data", BinaryContent.of("order-approval.bpmn", bpmnBytes))
        .addFile("diagram", BinaryContent.of("order-approval.order-approval.png", "image/png", pngBytes));

// HttpExchange.send adds the client's authentication and read timeout, and raises the engine's error as an ApiException
HttpExchange.Answer answer = HttpExchange.send(
        client,
        "createDeployment",
        HttpRequest.newBuilder(URI.create(client.getBaseUri() + "/deployment/create"))
                .header("Content-Type", form.contentType())
                .header("Accept", "application/json")
                .POST(form.publisher()));
DeploymentWithDefinitionsDto deployment = answer.json(client.getObjectMapper(), DeploymentWithDefinitionsDto.class);
System.out.println("deployed " + deployment.getId());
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

Defaults: 10 seconds to connect and 60 seconds for the whole exchange (`OperatonRestApi.DEFAULT_CONNECT_TIMEOUT`,
`DEFAULT_READ_TIMEOUT`). The read timeout bounds the request until the **last byte of the body** has arrived, not only the headers: an
engine that sends the headers and then stalls raises `ApiException` with the status and an `HttpTimeoutException` as cause, after the timeout. A value the
platform cannot represent (a duration of more than about 146 years) is refused when the configuration is built.

- **Long polling.** `ExternalTaskApi.fetchAndLock` with an `asyncResponseTimeout` holds the request open on the engine. The
  `readTimeout` must be **longer** than the `asyncResponseTimeout`, or the default timeout cuts the poll.

```java
// readTimeout must be longer than the asyncResponseTimeout the engine is asked to hold the request for
ApiClient polling = OperatonClientConfig.builder()
        .baseUrl(System.getenv("OPERATON_URL"))
        .readTimeout(Duration.ofSeconds(30)) // more than the 2 s below
        .build()
        .apiClient();

List<LockedExternalTaskDto> locked = new ExternalTaskApi(polling)
        .fetchAndLock(new FetchExternalTasksDto()
                .workerId("worker-1")
                .maxTasks(1)
                .asyncResponseTimeout(2000L)
                .addTopicsItem(new FetchExternalTaskTopicDto().topicName("no-such-topic").lockDuration(10_000L)));
System.out.println("locked " + locked.size());
```

- **After a write timeout the outcome is unknown.** When a request that changes something (start a process instance, complete a
  task) raises a timeout, the engine may or may not have executed it. The client does not retry: it cannot know whether a second
  attempt would run the request twice. Look at the engine's state before you repeat the write.
- There are no retries to configure, so no retry can repeat a write.

### Limitations

- One file per deployment call in the generated operation; more files: see the multipart snippet above.
- A request body with a form that is `application/x-www-form-urlencoded` is not supported by the template: such an operation does not compile, so the build fails instead of sending a wrong request (the document has none today).
- The CSV forms of two reports (`GET /history/process-instance/report`, `GET /task/report/candidate-group-count`) are not reachable:
  the operations return the JSON form. Send the request with `HttpExchange.send` and an `Accept: text/csv` header for CSV.
- `ApiException` is checked: the generator has the option `useRuntimeException`, and the client keeps the checked form so that every caller is made to handle a failed call; the decision is in the design notes.
- Only a `204` without a body gives `null` for an operation that has a return type; an empty `200` is an error. The generator's `Configuration`, static default client, response interceptors and asynchronous (`CompletableFuture`) operations are not generated.
- Files are in memory; a very large download or upload needs memory of its size.
- Fields that 2.2.3 added are sent as they are to an older engine; whether a 1.0 or 2.0 engine ignores or refuses them is not verified by the tests.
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
| `readTimeout` | `Duration` | 60 s | Time to wait for the whole answer, headers and body, per request; positive; longer than any `asyncResponseTimeout`. |
| `allowInsecureHttp` | `boolean` | `false` | Accept plain `http` to a host that is not this machine. |
| `httpClientBuilder` | `HttpClient.Builder` | `ApiClient.createDefaultHttpClientBuilder()` | Your own builder (proxy, TLS, executor); the connect timeout is set on it and redirects are switched off on it, so it is shared by every client this configuration creates. |

`apiClient()` returns a new `ApiClient` each time, each with one `HttpClient` of its own (rebuilt only when the builder or the connect
timeout is changed afterwards). Configure it once and share it, with its API objects, read-only. A trailing slash of the base
URL never gives a `//` in a request. A header that you pass to an operation (the `headers` map) replaces a header the client sets
itself (`Content-Type`, `Accept`), in any letter case; it is never sent twice.

## Compatibility

The client is generated from the REST API document of Operaton 2.2.3 (`OperatonRestApi.REST_API_VERSION`) and verified against
the minors below (`OperatonRestApi.COMPATIBLE_OPERATON_MINORS`, `extension.yml`). The integration tests run unchanged against
`operaton/operaton:<version>` of each minor; the exact patch versions are the pins in [`compatibility/`](../../compatibility/).

| Operaton | Verified with |
|---|---|
| 1.0 | 1.0.x (latest patch) |
| 1.1 | 1.1.x (latest patch) |
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

A sweep of every `GET` operation that needs no parameter ran unchanged on all of them and gave the same table on every pin: 85 operations,
81 answered, 4 errors by design (the engine answers `404` or `400` for them).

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

Build preconditions: the build needs the network at `generate-sources` (it unpacks the OpenAPI document from Maven Central), so it
does not run offline unless the artifact is in `~/.m2`; an IDE shows no generated classes until the module has been built once
(`./mvnw -B -pl java-rest-client -am generate-sources`); and `./mvnw install` writes a `-SNAPSHOT` of the client into `~/.m2`
(the example uses it). Until the first release, build the client from source.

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
| Multipart bodies with Apache `httpmime` and a pipe thread | `MultipartFormData` in memory; a url-encoded form fails the build | `api.mustache` |
| Text answers fail on other content types | Decoded with the charset of the answer | `api.mustache` |
| Bodies decoded with the platform charset | UTF-8 | `api.mustache` |
| Unknown enum values break reading, nullable enums return `null` | `UNKNOWN_DEFAULT_OPEN_API` | `enumUnknownDefaultCase`, `modelEnum.mustache`, `modelInnerEnum.mustache` |
| `ApiException` without the engine's error | `getEngineErrorType()`, `getEngineErrorMessage()` | `apiException.mustache` |
| No default timeouts, the body is read without a deadline | 10 s connect, 60 s for the whole exchange, status and headers kept on every failure | `HttpExchange`, `ApiClient.mustache`, `OperatonRestApi` |
| A static default client, `Configuration`, host and base-path setters | Only `OperatonClientConfig` builds a client, and checks the URL and credentials | `ApiClient.mustache`, `supportingFilesToGenerate` |
| Path parameters encoded and sent as they are | `""`, `.`, `..` refused, the rest percent-encoded | `ApiClient.pathParameter`, `api.mustache` |
| Redirects as the `HttpClient` decides | Never followed | `OperatonClientConfig` |
| One `HttpClient` built per call | One per `ApiClient` | `ApiClient.mustache` |
| `javax.annotation`, `jakarta` and `jsr305` annotations | None; `org.jspecify` nullness | `generatedAnnotation.mustache`, `useJspecify`; `useJakartaEe` |
| Generation timestamp in every file | None | `hideGenerationTimestamp` |
| Generator's header | The repository's license header | `licenseInfo.mustache` |

### Sources and attribution

The templates in `openapi/templates/` are ported from the Java templates (library `native`) of
[OpenAPI Generator](https://github.com/OpenAPITools/openapi-generator) v7.28.0 (Apache-2.0) and changed for this client. Each carries
a "Ported from" comment (a Mustache comment that does not reach the generated code); [`NOTICE`](NOTICE) and the repository's `NOTICE`
list them. **No code of the REST client of camunda-community-hub was used.**

### Design notes and best-guess decisions

- **Updating the OpenAPI document.** Change `operaton-rest-api.version` in `java-rest-client/pom.xml` **and**
  `OperatonRestApi.REST_API_VERSION` (`CompatibilityConstantsTest` compares them), then run the unit tests and the integration
  tests against every minor in the matrix; a new operation or field shows up as generated code, a removed one as a compile error.
- **Why there is no Spring Boot starter.** The client has no engine to register into and nothing to configure at start-up: a starter would
  only wrap `OperatonClientConfig`. An application builds the `ApiClient` once and shares it as a bean in its own configuration.
- **Checked `ApiException`.** The generator can emit an unchecked one (`useRuntimeException`); the checked form is kept so that a call
  that can fail says so in its signature and every caller has to decide what happens then (an unreachable engine is normal, not a bug).
- **In-memory files.** A `BinaryContent` is bytes plus a name. Streaming is not offered; the memory cost is stated under Limitations.
- **Default timeouts.** 10 s and 60 s for the whole exchange: a request never waits forever; a long-running operation raises `readTimeout`.
- **Null on `204`.** A `204` without a body is not an error, so the return type's value is `null`; an empty `200` is an error.
- **Dates truncate towards the past.** `.123456` is sent as `.123`, never rounded up.
- **Versions.** The client is generated from 2.2.3 and declares 1.0 to 2.2, because the integration tests pass unchanged on
  every one of them.
- **One minor-independent build.** The parent POM imports the Operaton BOM for `operaton.version`; the client declares its own
  Jackson, `jackson-databind-nullable` and `jspecify` versions so that the BOM of a minor cannot change them.
- **The REST API pin is invisible to Dependabot.** The document's version is inside the `artifactItem` of the unpack goal, so
  Dependabot does not update it; `operaton-rest-api.version` is changed by hand when a newer document is wanted.
- **The generator plugin does not remove stale output.** After a change of the supporting files run `clean`, or an old generated class stays.

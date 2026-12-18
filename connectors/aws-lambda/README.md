# AWS Lambda connector

Invokes AWS Lambda functions synchronously or asynchronously from BPMN, maps function errors to BPMN errors and checks the payload size before the call.

## When to use

Use it when a process step is implemented as a Lambda function: a credit check, a document conversion, a pricing rule, a notification fan-out. A synchronous call returns the function's response to the process; an asynchronous call hands an event to Lambda and the process moves on. A function that reports a business error on purpose (Lambda's `Handled` function errors) becomes a BPMN error that a boundary event can route; a crash, a timeout or any other `Unhandled` function error fails the job instead (retries, then an incident), so nothing ends silently. You can change both mappings per call (see "Function errors").

Not for long-running functions: a synchronous call blocks a job executor thread until the function answers or `socket-timeout` (default 4 minutes) passes, and the call must stay below the job lock time (see "Invocation semantics and the job lock"). For long-running work invoke asynchronously and correlate the result with a message. Not for calling Lambda function URLs or API Gateway (use an HTTP connector), and not for streaming responses (`InvokeWithResponseStream` is not supported).

## Installation

The connector is registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-lambda</groupId>
  <artifactId>aws-lambda-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one connection (see Configuration); the application refuses to start without one.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-lambda</groupId>
  <artifactId>aws-lambda-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
LambdaConfig lambda = new LambdaConfig();
lambda.setRegion("eu-central-1");
AwsLambdaConnectorPlugin plugin = new AwsLambdaConnectorPlugin();
plugin.setConnections(Map.of("default", lambda));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(plugin);
// after the engine is closed: plugin.close();
```

**Shared engine / distribution**: put `aws-lambda-connector-0.2.0.jar` and the AWS SDK jars it depends on into the engine's `lib/` and add `io.github.kthoms.operaton.connector.awslambda.AwsLambdaConnectorPlugin` to the process engine plugins in `bpm-platform.xml`. `bpm-platform.xml` converts plugin properties only to text, `int`, `long`, `float` and `boolean`, so the plugin's `connections` (a map of objects) cannot be set there: add a small subclass of `AwsLambdaConnectorPlugin` whose constructor calls `setConnections` (and `setDefaultConnection`), with secrets from environment variables for example, and name that subclass in `bpm-platform.xml`; `stringVariableLimit` can stay a plugin property there.

**IAM and scoping.** The IAM identity needs `lambda:InvokeFunction` on the functions it calls. Scope the permission to the specific function ARNs (and qualifiers) the processes use, never `*`: `functionName` is a process parameter, so whoever can influence the variable behind it can run any function the identity may invoke, with that function's role, and a full ARN may even name another account's function. Never take `functionName` from user input. As a second guard the connection can list the functions it may call: `allowed-functions` (see Configuration) refuses every other function before the call.

**Credentials.** Static keys and `profile` work as configured. Without either, the AWS default credential chain applies: system properties, environment variables, web identity (EKS IRSA), the shared profile, container credentials, instance profile. The connector ships the SDK modules that web identity and profiles with `role_arn` (`sts`) and SSO profiles (`sso`, `ssooidc`) need, which the SDK loads only when they are on the classpath ([credential providers](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-temporary.html)); the tests cover a profile with `role_arn` end to end against a local STS and Lambda stub and that the web identity provider can be built. Do not enable `DEBUG` logging for `software.amazon.awssdk` in production: the SDK's request signer then logs the canonical request, including the session token and the access key id (never the secret key). The connector's own log output never contains credentials (the tests capture the connector's loggers at every level, TRACE included, and check this).

## Usage

One connector, `lambda-invoke`, and its delegate `LambdaInvokeDelegate` (bean `lambdaInvokeDelegate` with the starter). Parameters marked * are required.

| Parameter | Meaning |
|---|---|
| `functionName`* | Function name, full ARN or partial ARN; may carry a `:qualifier`. |
| `payload` | The request body. Text and `byte[]` are sent as they are, a file variable as its content, maps, lists, arrays, numbers and booleans as JSON. Inside a map or list only `null`, booleans, finite numbers, text (also characters and enum constants), maps, lists and arrays are accepted; anything else (a date, a nested `byte[]`, `NaN` or an infinite number, an arbitrary object) fails the call with the type and the path of the value, because the function would otherwise receive garbage: convert such values to text first. A structure that contains itself, nests deeper than 64 levels, or writes more than 3,000,000 values or 6 MiB of text (a structure that repeats the same objects grows exponentially) fails the call with the type and the path. Absent: no body is sent. |
| `invocationType` | `RequestResponse` (default, alias `sync`) or `Event` (alias `async`). |
| `qualifier` | Version number or alias. |
| `connection` | Name of a configured connection; the default connection when absent. |
| `onFunctionError` | What a function error does: `default` (absent), `bpmnError`, `fail` or `result`, see below. |
| `clientContext` | Client context as JSON text, at most 3,583 bytes (`RequestResponse` only). |
| `logTail` | `true` returns the last 4 KB of the execution log as `logTail` (`RequestResponse` only); **the log tail is stored as a process variable** (whole, the delegate applies no cut), so it lands in the runtime and history tables (and Cockpit): do not enable it for functions that log secrets or personal data. |

Response parameters (a connector maps them with `operaton:outputParameter`):

| Parameter | Meaning |
|---|---|
| `functionName`, `invocationType` | Echo of the call (`Event` or `RequestResponse`). The delegate stores both as they are, never through the `string-variable-limit` conversion (the function name is the process's own input). |
| `payload` | The response body as text, decoded as UTF-8 (a binary response is damaged here: use `payloadBytes`); `null` when it is empty (asynchronous call). Never cut: the delegate stores a text longer than `string-variable-limit` as a JSON object value (see "Long texts and the string-variable-limit"); in a connector's output mapping use `${S(payload)}` for a long JSON response. |
| `payloadLength` | Size of the response in bytes. |
| `payloadBytes` | The response body as `byte[]`, always complete (not stored as a variable by the delegate). |
| `statusCode` | 200 for a synchronous call, 202 for an asynchronous one. |
| `requestId`, `executedVersion` | The AWS request id and the version that ran (set for both invocation types when the answer carries them). |
| `functionError`, `errorType`, `errorMessage` | Set when the function failed and `onFunctionError` is `result`; `errorType` and `errorMessage` are not cut. |
| `logTail` | The decoded log tail when requested, whole (at most 4 KB). |

A synchronous call from a service task with a boundary error event:

```xml
<bpmn:serviceTask id="check" name="Check credit">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="functionName">credit-check</operaton:inputParameter>
        <operaton:inputParameter name="payload">
          <operaton:map>
            <operaton:entry key="orderId">${orderId}</operaton:entry>
            <operaton:entry key="amount">${amount}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:outputParameter name="creditDecision">${payload}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>lambda-invoke</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:boundaryEvent id="rejected" attachedToRef="check">
  <bpmn:errorEventDefinition errorRef="Error_credit_rejected" operaton:errorMessageVariable="reason"/>
</bpmn:boundaryEvent>
```

The delegate takes the same parameters from the task's input parameters (`operaton:class="io.github.kthoms.operaton.connector.awslambda.delegate.LambdaInvokeDelegate"` or `operaton:delegateExpression="${lambdaInvokeDelegate}"`) and writes the response parameters as variables `<resultPrefix><Name>` (`resultPrefix` defaults to `lambda`: `lambdaPayload`, `lambdaStatusCode`, ...). It adds `payloadVariable` (the variable to send; a file variable is sent as its content), `sendExecutionContext` (see "Invocation semantics and the job lock") and stores every response text through the rule in "Long texts and the string-variable-limit".

### Function errors

When a function ran and failed (an exception it raised, a crash, a timeout), Lambda answers HTTP 200 with the header `X-Amz-Function-Error` and an error document `{"errorType": ..., "errorMessage": ...}` as the body. Lambda documents `Handled` as an error the runtime caught and formatted into the error document, and `Unhandled` as one the runtime did not handle, for example an out-of-memory kill or a timeout ([Invoke API](https://docs.aws.amazon.com/lambda/latest/api/API_Invoke.html)). How a runtime classifies an exception your code raises is up to the runtime: LocalStack 3.8's Python 3.12 runtime, used by this repository's tests, reports both a raised exception and a function that merely returns a document with `errorType` and `errorMessage` as `Unhandled` and never as `Handled` (the tests assert exactly that), so LocalStack cannot exercise the `Handled` path: that one is tested against a stub that speaks the wire protocol. Check what your runtime returns before you rely on the default mapping. `onFunctionError` decides:

| Value | Effect |
|---|---|
| absent or `default` | A `Handled` error is a BPMN error (below). **Anything else, `Unhandled` included, fails the job** with a `LambdaConnectorException` (retries according to the job's retry configuration, then an incident, so a crash or timeout never ends silently). |
| `bpmnError` | **Every** function error, `Unhandled` included, is a BPMN error. Use it for functions whose runtime reports the exceptions they raise as `Unhandled` and that signal business outcomes this way, and catch what you do not route, see the warning below. |
| `fail` | Every function error fails the job, `Handled` included. |
| `result` | Nothing is thrown; the call completes with `functionError`, `errorType`, `errorMessage` and the error document as `payload`. |

A BPMN error has the **`errorType` as its error code** (`CreditRejected`, `ValueError`, `java.lang.IllegalStateException`, ...), or `LambdaFunctionError` when the document has none, is longer than `string-variable-limit` or is not text (an error code can be stored as a variable and a function may return any text); the message is `Function '<name>' failed (<Handled/Unhandled>): <errorMessage>`, cut to `string-variable-limit`. A boundary error event with that code (or without a code, to catch every function error) routes it, and `operaton:errorMessageVariable` / `operaton:errorCodeVariable` capture message and code.

**Warning: an uncaught BPMN error ends the execution silently.** Engine behaviour, observed in this repository's tests on Operaton 2.0, 2.1 and 2.2 (`LambdaConnectorEngineTest.aBpmnErrorWithoutAMatchingHandlerEndsTheProcessInstanceSilently`): when no boundary event or event subprocess catches the error, no incident is created, the execution ends at the service task and, with no other execution left, the process instance is COMPLETED without reaching an end event of the model (see the error events chapter of the [Camunda 7 manual](https://docs.camunda.org/manual/7.21/reference/bpmn20/events/error-events/) for how errors are caught). With `bpmnError`, always model a catch-all error boundary event (no error reference) next to the specific ones, as the example does, or let the default fail the job.

Everything else is not a function error and always fails the job with a `LambdaConnectorException` (the AWS error code, HTTP status and message in the text): unknown function or qualifier (`ResourceNotFoundException`), a function outside `allowed-functions`, denied access, throttling (`TooManyRequestsException`), invalid request body (`InvalidRequestContentException`), a request or response too large for Lambda, a transport failure, a client context above 3,583 bytes, an asynchronous call that Lambda does not answer with 202.

### Invocation semantics and the job lock

**An invocation is at-least-once.** A job that fails after the function ran (the engine transaction rolls back, an optimistic locking conflict, a failing output mapping, the job's own retry after a `LambdaConnectorException`) runs the connector again, and that invokes the function again. The connector does not deduplicate. Make functions idempotent. A stable idempotency key is the execution id: the delegate's `sendExecutionContext: true` sends `{"custom": {"operatonProcessInstanceId", "operatonExecutionId", "operatonActivityId"}}` as the client context (`context.client_context.custom` in the function; `RequestResponse` only, exclusive with `clientContext`), and the execution id is the same on every retry of the job. With the connector, put the ids into the `payload` yourself (`${execution.id}`).

**The call must finish inside the job lock.** A synchronous call holds the job and its database transaction until the function answers. The job executor's default `lockTimeInMillis` is 5 minutes; a job whose call outlives the lock can be acquired by **another node while the first call is still waiting**, which invokes the function a second time. The worst case of one call is `(connect-timeout + socket-timeout) × max-attempts`, and the connector enforces it: it is set as the AWS SDK client's `apiCallTimeout`, which covers the whole call (every attempt, the backoff between attempts and the wait for a pooled HTTP connection), so a call that would outlive it fails with a timeout instead of holding the job. With the defaults that is `(10 s + 4 min) × 1 = 250 s`, below the lock. At startup the plugin logs a WARN for every connection whose worst case reaches the engine's `lockTimeInMillis` (when the job executor is configured). Functions can run up to 15 minutes: invoke longer ones with `Event` and correlate the result, or raise `lockTimeInMillis` above the worst case. Do not raise `socket-timeout` beyond the lock merely to match the function's timeout.

**Asynchronous (`Event`) calls.** Lambda answers 202 once it queued the event; the connector fails the job for any other status. A failure of the function itself is invisible to the process: Lambda retries an asynchronous invocation twice and then drops the event or sends it to the function's dead-letter queue or on-failure destination, so configure those on the function and do not rely on `onFunctionError` for `Event` calls.

### Payload size

The request body is checked **before the call**: a payload above the limit of its invocation type fails with `LambdaPayloadTooLargeException` and nothing is sent, so a retry never invokes the function.

| Invocation type | Limit (default) | Source |
|---|---|---|
| `RequestResponse` | 6 MB = 6,291,456 bytes (request; the response has the same limit, enforced by Lambda) | [Lambda quotas](https://docs.aws.amazon.com/lambda/latest/dg/gettingstarted-limits.html) |
| `Event` | 1 MB = 1,048,576 bytes | same page |

The Lambda documentation counts 1 MB as 1,024 KB. The quotas page lists 1 MB for asynchronous invocations (it was 256 KB before the 2025 increase); the limits can be lowered per connection (for example `max-async-payload-bytes: 262144` to match the older quota) but never raised above these ceilings. The 6 MB limit of the response is enforced by Lambda, not by the connector.

### Long texts and the string-variable-limit

A process variable of type String holds at most 2000 characters on Oracle and 4000 on the other databases, and a longer value fails the transaction when it is flushed, which would repeat the invocation on retry. The delegate therefore stores every response text (`payload`, `logTail`, `errorType`, `errorMessage`, ...) as a String up to `string-variable-limit` characters (default 2000, 1 to 4000) and a longer text as an object value in the JSON data format, which reads back as the same string in expressions and delegates. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and the call fails with an explanation without it.

An invocation must not fail while storing its result, because the job would run again and invoke the function a second time. A synchronous response is at most 6 MB (Lambda's quota), which is more than any limit, so **on an engine without Spin JSON a synchronous invocation is refused before the call**, with a message that names the missing plugins. An asynchronous invocation (`Event`) has no response text but the request id, the `executedVersion` header if the answer carries one (Lambda documents up to 1024 characters, pattern `$LATEST` or digits, [Invoke](https://docs.aws.amazon.com/lambda/latest/api/API_Invoke.html)) and a body Lambda does not send for an `Event`, so it always runs. If one of these texts is longer than `string-variable-limit` and the engine has no Spin JSON, the delegate logs a `WARN` (function, request id, variable, length; never the value) and leaves that variable unset: **`<resultPrefix>RequestId`, `<resultPrefix>ExecutedVersion` and `<resultPrefix>Payload` can be unset after a confirmed `Event` invocation**, the other variables are still set, and the step completes (the invocation is confirmed, a retry would invoke the function again).

The connector (`lambda-invoke`) returns the texts as they are and cannot check where you map them: a long response mapped with `${payload}` into a variable fails at flush; map it with `${S(payload)}` (a JSON response) or reduce it in the function.

Behaviour change from 0.1.x and 0.2.x (both behave the same here; checked against the v0.2.0 README): on an engine without Spin JSON every synchronous delegate invocation is now refused before the call (the rule above: a synchronous response can be larger than any limit); in 0.1.x and 0.2.x it ran and a long payload was left out. `payload` is no longer left out when it is longer than `string-variable-limit`. The variables `payloadOverflow` (connector response) and `<resultPrefix>PayloadOverflow` and `<resultPrefix>PayloadFile` (delegate) no longer exist; the delegate stores the complete text as a JSON object value in `<resultPrefix>Payload` instead, and `logTail`, `errorType` and `errorMessage` are no longer cut to the limit. Messages of thrown errors (incident and BPMN error messages) and an `errorType` longer than the limit as BPMN error code are still cut or replaced, because they are not result variables.

### Retries

The AWS SDK retries throttled and failed requests by default, which would run a function twice. `max-attempts` defaults to **1** (no automatic retry); retry through the job's `failedJobRetryTimeCycle` and make functions idempotent, or raise `max-attempts` for functions that are.

## Configuration

Spring Boot prefix `operaton.extensions.connector.aws-lambda.`; on a plain engine the same names are the setters of `AwsLambdaConnectorPlugin` (`connections`, `defaultConnection`, `stringVariableLimit`) and `LambdaConfig`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Spring Boot only: switches the auto-configuration off. |
| `default-connection` | | Connection used when a call names none; optional when exactly one is configured. |
| `string-variable-limit` | `2000` | Longest text the delegate stores as a String variable, 1 to 4000; a longer text is stored as a JSON object value (Spin JSON needed, see "Long texts and the string-variable-limit"). Error and incident messages are cut to it. 2000 is the text column on Oracle; on other databases you may raise it to 4000. A value outside 1 to 4000 stops the application at startup. |
| `connections.<name>.endpoint` | | Endpoint override for LocalStack and other emulators; unset for AWS. |
| `connections.<name>.allow-insecure-http` | `false` | Allows an `http://` endpoint for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only (LocalStack on the same machine), so credentials and signed requests do not travel in clear text. Only `http` and `https` endpoints are accepted either way Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `connections.<name>.region` | AWS chain; `us-east-1` with an endpoint | AWS region. |
| `connections.<name>.access-key`, `secret-key`, `session-token` | | Static credentials; `access-key` and `secret-key` go together, `session-token` needs them. |
| `connections.<name>.profile` | | Profile of the shared AWS config files; excludes `access-key`. Without either, the AWS default credential chain is used. |
| `connections.<name>.max-sync-payload-bytes` | `6291456` | Request limit of `RequestResponse`; 1 to 6,291,456. |
| `connections.<name>.max-async-payload-bytes` | `1048576` | Request limit of `Event`; 1 to 1,048,576. |
| `connections.<name>.connect-timeout` | `PT10S` | Time to open the connection. |
| `connections.<name>.socket-timeout` | `PT4M` | Time to wait for the response of a synchronous call (an idle read timeout, which is the whole wait of a synchronous call). Keep `(connect-timeout + socket-timeout) × max-attempts` below the job lock time, see "Invocation semantics and the job lock". |
| `connections.<name>.max-attempts` | `1` | Attempts per call including the first, 1 to 10. |
| `connections.<name>.allowed-functions` | empty (any) | Names, partial or full ARNs of the functions the connection may invoke, compared exactly after a trailing `:qualifier` is removed (use the same form in the model as in the list: a name does not match the ARN of that function). Any other function is refused before the call. This does not replace scoping `lambda:InvokeFunction` in IAM. |

Invalid configuration (half a key pair, a limit above Lambda's, a bad URL, a blank `allowed-functions` entry) stops the engine at startup with a message naming the connection and the property. Problems that only the AWS side can tell (no region and no AWS chain, a missing profile, credentials that cannot be resolved) surface on the first call as a failing job, because the SDK clients are created and the credentials resolved lazily. Credentials never appear in messages or `toString()`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): an order process that checks the customer's credit with a synchronous Lambda call (a rejection is a BPMN error that ends in "Order rejected") and then notifies the warehouse with an asynchronous call.

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the aws-dynamodb connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/aws-lambda   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                              # whole extension incl. the example (Docker needed)
./mvnw -B -pl aws-lambda-connector -am verify -Doperaton.version=2.1.6 # another Operaton version
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests: unit tests (configuration table, payload limits at the exact boundary against an unreachable endpoint, payload conversion), protocol tests against a local server that speaks the Lambda Invoke wire format (throttling and retries, `Handled` errors, timeouts, multibyte text, credentials absent from logs and exceptions, with the connector's loggers captured at TRACE; payload writer limits: reference cycles, exponential repetition of shared objects, value and size caps; the SDK client's `apiCallTimeout` equal to the worst case), a credential chain test against a local STS stub, engine tests with `ProcessEngineExtension` (H2) from BPMN against a real Lambda implementation (LocalStack 3.8 via Testcontainers, Python 3.12 functions, including one that raises and one that returns an error document, both answered as `Unhandled`; LocalStack starts the function runtimes as containers through the Docker socket).

Design notes and best-guess decisions:

- Fresh implementation; the only ported code is `internal/LongText.java` (see above). AWS SDK for Java v2 (`LambdaClient`, Apache HTTP client; the Netty client is excluded), Apache-2.0.
- One connector `lambda-invoke` with `invocationType` instead of two connectors (`lambda-invoke`/`lambda-invoke-async`): the parameters, results and error handling are the same.
- The Connect SPI instantiates connectors without configuration, so the connector finds its connections through the engine that runs the command (`Context.getProcessEngineConfiguration()`, then the registered `AwsLambdaConnectorPlugin`, also inside Spring Boot's composite plugin). No static state; two engines in one JVM have independent connections.
- The BPMN error code is the function's `errorType` so a model can route by the exception class a function raises; the connector propagates a `BpmnError` through the Connect layer, which the engine routes like a delegate's.
- The default splits by Lambda's `X-Amz-Function-Error`: `Handled` is a BPMN error, everything else fails the job, because a BPMN error with no handler ends the execution without an incident (observed in `aBpmnErrorWithoutAMatchingHandlerEndsTheProcessInstanceSilently`) and a timed-out or crashed function must not complete a process silently. `bpmnError`, `fail` and `result` are the explicit overrides.
- Payload limits default to the documented Lambda quotas and can only be lowered. `DryRun` invocations, response streaming, function management (create, update, publish) and event source mappings are out of scope.
- `executedVersion`, `functionError` and friends are returned as `null` (not omitted) when Lambda sends none, so output mappings never fail on a missing name.
- The response is parsed only for the error document (`errorType`, `errorMessage`), with the JSON reader that ships with the AWS SDK; payloads are written with a small built-in JSON writer, so the connector needs no JSON library from the host.
- The SDK client of a connection is not closed when the engine closes (the Operaton plugin API has no shutdown hook): call `AwsLambdaConnectorPlugin.close()` yourself; the starter does it through the Spring bean lifecycle.
- Known limits: a synchronous call holds a job executor thread; no per-call credentials; no cross-account assume-role chains beyond what the AWS credential chain (profile with `role_arn`) provides; no proxy or custom TLS settings per connection (use the JVM's system properties); unknown parameter names are ignored (a typo in `onFunctionError` is refused, a typo in a parameter name falls back to its default: Connect adds parameters of its own, so the connector cannot reject unknown names).

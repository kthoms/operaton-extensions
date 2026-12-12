# Apache Camel connector

Connect Apache Camel to Operaton processes in both directions: a service task sends process variables to any Camel endpoint and gets the reply back, and Camel routes start processes, correlate messages, signal waiting activities and work external tasks through the `operaton-bpm:` component. Camel brings the 300+ components (files, HTTP, JMS, mail, databases, ...); the connector is the bridge to the engine.

## When to use

- A process step must call something that Camel already speaks (an SFTP drop, a SOAP service, a JMS queue, a REST API with a Camel route in front of it), and you want the call to be a route, not a Java delegate.
- A Camel route receives something (a file, a message, an HTTP call) and must **start a process, correlate a message or signal** a waiting instance.
- A route should **do the work of an external task topic**: fetch, lock, process in a route, and complete, fail or raise a BPMN error from the route's result.

Not for: transport-specific semantics that a dedicated connector does better (transactional publish after commit, acknowledgement only after the engine call succeeded: see the [Kafka](../kafka/README.md) and [AMQP](../amqp/README.md) connectors), exactly-once delivery (see "Delivery semantics" below), and Camel on Camunda 7 package names (`camunda-bpm:` endpoints and `org.camunda` classes are not accepted; this is a port to Operaton).

### Delivery semantics

| Direction | Guarantee |
|---|---|
| Service task to Camel (`camel.sendTo`, `camelSend`) | The route runs inside the engine transaction, on the job executor thread when the task is asynchronous. A failed route fails the task: the transaction rolls back and, for an `asyncBefore` task, the job is retried and finally becomes an incident. A route that already did a side effect (sent a mail) is **not** rolled back: make routes idempotent, or use `asyncBefore` and a business key the receiver deduplicates on. |
| Route to engine (`start`, `message`, `signal`) | A failed engine call fails the exchange (the route's error handler applies). `start` is **not** idempotent: a redelivered exchange starts another instance; give the process a unique business key and check it, or correlate by message. |
| External task consumer | At-least-once. A task is locked for `lockDuration`; the answer is sent after the route finished. A crash between the route and the answer lets the task expire and be fetched again: the route runs again. Make the route idempotent (the example derives its tracking number from the order id). |

## Installation

Plain engine or any JVM application (you provide `operaton-engine` and Camel with the components you use):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.camel</groupId>
  <artifactId>camel-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

```java
CamelContext camel = new DefaultCamelContext();
camel.addComponent("operaton-bpm", new OperatonBpmComponent(processEngine));   // or bind a ProcessEngine in the registry
CamelSender sender = new CamelSender(camel);
// expression beans for service tasks:
configuration.setBeans(Map.of("camel", new CamelServiceImpl(sender), "camelSend", new CamelSendDelegate(sender)));
// ... on shutdown: sender.close();
```

Without `addComponent`, Camel finds the component by service discovery and the component takes the one `ProcessEngine` bound in the Camel registry; no engine, or more than one, fails the start of the component.

Spring Boot (Operaton starter and Camel's Spring Boot starter on the classpath):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.camel</groupId>
  <artifactId>camel-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

The starter registers the component (bean `operaton-bpm`, the name Camel looks up), a `CamelSender` on the application's `CamelContext`, and the beans `camel` and `camelSend`. Add the Camel components your routes use as `camel-<name>-starter` dependencies.

Shared engine: not supported out of the box (the component needs a `ProcessEngine` instance and a `CamelContext` of the application).

## Usage

### BPMN to Camel: a service task calls a route

Expression, all process variables as a `Map` body, reply stored in a variable:

```xml
<serviceTask id="enrich" operaton:expression="${camel.sendTo('direct:enrich')}" operaton:resultVariable="reply"/>
```

`camel.sendTo(endpoint)` sends all variables, `camel.sendTo(endpoint, 'a, b?')` only the named ones (a trailing `?` allows a missing or null variable, any other missing variable fails the task; `''` sends none), and `camel.sendTo(endpoint, 'a', 'corr-7')` also sets the exchange property `CamelOperatonBpmCorrelationKey`, so the route can correlate a later reply with `operaton-bpm:message?correlationKeyName=...`.

Delegate with input parameters, for tasks that should store several variables:

```xml
<serviceTask id="check" operaton:delegateExpression="${camelSend}">
  <extensionElements><operaton:inputOutput>
    <operaton:inputParameter name="endpoint">direct:check-credit</operaton:inputParameter>
    <operaton:inputParameter name="variables">customer,total</operaton:inputParameter>
    <operaton:inputParameter name="replyAsVariables">true</operaton:inputParameter>
  </operaton:inputOutput></extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `endpoint` | required: the Camel endpoint URI; its scheme must be allowed, see "Which endpoints a process may call" |
| `variables` | `*` or absent: all process variables; otherwise comma separated names or a list, trailing `?` for optional |
| `bodyVariable` | send only the value of this variable as the body (it must not be null) |
| `inOut` | default `true`: wait for the reply; `false`: in-only, no reply |
| `resultVariable` | store the reply body in this variable |
| `replyAsVariables` | default `false`: set the entries of a `Map` reply as process variables (a reply that is not a map with string keys fails the task) |
| `correlationKey` | exchange property `CamelOperatonBpmCorrelationKey` |

The exchange carries the properties `CamelOperatonBpmProcessInstanceId` and `CamelOperatonBpmBusinessKey`.

**Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction when it ends, and a retry repeats the call. A route body is easily longer. Every text this connector hands to the engine therefore passes through one place: a text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else is refused when the component or delegate is created) is stored as an object value in the JSON data format, which reads back as the same `String` in expressions and delegates. That covers the body, headers and properties that `operaton-bpm:start` sends, the body of `operaton-bpm:message` and `operaton-bpm:signal`, the reply and the reply entries that `camelSend` stores (`resultVariable`, `replyAsVariables`) and the entries of the map that answers an external task (`poll-externalTasks`, `async-externalTask`). A message is never refused for its length. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it the exchange fails with an explanation (a service task fails, an external task fails with the reason, retries and an incident as usual) and nothing is stored. On a database other than Oracle you may raise the limit up to 4000: Spring Boot property `string-variable-limit`, or `setStringVariableLimit` / the constructor argument of `OperatonBpmComponent` and the constructor argument of `CamelSendDelegate`. Two things stay with you. The expression `${camel.sendTo(...)}` stores its result through the engine's own `resultVariable`, which cannot convert: use the `camelSend` delegate with `resultVariable` for a reply that may be long (or `${S(camel.sendTo(...))}` when the reply is JSON). A value that reaches the engine through your own input parameters (`<operaton:inputParameter>` with a string of more than 4000 characters) is a variable as well; pass it typed, for example `${execution.getVariableTyped('longValue')}`.

**Which endpoints a process may call.** The endpoint URI is an input of the task and may be a JUEL expression over process variables, so a variable that a user or form sets could pick any Camel component on the classpath (`http:` reaches internal hosts, `file:` writes files, `exec:` runs programs). Therefore only these schemes are sent to: `direct`, `direct-vm`, `seda` (routes inside the JVM). Anything else (a URI without a scheme, a `{{placeholder}}`, `file:`, `http:`, `exec:`, `bean:`, ...) fails the task with `IllegalArgumentException: Camel endpoint scheme '...' is not allowed` before an endpoint is created. Call external systems from a `direct:` route that you write. The allowlist is set with `new CamelSender(camelContext, List.of("direct", "seda", "kafka"))` or, in Spring Boot, `operaton.extensions.connector.camel.allowed-schemes`; widen it only for schemes whose URI you control.

**Errors from the route.** An exception that is (or is caused by) a `BpmnError`, or a reply with the header `CamelOperatonBpmErrorCode` (and optionally `CamelOperatonBpmErrorMessage`), raises that BPMN error in the process: a boundary error event with the code handles it, an unhandled one ends the instance. Any other exception is rethrown: the task fails, the transaction rolls back, and an asynchronous task is retried and finally becomes an incident.

### Camel to BPMN: producers

Options are URI parameters; an option that makes no sense for the operation is rejected when the route starts.

| Endpoint | What it does |
|---|---|
| `operaton-bpm:start?processDefinitionKey=order` | starts an instance. Variables: the entries of a `Map` body, or any other body as the variable `copyBodyAsVariable` (default `camelBody`); `copyHeaders=true` and `copyProperties=true` add headers and exchange properties. Business key: header or property `CamelOperatonBpmBusinessKey`. The process key may come from the header `CamelOperatonBpmProcessDefinitionKey`. `tenantId` selects the tenant. The out body is the process instance id, or with `copyVariablesToOutBody` (`*`, a comma separated list or one name) the variables. The exchange properties `CamelOperatonBpmProcessInstanceId`, `CamelOperatonBpmProcessDefinitionId`, `CamelOperatonBpmBusinessKey` are set. |
| `operaton-bpm:message?messageName=payment-received` | correlates a message to a waiting instance (receive task, message catch or boundary event) or, without any target, starts one through a message start event. An exchange that names a target (below) only ever reaches a waiting instance: when none matches it fails, and a message start event of the same name is never used as a fallback (to start through a message start event, send the message without a target; or use `operaton-bpm:start`) (this uses the engine's non-public `MessageCorrelationBuilderImpl#executionsOnly()`, present in 2.0, 2.1 and 2.2; a route refuses to start on an engine without it). Target: header or property `CamelOperatonBpmProcessInstanceId`, `CamelOperatonBpmBusinessKey`, and with `correlationKeyName=orderId` the process variable `orderId` equal to `CamelOperatonBpmCorrelationKey` (type from `CamelOperatonBpmCorrelationKeyType`: `java.lang.String` (default), `Integer`, `Long`, `Short`, `Double`, `Boolean`, `java.math.BigDecimal` or `java.util.UUID`; any other type is rejected). The body becomes message variables as for `start`. Exactly one match is required: none, or several, fail the exchange. |
| `operaton-bpm:signal?signalName=go` | broadcasts a signal event; variables from the body. |
| `operaton-bpm:signal?activityId=wait` | signals the single execution that waits in that activity (a receive task, for example) of the instance given by `CamelOperatonBpmProcessInstanceId` or found by `CamelOperatonBpmBusinessKey` (and `processDefinitionKey`, when set). A missing or ambiguous target fails the exchange. |

### Camel to BPMN: external tasks

```java
from("operaton-bpm:poll-externalTasks?topic=ship-order&retries=2&retryTimeout=5s")
    .process(shipOrder);   // the body is the task's variables as a Map
```

Each poll fetches and locks up to `maxTasksPerPoll` tasks of the topic and sends each to the route, one after the other. The **result of the route answers the task**:

| Route result | Answer to the engine |
|---|---|
| a `Map` body | complete, the entries become process variables (keys must be strings; otherwise the task fails) |
| any other body that is not a `Map` | complete without variables |
| a `String` body | complete without variables: a text reply is **not** an error code. The body `OperatonBpmExternalTaskIgnore` leaves the task untouched. |
| the header `CamelOperatonBpmErrorCode` (optionally `CamelOperatonBpmErrorMessage`) | **BPMN error** with that code, whatever the body is; this is the same header that a reply to `camel.sendTo` uses |
| exception that is (or is caused by) a `BpmnError` | BPMN error with its code and message |
| any other exception | failure: message and stack trace are stored in the task, retries as below; no retries left: an incident |

Exchange contents: body = variables (`Map`); headers `CamelOperatonBpmExternalTaskId`, `CamelOperatonBpmExternalTask` (the `LockedExternalTask`), `CamelOperatonBpmExternalRetriesLeft` (the retries that remain if this attempt fails), `CamelOperatonBpmExternalAttemptsStarted`; properties `CamelOperatonBpmProcessInstanceId`, `CamelOperatonBpmProcessDefinitionId`, `CamelOperatonBpmProcessDefinitionKey`, `CamelOperatonBpmProcessInstancePrio`, and `CamelOperatonBpmBusinessKey` when the instance has one.

**Retries.** `retries=N` (default 0) is the number of retries after the first failure: with 0 the first failure creates the incident, with 2 the task is attempted three times. `retryTimeout` (default `500ms`) is the pause between attempts, `retryTimeouts=5s,30s` sets the pauses of the first retries. `retries` must not be negative (the route fails to start); the counter never goes below 0, so `@SetExternalTaskRetries(retries = -1, relative = true)` on a first failure with `retries=0` creates the incident (the engine refuses negative retries, and the task would loop without one). An exception class annotated `@SetExternalTaskRetries(retries = 0)` sets the counter itself (`relative = true` adds to the current value instead): `retries = 0` makes an incident at once, `retries = 0, relative = true` leaves the counter unchanged.

**Asynchronous answer.** With `async=true` the consumer reports only failures; the task stays locked (for `lockDuration`, so answer in time or extend the lock) until a route sends the answer to `operaton-bpm:async-externalTask` with the header `CamelOperatonBpmExternalTaskId` (or `CamelOperatonBpmExternalTask`); the exchange is read as in the table. `topic` and `workerId` on that endpoint are checked against the task. With `onCompletion=true` the answer is sent when the **whole route** is done, so the endpoint can sit right behind `from(...)` and an exception of any later step fails the task (an exception that an `onException(...).handled(true)` clause swallows counts as success). An answer for a task that is gone (completed, or cancelled by an interrupting boundary event) fails the exchange with `NoSuchExternalTaskException`.

**Variables.** `variablesToFetch=a,b` fetches only those. Variables that hold a **serialized Java object** are not deserialized by default: the task fails with a message that names the variable. `deserializeVariables=true` reads them; set it only when your own processes write the variables (deserializing foreign Java objects is a remote code execution risk). Object variables in **any** serialization format (Java, `application/json`, `application/xml`) fail the task unless `deserializeVariables=true`; Spin `json` / `xml` typed values, primitives and files are not affected.

**Identifiers are not taken from the transport.** The headers and properties above carry names that start with `Camel`. Camel's header filter strategies (HTTP, JMS, Kafka, AMQP, ...) drop headers that start with `Camel` when a message enters or leaves a route, so the sender of an inbound message cannot choose which process to start, which instance to signal or correlate, which external task to answer or which BPMN error to raise by sending a header of that name. Set them in the route (`setHeader`, `setProperty`) from data you trust. Headers that a peer sends under other names (for example `OperatonBpmProcessDefinitionKey`, the names of earlier versions of this port) are ignored.

**Shutdown.** When the route stops during a poll, the tasks that were not started yet are unlocked.

## Configuration

Spring Boot properties `operaton.extensions.connector.camel.*`:

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | `false` switches the starter's beans off (component, `camel`, `camelSend`) |
| `string-variable-limit` | `2000` | the longest text stored as a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start |
| `allowed-schemes` | `direct,direct-vm,seda` | the endpoint URI schemes `camel.sendTo` and `camelSend` may send to (must not be empty) |

Endpoint options of `operaton-bpm:` (URI parameters):

| Option | Default | Used by | Meaning |
|---|---|---|---|
| `processDefinitionKey` | | `start`, `signal` | process to start; filters the signalled instance |
| `copyBodyAsVariable` | `camelBody` | `start`, `message`, `signal` | variable for a body that is not a `Map` |
| `copyHeaders`, `copyProperties` | `false` | `start` | also send headers / exchange properties as variables |
| `copyVariablesToOutBody` | | `start` | `*`, a list or one name: return the variables |
| `tenantId` | | `start`, `message`, `signal` | tenant |
| `messageName` | | `message` | required |
| `correlationKeyName` | | `message` | process variable matched with `CamelOperatonBpmCorrelationKey` |
| `signalName` / `activityId` | | `signal` | exactly one |
| `topic` | | `poll-externalTasks` (required), `async-externalTask` (check) | external task topic |
| `workerId` | the endpoint URI | `poll-externalTasks`, `async-externalTask` | lock owner; set it to a stable, unique name per consumer |
| `lockDuration` | `60s` | `poll-externalTasks` | lock time; must exceed `maxTasksPerPoll` x the longest route run (all tasks of a poll are locked at fetch time and worked one after the other; a task whose lock expired before its route could start is skipped with a warning and fetched again) |
| `maxTasksPerPoll` | `5` | `poll-externalTasks` | at least 1 |
| `variablesToFetch` | all | `poll-externalTasks` | comma separated names |
| `deserializeVariables` | `false` | `poll-externalTasks` | read serialized Java objects (see above) |
| `async` | `false` | `poll-externalTasks` | answer later through `async-externalTask` |
| `onCompletion` | `false` | `async-externalTask` | answer when the whole route is done |
| `retries`, `retryTimeout`, `retryTimeouts` | `0`, `500ms`, none | `poll-externalTasks`, `async-externalTask` | see Retries |
| `delay`, `initialDelay`, `scheduler`, ... | Camel's | `poll-externalTasks` | the scheduled polling options of Camel |

Durations accept `500ms`, `30s`, `5m`, `1h`. The connector holds no credentials and makes no network call of its own: calls to the engine are in-process, and timeouts of the systems a route talks to are options of the Camel component that talks to them (for example `connectTimeout`, `soTimeout`); set them there.

**Logging.** Payloads are never logged. Log lines carry ids, endpoint URIs, counts and exception class names; exception messages reach the engine (task failure and incident messages) and Camel's own error handler log, so keep business data out of exception messages.

## Upgrading from 0.1.x

The public method `ExternalTaskOutcome.apply(ExternalTaskService, Task, Exchange, RetryPolicy, boolean)` (5 arguments) was removed; it is replaced by the 6-argument `apply(..., UnaryOperator<Object> storable)`, where `storable` is `endpoint::storable` of the `OperatonBpmEndpoint` (it converts texts over the string-variable-limit). Code that only uses the `operaton-bpm:` endpoints, `camelSend` and `camel.sendTo` needs no change.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Built and tested against Apache Camel 4.19 (the first Camel line on Spring Boot 4, which the starter and the example use); the component classes use only the stable Camel 4 API (`camel-api`, `camel-support`).

## Example

[`example/`](example/): order fulfilment on Spring Boot and PostgreSQL. Order files in an inbox folder start the process through a Camel route, a service task asks a credit-check route, an approver (`alice`) decides on large orders, and a route working the external task topic `ship-order` writes the shipping label; an order without an address goes to `bob`.

## Development

```bash
cd connectors/camel   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker for the example's IT
./mvnw -B verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests of the connector run Camel routes on an embedded Operaton engine (H2), the example's IT runs on PostgreSQL via Testcontainers.

Sources and attribution:

- The component, the producers, the external task consumer and its answer rules, the retry policy and the send service are **ported from** [camunda-community-hub/camunda-platform-7-camel](https://github.com/camunda-community-hub/camunda-platform-7-camel) (Apache-2.0): packages `org.camunda.bpm.camel` to `io.github.kthoms.operaton.connector.camel`, headers `CamundaBpm...` to `CamelOperatonBpm...`, Camel 2/3 to Camel 4. See [NOTICE](NOTICE) and the headers of the ported files. Written new: `OperatonBpmOperation`, `CamelSendDelegate`, the Spring Boot starter, the example and the tests.
- **Long texts:** every text handed to the engine passes through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`; `origin.yml` names only the Camunda Camel upstream because it holds one upstream per extension).
- Differences from the original: the URI scheme is `operaton-bpm:`; `deserializeVariables` defaults to `false` (the original: `true`); a serialized object that is not deserialized fails the task instead of failing the poll; a reply map with a non-string key fails the task (retries, incident) instead of leaving it locked; the correlation key type is limited to simple value types instead of any class name; payloads are not logged; a `String` reply of a route that answers an external task completes the task (the original raises a BPMN error with the text as code; here a BPMN error comes only from a `BpmnError` exception or the header `CamelOperatonBpmErrorCode`, as for `camel.sendTo`); the headers and properties are named `CamelOperatonBpm...` (the original `CamundaBpm...`) so that Camel's header filters keep a transport peer from setting them, and the process key, instance, correlation key and task id are no longer read from a header of another name; `camel.sendTo` and `camelSend` only send to allowed endpoint schemes (default `direct`, `direct-vm`, `seda`); negative retries are rejected or raised to 0; Blueprint (OSGi) and CDI modules were not ported (Operaton targets Spring Boot and plain engines); the `onCompletion` option of `async-externalTask` is ported (via Camel's `Synchronization`).
- Camel 4 only (Camel 2/3 are end of life).

Known limitations: one `ProcessEngine` per component; `signal` by activity requires exactly one execution in the activity; the consumer works the tasks of one poll sequentially, scale with more consumers (distinct `workerId`s) or a larger `maxTasksPerPoll` with `lockDuration` to match.

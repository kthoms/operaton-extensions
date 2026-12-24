# Amazon EventBridge connector

Puts events on Amazon EventBridge buses from BPMN after the engine transaction commits and schedules one-off EventBridge Scheduler invocations.

## When to use

- A process must **announce a fact on an EventBridge event bus** (an order shipped, a claim approved), and the event must only exist if the process state it announces was committed. Rules on the bus fan it out to SQS, SNS, Lambda, API destinations or another account.
- A process must **schedule one single call in the future** (a delivery check in three days, a reminder at a given instant) with EventBridge Scheduler instead of holding a timer in the engine.

**Read this before you keep the default.** `deliveryMode` defaults to `AFTER_COMMIT` and `delivery.failure-mode` to `LOG`. With that pair a failed send **loses the event**: the process instance has committed and moved on, nothing retries, no incident or BPMN error is raised, and the only trace is one `ERROR` log line (`... was NOT delivered after the engine transaction committed`, with the bus, source and detail type and the AWS error code, never the detail; the event has no id yet because AWS never accepted it). Alert on that log line, or plug in a `DeliveryFailureHandler` (a metric, an outbox table). Choose by what a lost event costs:

| You need | Use |
|---|---|
| a fact that may be dropped on an AWS outage, with no load on the engine transaction | the default: `AFTER_COMMIT` and `LOG` |
| the same, and the committing caller must learn when the delivery could not even be queued (queue full, sender closed) | `delivery.failure-mode: THROW` (throws to the caller of the committed command; a send that fails later on a sender thread is still only logged) |
| an event that must not be lost: the step fails, is retried as a job and becomes an incident | `deliveryMode: IMMEDIATE` on an `asyncBefore` task (duplicates on a retried job are possible, see below), or an outbox with a `DeliveryFailureHandler` |

Not for: exactly-once end to end (delivery is at-least-once, see below; use a transactional outbox when a lost event is not acceptable), events from AWS to the engine (use the SQS connector with a rule that targets a queue), recurring schedules (`rate` and `cron` expressions are not offered: only `at(...)`), flexible time windows, schedules in the EventBridge Scheduler console style with retry policies or dead-letter queues, and Camunda 8 connectors (this is a fresh implementation for Operaton).

### Delivery semantics

| Operation | Guarantee |
|---|---|
| `put-events`, `AFTER_COMMIT` (default) | Queued by a transaction listener on `COMMITTED` and sent by the connector's own sender threads: nothing is sent when the transaction rolls back, and the committing thread (a job executor thread, a REST request) returns at once. It never waits for AWS and never holds the engine's database connection while AWS is unreachable. The events are validated (counts, sizes, ARNs, JSON) while the task runs, so a bad event fails the task and rolls back. The commit and the send are not atomic: if the JVM dies in between, or AWS stays unreachable, the events are lost. The sender queue is bounded (`delivery.after-commit.threads`, `delivery.after-commit.queue-capacity`): a call that does not fit is reported at once. A failed send, **including an entry that PutEvents rejected**, is logged at ERROR (bus, source and detail type, number of events, error codes, never the detail) and passed to the `DeliveryFailureHandler`; with `delivery.failure-mode: THROW` a call that cannot be queued (queue full or sender closed) is also thrown to the caller of the engine command, although the process state is already committed. All deliveries of a transaction share one `COMMITTED` listener and are sent in order; with the default of one sender thread they reach AWS in commit order, with more threads their order is not defined. On shutdown the sender threads finish queued sends for `delivery.after-commit.shutdown-timeout` (10 s); what is unsent after that is logged at ERROR and passed to the failure handler. **On a plain engine, call `plugin.close()` after closing the engine**: the sender threads are daemons, so a JVM that exits without it loses the queued events without a log line. With Spring the starter closes the registry after the engine. The event ids are not known yet, so there is no result. |
| `put-events`, `IMMEDIATE` | Sent synchronously inside the task, so the event ids and the failed entries are available. A rollback does not recall an event. **A retried job puts the events again**: EventBridge has no idempotency key for `PutEvents`, so a job that fails after the call (a later step in the same transaction, a failed commit) sends the events a second time. Make the receivers idempotent, with the event `id` they get or an id in the detail. |
| `schedule`, `IMMEDIATE` and `AFTER_COMMIT` | `CreateSchedule` with a `ClientToken` computed from the name, group, time, target, role, input, description and `actionAfterCompletion`: on AWS a retry with the same token returns the same schedule instead of an error, so a retried job does not create it twice. A second call with the same name but different values fails with `ConflictException`, never silently replaced. The ARN is returned for `IMMEDIATE` only. **LocalStack does not implement the idempotency of the token** and answers `ConflictException` also for an identical retry, which is what the tests and the example see. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-eventbridge</groupId>
  <artifactId>aws-eventbridge-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

`VERSION` is the latest release of this extension (see the [catalog](../../README.md) or Maven Central). Register the plugin with the connect plugin, then close it after the engine:

```java
AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
plugin.setRegion("eu-central-1");        // credentials: the AWS default provider chain
plugin.setDefaultEventBus("orders");     // the bus of a call that names none
configuration.setProcessEnginePlugins(new ArrayList<>(List.of(new ConnectProcessEnginePlugin(), plugin)));
// ... after the engine is closed: plugin.close();
```

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-eventbridge</groupId>
  <artifactId>aws-eventbridge-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

and configure `operaton.extensions.connector.aws-eventbridge.*` (see [Configuration](#configuration); `enabled: false` switches the integration off). The starter brings `operaton-engine-plugin-connect`, which the Operaton starter registers, so the connectors work in BPMN without further setup. It also registers the delegate beans `eventbridgePutEvents` and `eventbridgeSchedule`.

**Shared engine.** Put `aws-eventbridge-connector` and its dependencies (AWS SDK `eventbridge`, `scheduler`, `apache-client` and what they bring) into the shared `lib/` and add the plugin to `bpm-platform.xml`. `bpm-platform.xml` can set only text, number and boolean properties (the setters of the table below, durations as `...Millis`), so **keep secrets out of it**: subclass the plugin, give the subclass the credentials provider, and register the subclass.

```java
public class PartnerEventbridgePlugin extends AwsEventbridgePlugin {
    public PartnerEventbridgePlugin() {
        // the secret comes from the environment of the application server, never from bpm-platform.xml
        setCredentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                System.getenv("EVENTBRIDGE_ACCESS_KEY"), System.getenv("EVENTBRIDGE_SECRET_KEY"))));
    }
}
```

```xml
<plugin>
  <class>com.example.PartnerEventbridgePlugin</class>
  <properties>
    <property name="region">eu-central-1</property>
    <property name="defaultEventBus">orders</property>
  </properties>
</plugin>
```

A role that the server runs as (an instance profile, IRSA) needs no subclass: leave out the credentials and the default provider chain finds them. The connectors find their settings through the plugin of the engine that runs the task, so several engines in one JVM work. The shared-engine registration by class name is tested in `SharedEnginePluginTest`.

## Usage

### Put events: connector `eventbridge-put-events`

```xml
<serviceTask id="announce" name="Publish OrderShipped event">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="eventBus">orders</operaton:inputParameter>
        <operaton:inputParameter name="source">com.example.shipping</operaton:inputParameter>
        <operaton:inputParameter name="detailType">OrderShipped</operaton:inputParameter>
        <operaton:inputParameter name="detail">
          <operaton:map>
            <operaton:entry key="orderId">${orderId}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>eventbridge-put-events</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Meaning |
|---|---|
| `eventBus` | event bus name or ARN; default: the configured `default-event-bus`, else the account's default bus. Per event inside `events` too |
| `source` | required: the event source, for example `com.example.shipping` (not `aws.` prefixed: reserved by AWS) |
| `detailType` | required: the detail type |
| `detail` | required: a JSON object as text, a map, or a Spin JSON value. Anything that is not exactly one JSON object is refused before the call |
| `resources` | list of ARNs (up to `max-resources`) |
| `time` | the event time: an `Instant`, a `Date` or an ISO-8601 text with an offset; default: now, set by AWS |
| `traceHeader` | an X-Ray trace header |
| `events` | a list of maps with the parameters above (`eventBus`, `source`, `detailType`, `detail`, `resources`, `time`, `traceHeader`), up to `max-entries` (10): one `PutEvents` call. Cannot be combined with the single-event parameters |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |
| `entryFailure` | `IMMEDIATE` only: `FAIL` (default) or `REPORT`, see below |

Unknown parameters fail the connector call, and so does a parameter that looks like a credential or an endpoint (see [Security](#security)).

Output parameters of the connector: `deliveryMode`, `events` (the number of events), and for `IMMEDIATE`: `failedEntryCount`, `eventIds` (a list with one id per event, `null` for an event that failed) and `failedEntries` (a list of maps with `index`, `errorCode`; the error message of AWS is left out).

### Schedule a one-off call: connector `eventbridge-schedule`

```xml
<operaton:connector>
  <operaton:inputOutput>
    <operaton:inputParameter name="name">delivery-check-${orderId}</operaton:inputParameter>
    <operaton:inputParameter name="at">${checkAt}</operaton:inputParameter>
    <operaton:inputParameter name="targetArn">arn:aws:sqs:eu-central-1:123456789012:delivery-checks</operaton:inputParameter>
    <operaton:inputParameter name="roleArn">arn:aws:iam::123456789012:role/scheduler-delivery-checks</operaton:inputParameter>
    <operaton:inputParameter name="input">
      <operaton:map><operaton:entry key="orderId">${orderId}</operaton:entry></operaton:map>
    </operaton:inputParameter>
    <operaton:outputParameter name="deliveryCheckArn">${scheduleArn}</operaton:outputParameter>
  </operaton:inputOutput>
  <operaton:connectorId>eventbridge-schedule</operaton:connectorId>
</operaton:connector>
```

| Parameter | Meaning |
|---|---|
| `name` | required: 1 to 64 letters, digits, `.`, `-`, `_`; unique per group |
| `group` | schedule group; default: the `default` group |
| `at` | required: when to invoke, an `Instant`, a `Date` or an ISO-8601 text with an offset; sent as `at(yyyy-MM-ddTHH:mm:ss)` in UTC, to the second, with no flexible time window |
| `targetArn`, `roleArn` | required: the target (a queue, a topic, a Lambda function, an event bus, ...) and the role Scheduler assumes to invoke it |
| `input` | the payload sent to the target: a JSON text, a map or a Spin value, up to `max-schedule-input-bytes` |
| `description` | up to 512 characters |
| `actionAfterCompletion` | `DELETE` (default: the schedule removes itself after it ran) or `NONE` |
| `deliveryMode` | `AFTER_COMMIT` (default) or `IMMEDIATE` |

A schedule time in the past is not checked by the connector: the Scheduler refuses it (`ValidationException`), which is a failed call with that code. Where the time comes from a calculation, make sure it is in the future. Output parameters: `deliveryMode` and, for `IMMEDIATE`, `scheduleArn`. A schedule is not cancelled when the process ends or fails; to delete one, call `DeleteSchedule` with the AWS SDK.

### Delegates

Make the task asynchronous (`operaton:asyncBefore="true"`) for `IMMEDIATE`: only then is a failed call a job that is retried and ends in an incident; a synchronous task rolls back the caller's transaction instead. `operaton:delegateExpression="${eventbridgePutEvents}"` and `${eventbridgeSchedule}` (Spring beans from the starter; expression beans the plugin registers on plain engines, `registerDelegateBeans`), or `operaton:class` with `PutEventsDelegate` / `ScheduleDelegate` in `io.github.kthoms.operaton.connector.awseventbridge.delegate`. The parameters are the same, given as input parameters of the service task. For `IMMEDIATE` the delegates set the process variables `<prefix>EventIds` (a JSON array as text), `<prefix>FailedEntryCount` and `<prefix>FailedEntries` (put events) or `<prefix>ScheduleArn` (schedule); the prefix is the parameter `resultPrefix`, default `eventbridge`.

### Failures: incidents, retries, no BPMN errors

The connector throws no `BpmnError` and defines no error code: a failed call is a failed job, which the job executor retries (three times by default, or the `failedJobRetryTimeCycle` of the task) and which then becomes an incident. Make the task asynchronous (`asyncBefore`) to have it run as a job. Every message names the operation, the reason and, for AWS errors, the HTTP status, the error code and the request id; it never contains a parameter value, the detail, a credential or the text AWS sends back. The error codes to look for in an incident:

| Where | Cause | Handling |
|---|---|---|
| a message starting with the parameter or the limit | the input is invalid (missing, wrong type, over a limit, not an ARN, not JSON) | fails before any call, rolls back; fix the process or the data |
| `PutEvents failed: AWS answered HTTP 4xx` with `ResourceNotFoundException`, `AccessDeniedException`, `ValidationException` | the bus does not exist, the credentials lack `events:PutEvents`, the request is invalid | the incident stays until it is fixed; retries do not help |
| `HTTP 5xx` or `ThrottlingException` for the whole call | AWS or the network | retried by the job; the SDK also retries within `api-call-timeout` |
| `N of M entries were not accepted` with `entry i: Code` | the call succeeded, single entries were rejected (AWS answers HTTP 200 with `FailedEntryCount`) | see below |
| `CreateSchedule failed: a schedule of this name exists already` (`ConflictException`) | same name, other values (on LocalStack also the same values) | choose a unique name |
| `no usable answer from AWS` | timeout, connection error, an answer over `max-response-bytes` or one that cannot be read | retried by the job |

**Per-entry failures.** `PutEvents` answers HTTP 200 even when it rejected some entries, so the connector reads `FailedEntryCount` and the entries. Entries with a retryable code (`InternalFailure`, `ThrottlingException`) are sent again, and only those, up to `max-entry-attempts` (3) times with a doubling wait from `entry-retry-backoff` (200 ms), never beyond `max-call-duration`: another attempt starts only when its wait plus a full `api-call-timeout` still fit into the time left, so the call, which holds the engine transaction and its database connection with `IMMEDIATE` (the waits happen inside that transaction too), cannot last longer than `max-call-duration`. An entry with any other code (`MalformedDetail`, `AccessDeniedException`, ...) is not retried. With `IMMEDIATE`, what is still rejected after that **fails the call** (`entryFailure: FAIL`), naming the indexes and codes and stating how many events were accepted, because a retry of the job puts those again; or, with `entryFailure: REPORT`, completes the task with `failedEntryCount` and `failedEntries` set so that the process can decide (a gateway on `failedEntryCount`). With `AFTER_COMMIT` the failure goes to the log and the failure handler (`entryFailure` is refused there: nobody is left to read it).

**Unreadable confirmation (ERR-9).** When AWS confirmed the events (`FailedEntryCount` 0) but the answer cannot be read as one id per event, or the ids are not plain identifiers, or the process variable cannot be stored, the step still completes: the events exist, and a failing step would make every retry send them again. A WARN is logged and the result variables (`eventIds`, `<prefix>EventIds`, `scheduleArn`, `<prefix>ScheduleArn`) stay unset. An answer that does not list one result per event and does not confirm them (`FailedEntryCount` absent or above 0) fails the call, because it is unknown which events were accepted; with `IMMEDIATE` a retry of the job puts all of them again, so events AWS did accept may exist twice (the message says so). Make the receivers idempotent.

### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle, 4000 on the other databases. The results this connector writes (the id list of a put of up to 10 events is about 1,100 characters, an ARN up to 512) pass through `string-variable-limit` (default 2000, 1 to 4000): a longer text is stored as an object value in the JSON data format, which reads back as the same `String`. That needs Spin JSON in the engine; without it an `IMMEDIATE` call whose result might exceed the limit is **refused before the call** (a sent event cannot be recalled, and a failure to store its id would make every job retry send it again). On a database other than Oracle you may raise the limit to 4000. Connectors cannot convert: an output mapping such as `${scheduleArn}` unwraps to a plain `String`.

### Security

- Credentials and the endpoint come from the plugin or the Spring properties only. These names are refused, compared without case and without `_`, `-`, `.`: `token`, `accessToken`, `password`, `secret`, `url`, `endpoint`, `baseUrl`, `apiKey`, `accessKey`, `accessKeyId`, `secretKey`, `secretAccessKey`, `sessionToken`, `credentials`, `credentialsProvider`, `profile`, `authorization`. The **connector** refuses an input parameter with such a name. The **delegate** reads only its own parameters from the local variables of its task and leaves the others alone, except that it refuses a local variable with one of these names, **even one the model set for another purpose** (convention `CFG-12`: those names are configuration, never call input), so a process variable called `url` or `profile` in the same scope fails the step: map it to another name. The message names the variable and never the value, so an expression cannot smuggle a secret or redirect the call.
- **Least privilege.** The engine's AWS principal needs `events:PutEvents` on the buses it writes to (a resource ARN, not `*`) and, for schedules, `scheduler:CreateSchedule` on the schedule groups it uses (`arn:aws:scheduler:REGION:ACCOUNT:schedule/GROUP/*`) and `iam:PassRole` on the **named** scheduler role(s) only, with the condition `iam:PassedToService = scheduler.amazonaws.com`. `iam:PassRole` on `*` lets whoever can set `roleArn` (a process author, a start form variable mapped into the parameter) make the schedule run with any role the principal may pass: a confused-deputy hole. The same holds for `targetArn`: the schedule invokes whatever the role may invoke.
- **Allowlists** make the same limits visible in the engine: `allowed-target-arn-patterns` (the schedule target must match one pattern, `*` is the wildcard), `allowed-role-arns` (exact role ARNs) and `allowed-event-buses` (exact bus names or ARNs a call may name; the `default-event-bus` is exempt). When a list is set, a call outside it fails before anything is sent (and rolls the transaction back) with a message that names the setting and never echoes the value. Empty lists (the default) allow every valid value. They back the IAM policy up, they do not replace it. A call's `eventBus` is checked for the shape of a bus name or ARN like the configured default, with or without a list.
- A Java object given as `detail` or `input` is serialized to JSON with **all its public getters**, including fields such as a password of a domain object. Map exactly the values to send (an `operaton:map`, a JSON text or a Spin value) instead of passing an object.
- An endpoint with user info (`https://user:pw@host`) is refused and never echoed; plain `http://` is accepted for loopback hosts only unless `allow-insecure-http` is set (WARN at startup).
- Every network call has explicit timeouts, the number of connections, retries and answer size are bounded.
- `toString()` of the configuration and of the Spring properties leaves the secrets out; nothing secret is logged.
- Detail and input text never appear in a message, in the log or in a BPMN variable other than the ones you map yourself.

## Configuration

Spring Boot properties `operaton.extensions.connector.aws-eventbridge.*` (the plugin's setters have the same names in camel case, durations with the suffix `Millis`, and the nested `delivery.*` properties are `setDeliveryFailureMode`, `setAfterCommitThreads`, `setAfterCommitQueueCapacity` and `setAfterCommitShutdownTimeoutMillis`, see `AwsEventbridgePlugin`). An invalid value stops the engine at startup and the message names the setting.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switches the starter off |
| `endpoint` | AWS | endpoint override for EventBridge and Scheduler (LocalStack, a VPC endpoint) |
| `allow-insecure-http` | `false` | allows an `http://` endpoint for a host that is not a loopback address, and logs a warning; without it plain http is accepted for `localhost`, `127.x.x.x` and `::1` only |
| `region` | `us-east-1` with an endpoint, else the AWS region chain | |
| `access-key`, `secret-key`, `session-token` | | static credentials (`access-key` and `secret-key` together, `session-token` needs both); never accepted per call, never logged |
| `profile` | | profile of the shared AWS credentials file; exclusive with `access-key`; with neither: the default provider chain. Plain engines can also set a `credentialsProvider` object (exclusive with both) |
| `connect-timeout` | `5s` | |
| `request-timeout` | `10s` | one HTTP attempt: connection, request and response read |
| `api-call-timeout` | `30s` | one SDK call with its internal retries; at least `request-timeout` |
| `max-call-duration` | `60s` | the whole put with its entry retries; at least `api-call-timeout` |
| `max-connections` | `50` | HTTP pool size, 1 to 10,000, shared by EventBridge and Scheduler |
| `default-event-bus` | | bus name or ARN of a call that names none; without it the account's default bus |
| `max-entries` | `10` | events per call, 1 to 10 (the service limit) |
| `max-request-bytes` | `262144` | bytes of one call, counted as AWS counts them, 1 to 262,144 |
| `max-resources` | `10` | resources per event, 0 to 100 |
| `max-detail-depth` | `64` | nesting of a detail, 1 to 1000 |
| `max-schedule-input-bytes` | `8192` | bytes of a schedule input, 1 to 262,144 |
| `max-response-bytes` | `1048576` | bytes read from one AWS answer, 1 to 16,777,216 |
| `max-entry-attempts` | `3` | attempts for entries that failed with a retryable code, 1 to 10 |
| `entry-retry-backoff` | `200ms` | first wait before an entry retry, doubling, at most 30 s |
| `string-variable-limit` | `2000` | longest text stored as a string variable, 1 to 4000, see [Long texts](#long-texts-and-the-string-variable-limit) |
| `delivery.failure-mode` | `LOG` | `LOG` or `THROW`: a failed after-commit send **loses the event** and is logged at ERROR in both (see [When to use](#when-to-use)); for a call that cannot be queued (queue full, sender closed) `THROW` also throws to the caller of the committed command |
| `allowed-target-arn-patterns` | empty | schedule `targetArn` must match one of these ARN patterns (`*` is the wildcard); empty: any ARN. A list, or comma separated on the plugin and in `bpm-platform.xml` |
| `allowed-role-arns` | empty | schedule `roleArn` must be one of these exact ARNs; empty: any ARN |
| `allowed-event-buses` | empty | the `eventBus` of a call must be one of these exact names or ARNs; empty: any valid bus. The `default-event-bus` is exempt |
| `delivery.after-commit.threads` | `1` | sender threads, 1 to 256; the default keeps commit order, above 1 the order is not defined |
| `delivery.after-commit.queue-capacity` | `1000` | calls that may wait for a free thread, 1 to 1,000,000 |
| `delivery.after-commit.shutdown-timeout` | `10s` | wait for queued and running sends on close, at most 5 minutes; the rest is reported to the failure handler |

On the plugin the three lists are comma separated text (`setAllowedTargetArnPatterns("arn:aws:sqs:eu-central-1:123456789012:delivery-*")`). Plugin-only: `setCredentialsProvider`, `setDeliveryFailureHandler(DeliveryFailureHandler)` (a handler that writes an outbox and replays what was not sent), `setRegisterDelegateBeans`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`): the CI matrix has one entry per declared minor, built with the pin of `compatibility/operaton-<minor>` (the latest patch of that minor). A pull request into `main` builds every declared minor for a new extension, and the newest minor plus any minor it adds or re-pins for a change; pushes to `main` and `release` build every one.

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The starter is built against the Spring Boot version of the parent POM. AWS SDK for Java v2 2.60 (EventBridge and Scheduler), tested against LocalStack 3.8.

## Example

[`example/`](example/): an order shipment on Spring Boot, PostgreSQL and LocalStack. Starting a shipment schedules a delivery check three days ahead and, after the commit, puts an `OrderShipped` event on the bus `orders`, where a rule routes it to a queue; a second shipment of the same order fails the schedule step and ends in an incident.

## Development

```bash
cd connectors/aws-eventbridge   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                   # needs Docker
./mvnw -B -pl aws-eventbridge-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

**Tested against.** The put, the routing of events through a rule to an SQS queue, the schedule and its after-commit behaviour run against a real LocalStack 3.8 (`localstack/localstack:3.8`, services `events`, `scheduler`, `sqs`) through Testcontainers, with the AWS SDK client and an embedded engine on H2. LocalStack accepts every entry of `PutEvents` (a malformed detail, a bus that does not exist), so the per-entry failures, the retry and the error mappings run against a local server that speaks the real `PutEvents` wire protocol (AWS JSON 1.1, `StubEventbridge`) with the same SDK client; the timeout tests use a socket that accepts and never answers. The example's integration test runs the shipment process against PostgreSQL and LocalStack with the init script that `compose.yaml` mounts. Not verified against real AWS (no live service is called with credentials): the behaviour of `ClientToken` idempotency, IAM errors and service quotas rests on the AWS documentation ([PutEvents](https://docs.aws.amazon.com/eventbridge/latest/APIReference/API_PutEvents.html), [CreateSchedule](https://docs.aws.amazon.com/scheduler/latest/APIReference/API_CreateSchedule.html)); mitigation: the failure paths fail loudly and carry the AWS error code, so a deviation shows up as an incident with a code.

Design decisions and best guesses:

- Fresh implementation on the AWS SDK for Java v2 (Apache-2.0) with the Apache HTTP client; the async client (`netty-nio-client`) is excluded. The only ported code is the long-text conversion (`internal/LongText.java`, ported from CIB seven's `AgentResponseImpl` through the AWS SQS and SNS connector of this repository, Apache-2.0, see `NOTICE`), the one place every text that becomes a String variable passes through. The Connect SPI registration and the after-commit sender (`AfterCommitBatch`, `AfterCommitDispatcher`, `DeliveryFailureHandler`) are copies of the AWS SQS and SNS connector's own code with the names changed, because extensions share nothing.
- **One connection.** The plugin has one set of AWS settings; the event bus per call is the way to address several targets. A second account or region needs a second engine or a cross-account bus. Named connections like the SQS connector's can be added when needed.
- **Failed entries are retried inside the connector**, only for the two codes AWS documents as transient (`InternalFailure`, `ThrottlingException`), bounded in attempts and time. Everything else is the caller's decision, hence `entryFailure: REPORT`.
- **No BPMN errors**: an AWS failure is infrastructure, not a business outcome, so it is an incident after retries. A process that wants a business path uses `entryFailure: REPORT` and reads `failedEntryCount`.
- The schedule `ClientToken` is derived from all parameters (SHA-256, Base64url) so that a job retry is idempotent on AWS and a changed parameter with the same name is a conflict.
- Source, detail type and bus appear in the ERROR log line of a failed after-commit send (they are routing identifiers, needed to find the process); the detail, the input, the resources and the time never do.
- Result of `put-events` for `AFTER_COMMIT` is empty by design: the id does not exist yet.
- The connectors are stateless singletons and find the settings through the plugin of the engine that runs the task, not through a JVM-wide registry. The plugin uses `org.operaton.bpm.engine.impl` types (`Context`, `CommandContext`, `TransactionState`, `CommandContextListener`, `ProcessEngineConfigurationImpl`, `CompositeProcessEnginePlugin`) for the after-commit listener and for finding the plugin of the running engine, as the other connectors of this repository do; they exist in 2.0, 2.1 and 2.2 and are exercised by the build of each.
- JSON handling uses the `jackson-databind` that the engine brings, not declared or pinned: the engine's FEEL module refuses a databind of another minor line than its own, which differs between Operaton 2.0, 2.1 and 2.2.
- Known limitations and their mitigation: no outbox (an after-commit event can be lost when the JVM dies between the commit and the send; mitigation: `IMMEDIATE` for events that must not be lost, a `DeliveryFailureHandler` that writes an outbox, idempotent receivers); no `rate` or `cron` schedules; no deletion of schedules; no trace context propagation beyond the `traceHeader` parameter; IMMEDIATE puts are not idempotent when a job is retried after the call (see Delivery semantics).

### Internal API

The production code (`src/main`) uses these types of the Operaton engine that are not public API. All of them exist in 2.0, 2.1 and 2.2 and are exercised by the engine tests of each declared minor. The whitelist rule for internal API applies to plugins only; for a connector the types are listed here and their use is documented.

| Type | Used for | Public alternative considered |
|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `AwsEventbridgePlugin` | none: mandated by `CODE-6` |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the plugin interface, to find the plugin among the engine's plugins | none: an engine plugin is defined by it |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | `preInit` parameter; registers the delegate beans (`getBeans`, `setBeans`); finds the running engine's plugins; reads the variable serializers for long texts (`internal/LongText.java`) | none: the public `ProcessEngineConfiguration` has no plugin list, bean map or serializer registry |
| `org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin` | finding the plugin inside the composite plugin that Spring Boot wraps plugins in (`getPlugins()`) | none |
| `org.operaton.bpm.engine.impl.context.Context` | the engine configuration and the current `CommandContext` of the running command, in the connector (`AwsEventbridgeRegistry.current()`), the delegates and the after-commit registration | none: a connector's `execute` receives only the `ConnectorRequest`, a `JavaDelegate` only the `DelegateExecution` |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | `getTransactionContext().addTransactionListener(...)` and `registerCommandContextListener(...)`: the listeners that send after the commit and settle the deliveries of a transaction (`outbound/EventSender`, `outbound/AfterCommitBatch`) | none: the public API has no transaction listener |
| `org.operaton.bpm.engine.impl.interceptor.CommandContextListener` | the listener that is the last word on a batch of deliveries when the command closes or fails (`outbound/AfterCommitBatch`) | none |
| `org.operaton.bpm.engine.impl.cfg.TransactionState` | the states `COMMITTING`, `COMMITTED`, `ROLLED_BACK` the listeners are registered for (`outbound/AfterCommitBatch`) | none |

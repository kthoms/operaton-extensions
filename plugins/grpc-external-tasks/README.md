# gRPC External Tasks Plugin

Serves Operaton external tasks over gRPC, with long polling, typed variables, TLS and engine authorization.

## When to use

External task workers normally talk to the engine's REST API. This plugin adds a gRPC server to the engine for workers that prefer gRPC: a typed contract ([`operaton_external_task.proto`](grpc-external-tasks-plugin/src/main/proto/operaton_external_task.proto)) from which clients in any gRPC language are generated, HTTP/2 multiplexing, and a fetch stream that the server answers as soon as a task exists. A small Java client is included.

- The calls are the external task API: fetch-and-lock (long polling, several tasks per request), complete, unlock, handle failure, handle BPMN error, extend lock, and the content of binary variables. Variables are typed (`String`, `Long`, `Json`, `Object`, `File`, ...).
- A waiting fetch request is held in the server's memory. It holds **no engine database connection and no thread** while it waits.
- Every call runs as an engine user, so the engine's authorization and tenant checks apply to workers.

Do not use it when REST is enough (the engine's REST API and the clients in `clients/` need nothing installed in the engine), or when workers must not reach the engine's network at all (the gRPC server lives in the engine's JVM and opens a port).

Limits, stated plainly:

- **Cluster.** The wake-up signal for new tasks is the engine's in-JVM signal (the same the REST long polling uses). A task created on another node is found when the poll interval is over (`poll-interval-millis`, default 5 s); workers connected to the node that creates it get it at once.
- **Delivery.** A task is locked when it is fetched: at least once, as with REST. When a stream breaks after the lock and before the delivery, the server unlocks the task; when that unlock fails, the lock expires. A worker that dies after a fetch leaves the lock to expire. A result that cannot be reported (the `Complete` or `HandleFailure` call fails, for example because the lock was lost or the value cannot be sent) is logged by the Java client and not retried: the task stays locked until its lock expires and then runs again, so handlers must tolerate a second execution.
- **Not supported:** `deserialize_values` (values are always sent serialized; the request is refused), OBJECT variables in Java serialization (never accepted), a failure with variables, `processInstanceVariableEquals` filters.
- **Not compatible** with the wire format of camunda-platform-7-grpc-external-task: the package, service and messages are renamed, and a fetch answers with a list of tasks (see [Development](#development)).
- Process data that an engine or library exception quotes (a JSON parser quotes the text it read) can appear in the **engine's own** logs; the plugin's messages, statuses and logs never contain variable values.

## Installation

**Plain engine.** Maven coordinates:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.grpc-external-tasks</groupId>
  <artifactId>grpc-external-tasks-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin in the engine configuration (Operaton stays `provided`; the plugin brings gRPC with a shaded Netty, so the host's own Netty can have any version):

```java
GrpcExternalTasksPlugin plugin = new GrpcExternalTasksPlugin();
plugin.setPort(9090);
plugin.setBearerTokens(Map.of("worker", "a-long-random-token-of-at-least-16-chars"));
configuration.setAuthorizationEnabled(true);
configuration.getProcessEnginePlugins().add(plugin);
```

The server starts when the engine has been built and stops when it is closed (a plain engine closes the plugin through an interceptor; `plugin.close()` is idempotent; a closed plugin cannot be started again, `start()` throws `IllegalStateException`).

**Spring Boot.** The starter registers the plugin from properties and from your `GrpcAuthenticator` beans:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.grpc-external-tasks</groupId>
  <artifactId>grpc-external-tasks-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

```yaml
operaton.bpm.authorization.enabled: true
operaton.extensions.plugin.grpc-external-tasks:
  port: 9090
  bearer-tokens:
    worker: a-long-random-token-of-at-least-16-chars
```

**Shared engine / distribution.** Put the plugin jar and its dependencies (`grpc-*`, `protobuf-java`) into the container's `lib/` and register `GrpcExternalTasksPlugin` in `bpm-platform.xml` `<plugin>`. Only the scalar properties (String, int, long, boolean: the engine's `PropertyHelper` converts nothing else) can be set there; the bearer tokens, authenticators and allowed object types need Java or Spring XML configuration.

**Worker.** A Java worker depends on the same artifact (the engine is `provided`, a worker needs no engine classes) or on generated code from the `.proto` file in another language.

## Usage

### Security model (read this first)

Every call is authenticated and every engine call of it runs as that user (`IdentityService.setAuthentication` with the user's groups and tenants, cleared after the call), so the **engine's authorization and tenant checks decide what a worker may fetch and complete**. The plugin refuses to start when

| Condition | Opt-in |
|---|---|
| no way to authenticate callers is configured | `allow-anonymous` (anonymous calls run without authorization checks: full access) |
| the engine has authorization disabled | `allow-without-authorization` |
| it would listen in plaintext on a non-loopback address | `allow-insecure-transport` (TLS ends in front of the server) |
| a limit is invalid, a token is shorter than 16 characters or shared by two users, TLS settings are inconsistent | none |

Authenticators, asked in this order: your own `GrpcAuthenticator`s; the bearer token (`authorization: Bearer <token>`, compared as SHA-256 digests in constant time, never logged); the client certificate (`client-certificate-authentication`: the engine user whose id is the CN of the verified certificate). Credentials that are present but wrong fail the call with UNAUTHENTICATED; they never fall through to anonymous access.

The user needs, on the process definitions of its tasks, the permissions `READ`, `READ_INSTANCE` and `UPDATE_INSTANCE` (the [example](example/src/main/java/io/github/kthoms/operaton/plugin/grpcexternaltasks/example/WorkerSeed.java) grants exactly these and its tests run with them). A user without permission does not see the tasks: its fetch requests keep waiting; a call on a task it cannot touch fails with PERMISSION_DENIED. The engine's tenant check applies as for REST.

### Calls

| RPC | What it does |
|---|---|
| `FetchAndLock` (bidirectional stream) | Each request message asks for up to `max_tasks` tasks of one or more topics (filters: business key, process definition id/key/version tag, tenants, variables, local variables, priority). The server answers it with exactly one `FetchAndLockResponse` holding the locked tasks as soon as there is at least one; then the request is done. Send the next request when the worker has capacity. When the client half-closes, the server completes the stream after the last waiting request was answered |
| `Complete` | completes a task, with process and local variables |
| `Unlock` | unlocks a task. Like the engine's `ExternalTaskService.unlock(String)` and the REST API, it takes no worker id: any user with `UPDATE_INSTANCE` on the task's process can unlock any worker's lock |
| `HandleFailure` | reports a failure; `retries` 0 creates an incident; `retry_timeout` in milliseconds |
| `HandleBpmnError` | throws a BPMN error with an error code and variables |
| `ExtendLock` | extends the lock |
| `GetBinaryVariable` | content of a local bytes or file variable of an execution, at most `max-binary-variable-bytes` |

Errors are gRPC statuses chosen by exception **type**, with a fixed description: INVALID_ARGUMENT (the request names the field), NOT_FOUND (no such task, execution or variable), FAILED_PRECONDITION (for example the task is not locked by this worker), PERMISSION_DENIED (engine authorization), ABORTED (concurrent modification: retry), RESOURCE_EXHAUSTED (a limit; the server-wide limit of waiting requests, `max-pending-requests`, is the one that clears by itself and carries the trailer `operaton-retry-later: later`, every other RESOURCE_EXHAUSTED is a limit of the request itself), UNAUTHENTICATED, UNAVAILABLE (the server shuts down), INTERNAL (an unexpected engine failure; see the server log).

A task whose variables cannot be represented on the wire gets an incident at once (`retries` 0, a message that names the variable and the Java class) instead of being locked again and again.

### Variables

A `TypedValue` has the Operaton type name as the REST API spells it, a value (`Int32Value`, `Int64Value`, `DoubleValue`, `FloatValue`, `BoolValue`, `StringValue`, `BytesValue` in a `google.protobuf.Any`) and value info. `Date` is the string `yyyy-MM-dd'T'HH:mm:ss.SSSZ` in UTC, `Json`, `Xml` and `Object` carry the serialized string, a `File` is sent without content (ask with `GetBinaryVariable`) and set with bytes or Base64. Inbound, numbers are converted only when they fit (a `Short` of 40000 is refused), an empty type lets the engine infer it, maps and lists need the type `Json`, and an `Object` is accepted only when `objectTypeName` is in `allowed-object-types` and the data format is not Java serialization.

### Java client

```java
try (ExternalTaskClient client = ExternalTaskClient.builder()
        .target("engine.example.org:9090")
        .tls(ClientTls.caCertificate("ca.pem"))      // or .plaintext() for loopback
        .bearerToken(token)
        .workerId("warehouse-1")
        .build()) {
    client.subscribe("charge-payment", Duration.ofSeconds(30), (task, context) -> {
        double amount = (Double) task.value("amount");
        return amount > 500
                ? new TaskResult.BpmnError("PAYMENT_DECLINED", "over the limit", Map.of())
                : TaskResult.complete(Map.of("receiptId", "r-1"));
    });
    // ... run until the application ends
}
```

A subscription keeps one fetch stream open with one request outstanding, asking for the free handler capacity (`maxConcurrentTasks`, default 10). Handlers run on the client's own threads, never on a gRPC thread. A handler that throws fails its task with the exception **class name** as the message (the engine stores it) and one retry less (`defaultRetries`, default 3, on the first failure); the exception is logged by the client. A stream that breaks is reopened with back-off; a refusal that waiting does not fix (UNAUTHENTICATED, PERMISSION_DENIED, INVALID_ARGUMENT, ...) ends the subscription and goes to `errorListener` (default: logged at ERROR). The statuses that end a subscription are exactly UNAUTHENTICATED, PERMISSION_DENIED, INVALID_ARGUMENT, UNIMPLEMENTED, FAILED_PRECONDITION, OUT_OF_RANGE and RESOURCE_EXHAUSTED, except a RESOURCE_EXHAUSTED with the `operaton-retry-later` trailer (the shared `max-pending-requests` limit): that is retried with back-off like UNAVAILABLE, INTERNAL, ABORTED and NOT_FOUND. A decision is never made from a message text. The client logs through `System.Logger`. The single calls (`complete`, `handleFailure`, `handleBpmnError`, `extendLock`, `unlock`, `binaryVariable`) are available on the client, too.

### Your own gRPC server

With `auto-start=false` the plugin starts no server; add `plugin.serviceDefinition()` (authentication included) to your own server and run its calls on `plugin.executor()`.

## Configuration

Properties `operaton.extensions.plugin.grpc-external-tasks.*` of the starter; the plugin has a setter for each (`tls.key-store` is `setTlsKeyStore`, ...).

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | switches the starter off |
| `host` | `127.0.0.1` | address to bind |
| `port` | `9090` | TCP port, `0` picks a free one (`plugin.getPort()`) |
| `auto-start` | `true` | start the Netty server with the engine |
| `tls.key-store`, `tls.key-store-password`, `tls.store-type` | none, none, `PKCS12` | server certificate; setting the key store switches TLS on |
| `tls.trust-store`, `tls.trust-store-password` or `tls.ca-certificate` | none | CA that signs client certificates (a trust store, or a PEM file; not both) |
| `tls.client-auth` | `none` | `none`, `optional` or `require`; `optional` and `require` need a trust store or a CA, the JVM's default trust is never used for clients |
| `bearer-tokens.<user>` | none | token of an engine user, at least 16 characters, one user per token |
| `client-certificate-authentication` | `false` | the CN of the client certificate is the engine user; needs `tls.client-auth` other than `none` |
| `allow-anonymous` | `false` | accept calls without credentials (full access) |
| `allow-without-authorization` | `false` | start on an engine with authorization disabled |
| `allow-insecure-transport` | `false` | plaintext on a non-loopback address |
| `max-inbound-message-bytes` | `4194304` | largest accepted message; clients need at least the same inbound limit for what the server sends |
| `max-tasks-per-request` | `100` | largest `max_tasks` |
| `max-pending-requests` | `1000` | fetch requests that may wait, all streams together |
| `max-pending-requests-per-stream` | `8` | fetch requests that may wait on one stream |
| `max-lock-duration-millis` | `86400000` | largest lock duration of a topic or a lock extension |
| `max-binary-variable-bytes` | `4194304` | largest content of `GetBinaryVariable`; larger fails with RESOURCE_EXHAUSTED |
| `poll-interval-millis` | `5000` | how often waiting requests look for tasks that no signal announced (an expired lock, an elapsed retry timeout, a task of another node); at least 100 |
| `worker-threads` | `8` | threads for engine calls, and as many for waiting fetch requests |
| `shutdown-timeout-millis` | `10000` | how long stopping waits for calls in progress |
| `allowed-object-types` | none | class names an OBJECT variable may be set with |

Every count and duration must be at least 1. `max-tasks-per-request`, `max-pending-requests`, `max-pending-requests-per-stream` and `worker-threads` are also capped at 100000 (the other limits have no upper bound), and `max-pending-requests-per-stream` must not exceed `max-pending-requests` (lowering the total below 8 needs the per-stream limit lowered too). An invalid value fails the start; the message names the setting as the plugin's setter spells it in camelCase (`maxPendingRequests` for `max-pending-requests`, `tls.clientAuth` for `tls.client-auth`). A bearer token must not start or end with whitespace. A failed authentication is logged at WARN with the method and the peer address, at most once a minute per address, never with the credential.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The artifact is built against grpc-java 1.84.1 (the version Spring Boot 4.2 manages) and protobuf-java 4.34.1, Java 17 bytecode.

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `GrpcExternalTasksPlugin` | CODE-6 requires every plugin class to extend it; there is no public base class to extend instead | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the bean type the Spring Boot starter collects and adds to the engine (`@ConditionalOnClass` guard) | the plugin interface registered through `processEnginePlugins` (`CODE-6`); there is no public interface to register instead | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | `preInit` parameter; reads `isAuthorizationEnabled()` and the pre-command interceptor list, which it extends with the close interceptor | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.interceptor.CommandInterceptor` | base class of `CloseOnEngineShutdownInterceptor`: runs the plugin's close action when the engine's own shutdown command passes the interceptor chain | none found: the public plugin interface has only `preInit`, `postInit` and `postProcessEngineBuild`, with no shutdown callback; the interceptor chain is impl API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Command` | the command the interceptor receives; its simple class name is compared with the engine's shutdown command | none found: as for `CommandInterceptor`, the command chain is impl API | no (grandfathered) |
| `org.operaton.bpm.engine.impl.SchemaOperationProcessEngineClose` | named as a string, no import (not caught by the `CODE-13` grep, found by eye): `CloseOnEngineShutdownInterceptor` compares `command.getClass().getSimpleName()` against the literal `"SchemaOperationProcessEngineClose"`, to run the shutdown hook when this package-private engine command passes the interceptor chain. No test here asserts the type still exists under this name on every supported engine version | none found: the engine's own schema-close command has no public type or event to hook | no (grandfathered) |
| `org.operaton.bpm.engine.impl.ProcessEngineImpl` | static signal `EXT_TASK_CONDITIONS`, raised by the engine when an external task is created; the fetch dispatcher registers its wake-up with it | none found: `ExternalTaskService` offers `fetchAndLock` only, with no notification of new tasks; the signal exists only on the impl class | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.SingleConsumerCondition` | the wake-up object the dispatcher thread waits on, registered as the consumer of `EXT_TASK_CONDITIONS` | none found: the engine signals through its own condition type, so a plain `java.util.concurrent` primitive cannot be registered there | no (grandfathered) |

## Example

[`example/`](example/): an order process in which a Java gRPC worker reserves stock, charges the payment and ships the order, with a declined payment and an out-of-stock path, against PostgreSQL with the engine's authorization on. Run it from the extension's root with `cd plugins/grpc-external-tasks`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`, test it with `./mvnw verify`.

## Development

```bash
cd plugins/grpc-external-tasks   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl grpc-external-tasks-plugin -am verify -Doperaton.version=2.1.6
```

The `.proto` code is generated at build time (protobuf-maven-plugin, protoc and `protoc-gen-grpc-java` from Maven Central). Tests use an embedded engine on H2 with authorization enabled and Spin; the service is called in process and through the real Netty server on a random port (plaintext, TLS with a CA or a trust store, mutual TLS; the throwaway certificates in `src/test/resources/tls` come from `generate.sh`). The example's integration test uses PostgreSQL through Testcontainers (on Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`).

Design decisions and best guesses:

- **Ported in part, the rest new.** The original (camunda-platform-7-grpc-external-task, Apache-2.0) is a Spring starter on a third-party gRPC starter; it answers a waiting request with a reduced task, handles one task per request, ignores the variables of a BPMN error and has no authentication, TLS or limits. Ported are the `.proto` (adapted), the value packing (`WireValues`) and the conversion between engine values and messages (`VariableConverter`), each file with the original header, the commit and its changes; the server, dispatcher, authentication, client and starter are written new (see `NOTICE`, which carries the original's NOTICE text).
- **Long polling.** One dispatcher thread parks until the engine's `EXT_TASK_CONDITIONS` signal (an external task was created), a wake-up after this server unlocked or failed a task, or the poll interval; a bounded pool then tries the waiting requests oldest first, each as its stream's user. Waiting costs no connection and no thread. Counts of waiting requests are bounded per stream and per server.
- **Authentication.** The engine has no notion of a gRPC credential, so the plugin maps a credential to an engine user and sets it on the `IdentityService` around each engine call; groups and tenants are read from the identity service without any authentication set (so they do not depend on the caller's authorizations). Chosen: bearer tokens from configuration and client certificates (CN = user id) built in, an SPI for anything else. A task locked for a stream that went away is unlocked as the stream's user.
- **Status codes by type, descriptions fixed.** `BadUserRequestException` is also what the engine raises when a task is not locked by the worker, so it maps to FAILED_PRECONDITION; the plugin validates arguments itself first (INVALID_ARGUMENT). The log names the exception classes, never messages.
- **Server and client share the wire codec** in `...internal` (`WireValues`, `TlsMaterial`); `internal` is not API.
- Guess: `since: 2.2` like most extensions; the extension is verified on 2.0, 2.1 and 2.2.

Sources: [camunda-platform-7-grpc-external-task](https://github.com/camunda-community-hub/camunda-platform-7-grpc-external-task) (Apache-2.0); libraries grpc-java (Apache-2.0) and protobuf-java (BSD-3-Clause).

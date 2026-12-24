# Neo4j connector

Run parameterised Cypher reads, writes and single-value queries against Neo4j from BPMN service tasks.

The results become process variables: read
queries (rows as a list of maps), write queries in a managed write transaction (with the update counters) and
single-value queries. Nodes, relationships and paths become plain maps. For process authors who keep a graph (fraud
rings, dependencies, recommendations, master data) next to their processes.

## When to use

- A process step must read from or write to a Neo4j graph: look up a node, find the path between two entities, record a
  relationship, count neighbours.
- The data is small enough for a process variable. Rows are capped (`maxRows`, default 1000, never above the connection's `max-rows-limit`, default 10000); bulk loads and exports
  belong in a batch job, not in a service task.
- Not for: a graph as the engine's own database (the engine uses a SQL database), long-running graph analytics (the
  call is bounded by a transaction timeout), or streaming changes into a process (Neo4j has no inbound hook here; start
  processes from a message of the system that writes to the graph).

### Write semantics

`neo4j-write` runs in a managed write transaction. The driver may run the Cypher again when the server reports a
transient error or the connection drops, so **write Cypher that is safe to run twice**: `MERGE` (not `CREATE`) with a
key, `SET` (not `n.count = n.count + 1`). The write is not part of the engine transaction: if a later step fails, the
engine rolls back and retries the job, and what Neo4j committed stays. If the connection is lost while a write is in
flight, the error says that the write may or may not have been committed.

Once a write is committed, nothing after it fails the task (the effect cannot be undone, and a retry would repeat it).
Two cases:

- The returned rows are more than `maxRows`: the first `maxRows` rows are kept, `truncated` is `true`, `count` is the
  number kept, and the connector logs a WARN with the connection name (the `truncate` input applies to `neo4j-query`
  only; a committed write never fails because of the row count).
- The returned rows cannot be mapped (deeper than `max-depth`, more than `max-values` values): the connector logs a
  WARN with the connection name, the update counters and the exception class (never its message) and leaves `result`,
  `count`, `truncated` and `columns` **unset** (`null` in the response, so an output mapping `${result}` resolves to
  null). The delegates do not set those variables at all.

The `counters` output is always set. A delegate resolves the names of its output variables (`resultVariable`, ...)
before it sends the write, so a bad expression there fails the task before anything is committed; if setting a variable
fails after the commit, the delegate logs a WARN (variable name and exception class) and goes on, for the same reason.

### Injection

Cypher parameters (`$name`) carry all data. The query text itself must not be built from process data: the delegates
accept literal text only in the `query` field and reject an expression without evaluating it. The connector cannot tell
a literal from an expression (the Connect SPI evaluates inputs first), so on the **connector path the model author is
the mitigation**:

- Keep the `query` input a fixed text in the BPMN and pass every value as a `$parameter`. Never write `${...}` or
  string concatenation into the query.
- Give the connection a least-privilege user: a reader role for a connection that only runs `neo4j-query` and
  `neo4j-value` (the `executeRead` transaction already makes the server refuse writes, but procedures run with the
  rights of the role), and no schema or admin rights for any process connection.
- Restrict what the server can do on a query's behalf: disable or allow-list APOC procedures
  (`dbms.security.procedures.unrestricted` / `allowlist`) and keep `LOAD CSV` from reaching URLs
  (`dbms.security.allow_csv_import_from_file_urls`, import directory) unless a process needs them.
- Treat the `database` and `connection` inputs like the query: keep them literal in the model, because they choose which
  database and which user the call runs as.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.neo4j</groupId>
  <artifactId>neo4j-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

You also need the Operaton Connect plugin (`operaton-engine-plugin-connect`) for the connectors (the delegates work
without it). Register the plugins in the engine configuration:

```java
Neo4jConnectionProperties graph = new Neo4jConnectionProperties();
graph.setUri("neo4j+s://graph.example.org:7687");
graph.setUsername("app");
graph.setPassword(password);
graph.setDatabase("fraud");

Neo4jPlugin neo4j = new Neo4jPlugin();
neo4j.setConnections(Map.of("default", graph));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(neo4j);
// after engine.close(): neo4j.close()
```

Java properties of the plugin: `connections` (map of name to `Neo4jConnectionProperties`) and `drivers` (map of name to
a ready `org.neo4j.driver.Driver`, never closed by the plugin). For calls made outside an engine, build a
`Neo4jDriverRegistry` and pass it to `Neo4jConnectors.setShared(registry)`.

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.neo4j</groupId>
  <artifactId>neo4j-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Add `operaton-engine-plugin-connect` as well and set the connection properties under
[Configuration](#configuration). The starter registers the plugin as a `ProcessEnginePlugin` bean, so the Operaton
starter applies it, and closes the drivers on shutdown. `bean-name` of a connection takes a `Driver` bean of the
application instead of a URI; set `operaton.extensions.connector.neo4j.enabled=false` to switch the starter off.

Shared engine / distribution: put `neo4j-connector` and its dependencies (`neo4j-java-driver` and the jars its pom lists as runtime
dependencies) into the shared `lib/`.
`bpm-platform.xml` converts plugin properties to text, numbers and booleans only, so it **cannot set the `connections`
map**. Write a small subclass and register it by its class name with no properties:

```java
public class FraudGraphPlugin extends Neo4jPlugin {
    public FraudGraphPlugin() {
        Neo4jConnectionProperties graph = new Neo4jConnectionProperties();
        graph.setUri(System.getenv("NEO4J_URI"));
        graph.setUsername(System.getenv("NEO4J_USER"));
        graph.setPassword(System.getenv("NEO4J_PASSWORD"));
        setConnections(Map.of("default", graph));
    }
}
```

```xml
<plugin>
  <class>com.example.FraudGraphPlugin</class>
</plugin>
```

(plus `org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin` for the connectors). The Connect SPI keeps one
connector instance per JVM, so the plugin registers its connections per engine name: one plugin per engine, a second
one for the same engine name fails and closes the drivers it built. `Neo4jSharedEnginePluginIT` runs exactly this.

## Usage

### Connector

```xml
<bpmn:serviceTask id="findLinks" name="Find links to flagged customers">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>neo4j-query</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="query">MATCH path = (c:Customer {id: $customerId})-[:USES]-&gt;(:Device)&lt;-[:USES]-(f:Customer {flagged: true})
RETURN f.id AS flaggedCustomer, path</operaton:inputParameter>
        <operaton:inputParameter name="customerId">${customerId}</operaton:inputParameter>
        <operaton:inputParameter name="maxRows">5</operaton:inputParameter>
        <operaton:outputParameter name="links">${result}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Connector ids: `neo4j-query` (read rows), `neo4j-write` (write transaction), `neo4j-value` (one value). Every input that
is not one of the named inputs below is a Cypher parameter (`customerId` above); `parameters` takes a map as well, and
giving the same name in both fails.

### Delegates

`io.github.kthoms.operaton.connector.neo4j.delegate.Neo4jQueryDelegate`, `Neo4jWriteDelegate` and `Neo4jValueDelegate`
as `operaton:class`. Fields: `connection`, `database`, `query` (literal text only), `parameters` (an expression that
returns a map, for example `${params}`), `timeout`, `maxRows`, `truncate`, `allowEmpty`, `emptyResultErrorCode`, and the
output variable names `resultVariable` (required for query), `countVariable`, `truncatedVariable`, `columnsVariable`,
`countersVariable`, `valueVariable` (required for value). A field an operation does not use fails the task.

### Inputs

| Input | Operations | Type | Default | Meaning |
|---|---|---|---|---|
| `query` | all | string | required | Cypher text. |
| `parameters` | all | map | none | A map of Cypher parameters. |
| `connection` | all | string | `default`, or the only connection | Connection name. |
| `database` | all | string | the connection's database | Overrides the connection's database. |
| `timeout` | all | duration or seconds | `default-timeout` (30 s) | Transaction timeout: an ISO-8601 duration (`PT10S`) or whole seconds (`10`); positive and at most `call-timeout` (`0`, the server's own timeout, is refused because it cannot be bounded). |
| `maxRows` | query, write | int | `default-max-rows` (1000) | Row limit, from 1 to `max-rows-limit` (default 10000): another value fails before the call. |
| `truncate` | query | boolean | `false` | `true`: keep the first `maxRows` rows and set `truncated`; `false`: more rows fail. |
| `allowEmpty` | value | boolean | `false` | `true`: no row gives a null value; `false`: fails. |
| `emptyResultErrorCode` | query, value | string | none | Raises a BPMN error with this code when there is no row (instead of failing or returning an empty list). |

Parameter values are converted: `Instant`/`Date` to a UTC `ZonedDateTime`, `UUID` and `Character` to `String`,
collections and arrays to lists, maps to maps. The temporal types of the Neo4j driver (`LocalDate`, `LocalTime`,
`LocalDateTime`, `OffsetTime`, `OffsetDateTime`, `ZonedDateTime`, `Duration`, `Period`) are passed as they are. A
`BigDecimal`, a `BigInteger` beyond 64 bits and any other `java.time` type (`Year`, `YearMonth`, `MonthDay`, ...) is
refused (Neo4j has no type for it): pass a `String`, `Double` or one of the types above.

### Outputs

| Output | Operations | Meaning |
|---|---|---|
| `result` | query, write | List of rows, each a map from column name to value. |
| `count` | query, write | Number of rows in `result`. |
| `truncated` | query, write | Whether `maxRows` cut the rows. |
| `columns` | query, write | Column names. |
| `counters` | write | Update counters: `nodesCreated`, `nodesDeleted`, `relationshipsCreated`, `relationshipsDeleted`, `propertiesSet`, `labelsAdded`, `labelsRemoved`, `indexesAdded`, `indexesRemoved`, `constraintsAdded`, `constraintsRemoved`, `containsUpdates`. |
| `value` | value | The single value (the query must return one column). |

### Result types

| Neo4j | Process value |
|---|---|
| node | `{elementId, labels, properties}` |
| relationship | `{elementId, type, startNodeElementId, endNodeElementId, properties}` |
| path | `{nodes, relationships}` |
| point | `{srid, x, y}` (and `z`) |
| duration | ISO-8601 `String` |
| date and time types | `java.time` values |
| list, map | list, map |
| bytes | `byte[]` |

Results are bounded by `max-depth` (nesting) and `max-values` (values per call).

A `neo4j-value` text longer than `string-variable-limit` (default 2000, at most 4000) is stored by the delegate as a JSON
object value, because a plain string variable would fail at flush time. The connector's output mapping hands the engine
the plain text, so the connector refuses such a text with an explanation: use `Neo4jValueDelegate`, shorten the text in
the query or raise the limit.

Only the `neo4j-value` output is a plain `String` variable. Rows (`result`) are a list of maps, stored as an object
value, so a long text in a cell has no column limit (tested with 5000 characters in a cell, connector and delegate).

### Errors

A failed call raises `Neo4jConnectorException`. Its message names the connector, the connection and the Neo4j status
code (for example `Neo.ClientError.Schema.ConstraintValidationFailed`) and never the database's own message, a
parameter value or a query result: those can contain personal data and the message lands in the engine history. The
driver's exception is logged at DEBUG; the exception's cause is a copy that keeps the driver's stack trace and shows
its class name and status code, without the driver's message. Which failures to retry: a code starting with
`Neo.TransientError` or a connection failure is worth an incident and a job retry (the driver already retried the
transaction for `max-transaction-retry-time`); `Neo.ClientError.*` (syntax, constraint, security, timeout) will fail
again until the model, the data or the user's rights change. Business outcomes you want to route on are explicit: set
`emptyResultErrorCode` to raise a BPMN error for "no row".

## Configuration

Spring Boot: `operaton.extensions.connector.neo4j.connections.<name>.*`; plain engine: the same names as Java
properties of `Neo4jConnectionProperties`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `operaton.extensions.connector.neo4j.enabled` | boolean | `true` | Whether the Spring Boot auto-configuration is active. |
| `connections.<name>.uri` | string | none | `bolt`, `bolt+s`, `bolt+ssc`, `neo4j`, `neo4j+s` or `neo4j+ssc` URI, no user info. Plaintext to a non-loopback host needs `allow-plaintext`. The schemes `bolt+ssc` and `neo4j+ssc` accept any server certificate and skip all verification: they weaken TLS, use them for test servers only. |
| `connections.<name>.username` / `.password` | string | none | Basic authentication; give both or neither. |
| `connections.<name>.bearer-token` | string | none | SSO bearer token instead of username and password. With none of them the connection is unauthenticated. |
| `connections.<name>.database` | string | the user's home database | Default database. |
| `connections.<name>.tls` | boolean | by URI scheme | `true` encrypts a `bolt`/`neo4j` URI. Rejected with the `+s` and `+ssc` schemes. |
| `connections.<name>.tls-ca-file` | path | JVM trust store | PEM file of the CA to trust (implies encryption); must be a readable file. |
| `connections.<name>.tls-allow-invalid-hostnames` | boolean | `false` | Skip the host name check of the certificate; weakens TLS, leave off in production (test servers only). |
| `connections.<name>.allow-plaintext` | boolean | `false` | Allow an unencrypted connection to a host that is not loopback. |
| `connections.<name>.max-pool-size` | int | driver default (100) | Connections in the pool; at least 1. |
| `connections.<name>.connect-timeout` | duration | `10s` | TCP connect timeout; positive. |
| `connections.<name>.connection-acquisition-timeout` | duration | `30s` | Wait for a pooled connection; positive. |
| `connections.<name>.max-connection-lifetime` | duration | driver default | Maximum age of a pooled connection; positive. |
| `connections.<name>.max-transaction-retry-time` | duration | `30s` | How long the driver retries a transaction after transient errors; positive. |
| `connections.<name>.application-name` | string | none | Reported to the server. |
| `connections.<name>.default-max-rows` | int | `1000` | Row limit when `maxRows` is not given; 1 to `max-rows-limit`. |
| `connections.<name>.max-rows-limit` | int | `10000` | Largest `maxRows` a call may ask for (rows are held in memory); at least 1. |
| `connections.<name>.default-timeout` | duration | `30s` | Transaction timeout, enforced by the server, when `timeout` is not given; positive. |
| `connections.<name>.call-timeout` | duration | `default-timeout` + 30 s | Client-side deadline of a whole call; positive, at least `default-timeout`, and the largest `timeout` a call may ask for. |
| `connections.<name>.max-depth` | int | `32` | Nesting limit of result values; at least 1. |
| `connections.<name>.max-values` | int | `100000` | Values per call; at least 1. |
| `connections.<name>.string-variable-limit` | int | `2000` | Text length above which a value is stored as a JSON object value; 1 to 4000. Set it to the length of your engine's string variable column. |
| `connections.<name>.bean-name` | string | none | Use this `Driver` bean (Spring Boot); the settings that configure a client (URI, credentials, TLS, pool, timeouts) are then rejected. |

A duration is written `10s`, `2m` or ISO-8601 (`PT10S`) in Spring Boot properties, and is a `java.time.Duration` in the
Java properties of a plain engine.

Invalid settings fail the engine start.

Every call runs under the client-side deadline `call-timeout`, on top of the server-side transaction timeout
(`timeout` / `default-timeout`). When the deadline passes, for example because the server or the network stopped
answering without closing the connection, the call fails with a `Neo4jConnectorException` and its session is closed
without waiting for the server. A failed `neo4j-write` then says that it "may or may not have been committed": the
server may still finish it, so write idempotent Cypher (`MERGE`). The abandoned connection stays leased until the
operating system reports the dead TCP connection (the connector sets no keep-alive or liveness-check option of its
own), so a database that stays unreachable can use up the pool (`max-pool-size`) until then.

Mitigation: a call that finds the pool full waits at most `connection-acquisition-timeout` and then fails with a
`Neo4jConnectorException` (an incident after the job's retries, never a hang; tested in `Neo4jConnectionLossIT`).
Keep that timeout short, and `max-pool-size` above the number of calls that run at once. To recover a pool that the
dead connections still fill, restart the engine (the drivers are closed and rebuilt) or the network path.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

Neo4j 5 (community) with the 6.x Java driver. Neo4j 4.4 and 2025.x/2026.x servers are not tested here.

## Example

[`example/`](example/): a payment-check process records a payment as a graph, counts the customer's payments, looks for
paths to flagged customers through shared devices and holds or approves the payment, with PostgreSQL holding the engine
database.

```bash
cd connectors/neo4j                                   # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit http://localhost:8080 (demo / demo)
./mvnw verify                                         # extension tests and Testcontainers end-to-end tests of the example
```

## Development

```bash
cd connectors/neo4j   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                 # needs Docker for the Neo4j tests
./mvnw -B -pl neo4j-connector -am verify -Doperaton.version=2.1.6
```

Tested against: a real Neo4j 5 community server (`neo4j:5`, Testcontainers, 512 MB heap, one container per test class)
for every operation, TLS (a self-signed certificate made by the test, CA file, host name check), the engine tests
(connectors, delegates, ERR-9, shared-engine plugin subclass) and the Spring Boot starter. Bearer-token authentication
is unit-tested only (the community edition has no SSO), and the TLS `+s` scheme against a certificate from a public CA
is not tested. The test password `test-password-123` is a throwaway of the test container.

Design notes and best-guess decisions:

- Fresh implementation, except `LongText` (ported from CIB seven connect/ai-agent, see `NOTICE`).
- The Connect SPI creates connectors with `ServiceLoader`, so they cannot receive configuration. `Neo4jConnectors` is the
  one static, thread-safe holder, keyed by engine name, filled by `Neo4jPlugin`.
- Reads use `executeRead`, so the server refuses a write in a read query; writes use `executeWrite`.
- Row conversion of a write happens after the commit (ERR-9), see "Write semantics".
- Error messages carry only the Neo4j status code; the driver's message is logged at DEBUG (SEC: it can quote values).
- No batch or multi-statement operation: one statement per call, one transaction.
- Engine-internal classes used (everything else is the public API): `AbstractProcessEnginePlugin` (a public SPI, but in
  an `impl` package), `ProcessEngineConfigurationImpl` (engine name, variable serializers) and `Context`
  (`getProcessEngineConfiguration()`, which returns `null` outside a command on Operaton 2.0 and 2.1 and throws on 2.2;
  both are handled), and the Connect SPI base classes `AbstractConnector`, `AbstractConnectorResponse` and
  `AbstractRequestInvocation` (`org.operaton.connect.impl`). They are the same on 2.0, 2.1 and 2.2, which the matrix verifies.
- Known limits, with mitigations:
  - the `query` input of the connector can be an expression: keep it literal (the delegates enforce it);
  - the driver may run a write function again: write idempotent Cypher;
  - the connector does not retry a failed call beyond the driver's transaction retry: use the job's retry configuration;
  - the client-side deadline `call-timeout` abandons a call without cancelling it on the server, and its connection stays leased until TCP reports it dead: keep `connection-acquisition-timeout` short so a full pool fails fast, restart the engine to recover (see Configuration).

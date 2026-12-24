# Neo4j connector

Runs parameterised Cypher against Neo4j from BPMN service tasks and maps the results to process variables: read
queries (rows as a list of maps), write queries in a managed write transaction (with the update counters) and
single-value queries. Nodes, relationships and paths become plain maps. For process authors who keep a graph (fraud
rings, dependencies, recommendations, master data) next to their processes.

## When to use

- A process step must read from or write to a Neo4j graph: look up a node, find the path between two entities, record a
  relationship, count neighbours.
- The data is small enough for a process variable. Rows are capped (`maxRows`, default 1000); bulk loads and exports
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
If the returned rows cannot be mapped (deeper than `max-depth`, more than `max-values` values, more rows than
`maxRows`), the connector logs a WARN with the connection name and the update counters and leaves `result`, `count`,
`truncated` and `columns` **unset** (`null` in the response, so an output mapping `${result}` resolves to null); the
`counters` output is always set. The delegates do not set those variables at all.

### Injection

Cypher parameters (`$name`) carry all data. The query text itself must not be built from process data: the delegates
accept literal text only in the `query` field and reject an expression. The connector cannot tell a literal from an
expression (the Connect SPI evaluates inputs first), so keep the `query` input literal in the model.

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

| Input | Operations | Meaning |
|---|---|---|
| `query` | all | Cypher text (required). |
| `parameters` | all | A map of Cypher parameters. |
| `connection` | all | Connection name; default `default`, or the only one. |
| `database` | all | Overrides the connection's database. |
| `timeout` | all | Transaction timeout (ISO-8601 duration, e.g. `PT10S`); default `default-timeout` (30 s). |
| `maxRows` | query, write | Row limit; default `default-max-rows` (1000). |
| `truncate` | query | `true`: keep the first `maxRows` rows and set `truncated`; default `false`: more rows fail. |
| `allowEmpty` | value | `true`: no row gives a null value; default `false`: fails. |
| `emptyResultErrorCode` | query, value | Raises a BPMN error with this code when there is no row (instead of failing or returning an empty list). |

Parameter values are converted: `Instant`/`Date` to a UTC `ZonedDateTime`, `UUID` and `Character` to `String`,
collections and arrays to lists, maps to maps. A `BigDecimal`, or a `BigInteger` beyond 64 bits, is refused (Neo4j has
no decimal type): pass a `String` or `Double`.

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

### Errors

A failed call raises `Neo4jConnectorException`. Its message names the connector, the connection and the Neo4j status
code (for example `Neo.ClientError.Schema.ConstraintValidationFailed`) and never the database's own message, a
parameter value or a query result: those can contain personal data and the message lands in the engine history. The
driver's exception is logged at DEBUG and is not chained. Business outcomes you want to route on are explicit: set
`emptyResultErrorCode` to raise a BPMN error for "no row".

## Configuration

Spring Boot: `operaton.extensions.connector.neo4j.connections.<name>.*`; plain engine: the same names as Java
properties of `Neo4jConnectionProperties`.

| Property | Default | Meaning |
|---|---|---|
| `operaton.extensions.connector.neo4j.enabled` | `true` | Whether the Spring Boot auto-configuration is active. |
| `uri` | none | `bolt`, `bolt+s`, `bolt+ssc`, `neo4j`, `neo4j+s` or `neo4j+ssc` URI, no user info. Plaintext to a non-loopback host needs `allow-plaintext`. |
| `username`, `password` | none | Basic authentication. |
| `bearer-token` | none | SSO bearer token instead of username and password. With none of them the connection is unauthenticated. |
| `database` | the user's home database | Default database. |
| `tls` | by URI scheme | `true` encrypts a `bolt`/`neo4j` URI. Rejected with the `+s` and `+ssc` schemes. |
| `tls-ca-file` | none | PEM file of the CA to trust (implies encryption). |
| `tls-allow-invalid-hostnames` | `false` | Skip the host name check of the certificate. |
| `allow-plaintext` | `false` | Allow an unencrypted connection to a host that is not loopback. |
| `max-pool-size` | driver default (100) | Connections in the pool. |
| `connect-timeout` | `10s` | TCP connect timeout. |
| `connection-acquisition-timeout` | `30s` | Wait for a pooled connection. |
| `max-connection-lifetime` | driver default | Maximum age of a pooled connection. |
| `max-transaction-retry-time` | `30s` | How long the driver retries a transaction after transient errors. |
| `application-name` | none | Reported to the server. |
| `default-max-rows` | `1000` | Row limit when `maxRows` is not given. |
| `default-timeout` | `30s` | Transaction timeout when `timeout` is not given. |
| `max-depth` | `32` | Nesting limit of result values. |
| `max-values` | `100000` | Values per call. |
| `string-variable-limit` | `2000` | Text length above which a value is stored as a JSON object value; 1 to 4000. Set it to the length of your engine's string variable column. |
| `bean-name` | none | Use this `Driver` bean (Spring Boot); the settings that configure a client (URI, credentials, TLS, pool, timeouts) are then rejected. |

Invalid settings fail the engine start.

The Java driver has no socket read timeout: `timeout` (the server-side transaction timeout) bounds a call, and
`connect-timeout` and `connection-acquisition-timeout` bound the connection. A server that stops answering mid-call
without closing the connection can hold the job until the transaction timeout or the OS TCP timeout.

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
- Plugin uses only public engine API (`AbstractProcessEnginePlugin`, `ProcessEngineConfigurationImpl` for the engine name).
- Known limits, with mitigations:
  - the `query` input of the connector can be an expression: keep it literal (the delegates enforce it);
  - the driver may run a write function again: write idempotent Cypher;
  - the connector does not retry a failed call beyond the driver's transaction retry: use the job's retry configuration;
  - no socket read timeout (see Configuration).

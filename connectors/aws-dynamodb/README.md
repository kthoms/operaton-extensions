# AWS DynamoDB Connector

Read, write, update, query and delete Amazon DynamoDB items from BPMN processes.

## When to use

Use it when a process keeps its business state in DynamoDB instead of in process variables: a shipment process stores the tracking state per shipment id, and a conditional write (`version = :expected`) fails the step when another worker changed the item first. The connector offers the item operations of DynamoDB (`GetItem`, `PutItem`, `UpdateItem`, `Query`, `DeleteItem`) with condition expressions, and turns a failed condition into a BPMN error that the model can catch.

Semantics to know before modelling:

- **DynamoDB writes do not take part in the engine transaction.** A put, update or delete is applied when DynamoDB answers; if the engine transaction rolls back afterwards (for example a failing next step in the same transaction), the write stays. When a failed job is retried, the write runs again (at-least-once). Make the step idempotent: a put of the same item is idempotent, a delete is idempotent, an update such as `SET version = version + :one` is not, so give it a condition (`version = :expected`) that fails on the second run.
- **A failed condition is a failure unless the call names an error code.** Without `conditionFailedErrorCode` the task fails like any other failure (incident after the retries). With it, the connector throws a BPMN error with that code; catch it with an error boundary event. An uncaught BPMN error does not create an incident in Operaton (the execution just ends), which is why the code is opt-in.
- **A missing item is an empty result**, not a failure: `aws-dynamodb-get` answers `found = false`. Set `notFoundErrorCode` to model it as a BPMN error.
- **Query results are bounded**: at most `maxItems` items (default 100, at most 10000) and at most `max-response-bytes` of item data (default 4 MiB). More than the byte bound fails the call; more than `maxItems` items sets `truncated` and returns `nextKey` to continue from.

Not for: scans of whole tables, batch and transactional operations (`BatchWriteItem`, `TransactWriteItems`), table administration (create, delete, indexes), or streams. There is no operation for them; use the AWS SDK in a delegate of your own. Items are limited to 400 KB by DynamoDB, so keep large payloads in S3 (the [S3 connector](../s3/README.md)) and store the key.

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.aws-dynamodb</groupId>
  <artifactId>aws-dynamodb-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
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
  <groupId>io.github.kthoms.operaton.connector.aws-dynamodb</groupId>
  <artifactId>aws-dynamodb-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
DynamoDbConnectionConfig shipments = new DynamoDbConnectionConfig();
shipments.setRegion("eu-central-1");
DynamoDbConnectorPlugin dynamodb = new DynamoDbConnectorPlugin();
dynamodb.setConnections(Map.of("shipments", shipments));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(dynamodb);
// after the engine is closed: dynamodb.close();
```

**Shared engine / distribution**: put `aws-dynamodb-connector-VERSION.jar` and the AWS SDK jars it depends on into the engine's `lib/` and register a small subclass of `io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorPlugin` in `bpm-platform.xml`. `bpm-platform.xml` converts only text and primitive properties, so the subclass builds the `connections` map in its constructor (credentials from the environment or the AWS default provider chain):

```java
public class ShipmentsDynamoDbPlugin extends DynamoDbConnectorPlugin {
    public ShipmentsDynamoDbPlugin() {
        DynamoDbConnectionConfig shipments = new DynamoDbConnectionConfig();
        shipments.setRegion(System.getenv("AWS_REGION"));
        setConnections(Map.of("shipments", shipments));
    }
}
```

## Usage

All operations take the parameters `table`\* (the table name) and the optional `connection` (name of a configured connection; the default connection when absent). Any other parameter name fails the call: a parameter that is not listed is a typo, not a silent no-op.

| Connector id | Parameters | Response parameters |
|---|---|---|
| `aws-dynamodb-get` | `key`\*, `consistentRead` (default `false`), `projectionExpression`, `expressionAttributeNames`, `notFoundErrorCode` | `found`, `item`, `itemJson` (`null` when not found) |
| `aws-dynamodb-put` | `item`\*, `conditionExpression`, `expressionAttributeNames`, `expressionAttributeValues`, `returnOldItem` (default `false`), `conditionFailedErrorCode` | with `returnOldItem`: `existed`, `previousItem`, `previousItemJson` |
| `aws-dynamodb-update` | `key`\*, `updateExpression`\*, `conditionExpression`, `expressionAttributeNames`, `expressionAttributeValues`, `returnValues` (`NONE` default, `ALL_OLD`, `ALL_NEW`, `UPDATED_OLD`, `UPDATED_NEW`), `conditionFailedErrorCode` | unless `returnValues` is `NONE`: `attributes`, `attributesJson` |
| `aws-dynamodb-query` | `keyConditionExpression`\*, `filterExpression`, `projectionExpression`, `expressionAttributeNames`, `expressionAttributeValues`, `indexName`, `scanIndexForward` (default `true`), `consistentRead` (default `false`), `exclusiveStartKey`, `maxItems` | `items`, `itemsJson`, `count`, `truncated`, `nextKey`, `nextKeyJson` |
| `aws-dynamodb-delete` | `key`\*, `conditionExpression`, `expressionAttributeNames`, `expressionAttributeValues`, `returnOldItem` (default `false`), `conditionFailedErrorCode` | with `returnOldItem`: `existed`, `previousItem`, `previousItemJson` |

\* required.

**Items, keys and values.** `item`, `key`, `exclusiveStartKey`, `expressionAttributeValues` and `expressionAttributeNames` are a `Map` or the JSON text of an object (a string such as `{"shipmentId":"S-1"}`). The values map to DynamoDB types as follows:

| Written (process value) | DynamoDB type | Read back as |
|---|---|---|
| `String` | S | `String` |
| any `Number` (a JSON number is exact) | N | `Long` for a whole number that fits, else `Double` when that is exact, else `BigDecimal` |
| `Boolean` | BOOL | `Boolean` |
| `null` | NULL | `null` |
| `Map` | M | a map sorted by attribute name |
| `List`, array | L | `List` |
| non-empty `Set` of strings or of numbers | SS, NS | a sorted `List` |
| `byte[]` | B | Base64 text |

Other types (an arbitrary object) fail the call naming the attribute path. A number must fit DynamoDB: at most 38 significant digits and a magnitude between 1E-130 and 9.9999999999999999999999999999999999999E+125, else the call fails. NaN and infinity are refused. Attribute names and the keys of `expressionAttributeValues` (`:value`) and `expressionAttributeNames` (`#name`) are DynamoDB's: write them as in the DynamoDB documentation. Values are always sent as `ExpressionAttributeValues`, never concatenated into an expression; the expression text itself (`conditionExpression`, `updateExpression`, `keyConditionExpression`, `filterExpression`, `projectionExpression`) is evaluated by DynamoDB and comes from the process model, so only let trusted modellers write it and never build it from user input.

**Query paging.** `aws-dynamodb-query` follows DynamoDB's pages until it has `maxItems` items (default: the connection's `max-items`) or the result ends. `truncated` is `true` and `nextKey` is set when DynamoDB reported more to read; pass `nextKey` as `exclusiveStartKey` of the next call to continue. `truncated` can be `true` when the result ended exactly at `maxItems`; the next call then returns no items. `filterExpression` is applied after DynamoDB read the items, as in DynamoDB itself, so a filtered query can return fewer than `maxItems` items and still be `truncated`. A call that takes longer than the connection's `call-timeout`, or reads more than `max-response-bytes` of item data, fails.

A conditional write with a BPMN error (the process catches `VersionConflict`):

```xml
<bpmn:serviceTask id="updateShipment" name="Update shipment state">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="table">shipment-tracking</operaton:inputParameter>
        <operaton:inputParameter name="key">
          <operaton:map>
            <operaton:entry key="shipmentId">${shipmentId}</operaton:entry>
            <operaton:entry key="entry">STATE</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="updateExpression">SET #s = :status, version = version + :one</operaton:inputParameter>
        <operaton:inputParameter name="conditionExpression">version = :expected</operaton:inputParameter>
        <operaton:inputParameter name="expressionAttributeNames">
          <operaton:map><operaton:entry key="#s">status</operaton:entry></operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="expressionAttributeValues">
          <operaton:map>
            <operaton:entry key=":status">${status}</operaton:entry>
            <operaton:entry key=":one">${1}</operaton:entry>
            <operaton:entry key=":expected">${expectedVersion}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="returnValues">UPDATED_NEW</operaton:inputParameter>
        <operaton:inputParameter name="conditionFailedErrorCode">VersionConflict</operaton:inputParameter>
        <operaton:outputParameter name="newVersion">${attributes.version}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>aws-dynamodb-update</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:boundaryEvent id="versionConflict" attachedToRef="updateShipment">
  <bpmn:errorEventDefinition errorRef="Error_VersionConflict"/>
</bpmn:boundaryEvent>
```

Numbers in a process map are written as expressions (`${1}`), because plain element text is a string. A query, with the item list in a variable:

```xml
<operaton:connector>
  <operaton:inputOutput>
    <operaton:inputParameter name="table">shipment-tracking</operaton:inputParameter>
    <operaton:inputParameter name="keyConditionExpression">shipmentId = :id AND begins_with(entry, :scan)</operaton:inputParameter>
    <operaton:inputParameter name="expressionAttributeValues">
      <operaton:map>
        <operaton:entry key=":id">${shipmentId}</operaton:entry>
        <operaton:entry key=":scan">SCAN#</operaton:entry>
      </operaton:map>
    </operaton:inputParameter>
    <operaton:inputParameter name="scanIndexForward">false</operaton:inputParameter>
    <operaton:inputParameter name="maxItems">10</operaton:inputParameter>
    <operaton:outputParameter name="scanCount">${count}</operaton:outputParameter>
    <operaton:outputParameter name="latestLocation">${items[0].location}</operaton:outputParameter>
  </operaton:inputOutput>
  <operaton:connectorId>aws-dynamodb-query</operaton:connectorId>
</operaton:connector>
```

**BPMN error codes.** `aws-dynamodb-get`: `notFoundErrorCode`, thrown when no item has the key. `aws-dynamodb-put`, `-update`, `-delete`: `conditionFailedErrorCode`, thrown when the condition expression is not met (DynamoDB's `ConditionalCheckFailedException`). The codes are the modeller's; the connector defines none of its own. Every other failure (unknown table, validation error, throttling after the SDK's retries, a timeout) is a `DynamoDbConnectorException` that fails the task; its message names the operation, the table and the AWS error code with the HTTP status.

**Delegates.** Each operation is also available as a `JavaDelegate` for use with `operaton:class` (or as the Spring bean `dynamoDbGetDelegate`, `dynamoDbPutDelegate`, `dynamoDbUpdateDelegate`, `dynamoDbQueryDelegate`, `dynamoDbDeleteDelegate` with the starter): `io.github.kthoms.operaton.connector.awsdynamodb.delegate.DynamoDbGetDelegate` and the like. A delegate reads the parameters of its operation from the service task's input parameters (local variables) and ignores every other local variable, except a local variable named `token`, `password`, `secret`, `url`, `accessKey`, `secretKey`, `sessionToken`, `profile`, `endpoint` or `region` (any case), which is refused with a message naming the variable (credentials and endpoints are configuration, never call input). It writes the text, number and boolean response parameters as process variables named `<resultPrefix><Name>` (the extra input `resultPrefix`, default `dynamodb`: `dynamodbFound`, `dynamodbItemJson`, `dynamodbCount`, ...); maps and lists are available as their `...Json` text.

A text longer than `string-variable-limit` (default 2000) is stored as a JSON object value that reads back as the same `String`; that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`). A put, update or delete that returns an item (`returnOldItem`, `returnValues`) is refused before the call when the engine has no JSON serializer, because a failure to store the result after DynamoDB applied the change would make every job retry repeat the change. The connectors do not store anything themselves: the output mapping of your model does.

## Configuration

Connections are configured by name; a call selects one with `connection`. Properties of the starter are under `operaton.extensions.connector.aws-dynamodb.` and map one to one onto `DynamoDbConnectorPlugin` / `DynamoDbConnectionConfig` setters.

| Property | Default | Meaning |
|---|---|---|
| `enabled` (starter) | `true` | Switches the auto-configuration off |
| `default-connection` | the only connection | Connection used when a call names none |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`; with a `DynamoDbConnectionRegistry` passed to the plugin, the third constructor argument. |
| `connections.<name>.endpoint` | AWS | Endpoint override for DynamoDB-compatible services, e.g. `http://localhost:4566` (LocalStack) or DynamoDB Local |
| `connections.<name>.region` | `us-east-1` with an endpoint, else the AWS region chain | AWS region |
| `connections.<name>.allow-insecure-http` | `false` | An `http` endpoint is accepted only for a loopback host (`localhost`, `127.0.0.0/8`, `::1`) unless this is `true`; any other `http` endpoint fails at startup. Setting it logs a warning at startup. Only `http` and `https` endpoints are accepted at all. |
| `connections.<name>.access-key`, `secret-key`, `session-token` | none | Static credentials (set `access-key` and `secret-key` together) |
| `connections.<name>.profile` | none | Named profile of the shared AWS config/credentials files (not together with `access-key`) |
| `connections.<name>.max-items` | `100` | Items `aws-dynamodb-query` returns when the call sets no `maxItems`; 1 to 10000. A call may pass `maxItems` between 1 and 10000. |
| `connections.<name>.max-response-bytes` | `4194304` (4 MiB) | Most item data one query reads (an estimate: attribute names plus values); a query that reads more fails. 1 to 67108864. |
| `connections.<name>.connect-timeout` | `PT10S` | HTTP connect timeout |
| `connections.<name>.socket-timeout` | `PT30S` | HTTP read timeout; also the deadline of one attempt of the SDK, so it bounds the read of the answer |
| `connections.<name>.call-timeout` | `PT60S` | Deadline of one whole call: all SDK attempts including retries and the waits between them, or all pages of a query. Not shorter than `socket-timeout`. |

Without `access-key` and `profile`, credentials come from the AWS default provider chain (environment, system properties, shared profile, container/instance credentials, web identity). Credentials are never logged, never part of `toString()` or of an exception message, and never accepted per call. Configuration is validated at startup (application and engine refuse to start, the message names the connection and the property); a connection without `endpoint` needs a `region` or one from the AWS region provider chain, or the start fails; the SDK client of a connection is created on first use. The SDK retries throttled and transient failures itself within `call-timeout`; a call that still fails fails the task and is retried by the job executor.

Security: what a process author can reach. A process chooses the connection by name (only configured connections exist), the table, and the expressions; it can never choose an endpoint or credentials, so it can read and write every table that the configured credentials allow. Give each connection an IAM identity that is limited to the tables and actions the processes need.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against DynamoDB as emulated by LocalStack 3.8 and use the AWS SDK for Java v2.

## Example

[`example/`](example/): a shipment tracking process that registers a shipment on its first scan, updates the shipment state with an optimistic lock (a stale scanner ends in a BPMN error), records every scan and loads the scan history, against DynamoDB on LocalStack.

## Development

```bash
cd connectors/aws-dynamodb   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                                   # whole extension incl. the example (Docker needed)
./mvnw -B -pl aws-dynamodb-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests: unit tests (value conversion, JSON reader bounds, configuration), engine tests with `ProcessEngineExtension` (H2) for the connectors and delegates, and connection tests that run against a real DynamoDB implementation (LocalStack 3.8 via Testcontainers). A server that accepts a connection and never answers proves the call deadline.

Design notes and best-guess decisions:

- Fresh implementation in the shape of the [S3](../s3/README.md) and [AWS SQS/SNS](../aws-sqs-sns/README.md) connectors; the only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value in the delegates. AWS SDK for Java v2 (`DynamoDbClient`, Apache HTTP client; the Netty client is excluded, the Enhanced Client is not used because process values are untyped maps).
- The Connect SPI instantiates connectors through `ServiceLoader` without configuration, so the connector finds its connections through the engine that runs the command (`Context.getProcessEngineConfiguration()`, then the registered `DynamoDbConnectorPlugin`, also inside Spring Boot's composite plugin). There is no static state; two engines in one JVM have independent connections.
- Connector ids are `aws-dynamodb-<operation>` (`aws-dynamodb-get`, not `dynamodb-get`) so that they cannot be confused with a connector for another DynamoDB-compatible service.
- Named connections (`connections.<name>`) instead of one set of properties, as in the S3 connector: one deployment can talk to tables in several regions or accounts. The table is a per-call parameter, as the issue asks.
- A failed condition is a BPMN error only when the call sets `conditionFailedErrorCode` (the issue asks to map `ConditionalCheckFailed` to a BPMN error). A default code would turn an unhandled condition failure into a silently ended execution, because Operaton ignores an uncaught BPMN error; the opt-in keeps the failure loud. The same reasoning holds for `notFoundErrorCode` (as in the LDAP connector).
- `returnValues` of an update defaults to `NONE` and `returnOldItem` of a put and a delete to `false`: returning the item costs read capacity and forces the delegates to need Spin JSON, so it is opt-in.
- Items are untyped maps (or JSON text): there is no schema. JSON numbers are read as `BigDecimal`, so a number keeps its precision on the way to DynamoDB's number type (38 digits).
- `query` is bounded by `maxItems` (default 100, at most 10000), by `max-response-bytes` (fails above it, never truncates silently) and by `call-timeout`. The byte bound is an estimate of the item sizes. `truncated` is `true` when DynamoDB returned a `LastEvaluatedKey`.
- The connection's timeouts: `socket-timeout` is also the per-attempt deadline of the SDK, `call-timeout` the deadline of the whole call (SDK `apiCallTimeout`); a query checks `call-timeout` between pages as well.
- The SDK client of a connection is not closed when the engine closes (the Operaton plugin API has no shutdown hook): call `DynamoDbConnectorPlugin.close()` yourself; the starter does it through the Spring bean lifecycle.
- Known limits, each with its mitigation: sets read back as sorted lists, so a read-modify-write from the process turns a set into a list (mitigation: change sets with `ADD` and `DELETE` update expressions, whose operand is a Java `Set`); binary attributes read back as Base64 text, so a binary attribute cannot be used in `key` or `exclusiveStartKey` (mitigation: use string or number keys, which is DynamoDB's usual practice); no `Scan`, batch or transaction operation (mitigation: a delegate of your own with the AWS SDK); no per-call credentials or endpoint (mitigation: define another connection).

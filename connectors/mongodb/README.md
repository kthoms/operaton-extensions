# MongoDB connector

Run find, insert, update, delete, aggregate and count operations against MongoDB from BPMN processes.

## When to use

Use it when a process needs to read or write documents in a MongoDB database: look up a customer, store an order with
its line items, update a status, count or summarise documents. Values are passed as typed **`{"$param": "name"}`
placeholders** that are bound after the JSON is parsed, never concatenated into the JSON text.

Connector ids: `mongodb-find`, `mongodb-insert`, `mongodb-update`, `mongodb-delete`, `mongodb-aggregate`,
`mongodb-count`. A `JavaDelegate` exists for each (`MongoFindDelegate`, `MongoInsertDelegate`, `MongoUpdateDelegate`,
`MongoDeleteDelegate`, `MongoAggregateDelegate`, `MongoCountDelegate`).

Do not use it for bulk data movement or large exports (results become process variables; the default limit is 1000
documents), for change streams or any inbound trigger (the connector only runs operations a process step asks for),
for multi-document transactions (every call is its own write, see "Write semantics"), or for the engine's own
database (use the engine APIs).

### Write semantics

MongoDB writes are **not part of the engine transaction**. Each call writes and is acknowledged at once.

- If a later step fails, the engine rolls back, but what MongoDB already stored stays.
- A job retry, or a retry after an incident, runs the step again with the same inputs. A plain `mongodb-insert`
  without an `_id` then stores a second document, and an update with `$inc` applies twice.
- The connector therefore gives at-least-once behaviour. Make writes idempotent: give the document a deterministic
  `_id` and write it with `mongodb-update` using `upsert: true` and `$setOnInsert`; set values (`$set`) or recompute
  them instead of incrementing. The [example](example/) does this.
- A write concern of `w=0` is rejected: the driver reports no counts for it, so the outcome would be unknown.
- A failed call is never reported as an empty success: it throws `MongoConnectorException` (an incident, unless a
  retry handles it), and an empty result can be turned into a BPMN error (`emptyResultErrorCode`).

### Server-side JavaScript and write stages

MongoDB can run JavaScript on the database server (`$where`, `$function`, `$accumulator`) and an aggregation can write
to collections (`$out`, `$merge`). Both are **rejected by default**:

| Policy | Rejected unless | Where it is checked |
|---|---|---|
| `$where`, `$function`, `$accumulator` | the connection sets `allow-server-side-javascript: true` | `filter`, `projection`, `update`, `arrayFilters`, `pipeline`, at any depth, after placeholders are bound |
| `$out`, `$merge` | the connection sets `allow-write-stages: true` | `pipeline` of `mongodb-aggregate` |

The check applies to JSON text, to a map or list from a process variable and to Spin JSON alike. The call fails with a
message that names the input and the property. Leave both off unless a model needs them; both widen what a process
author, or anyone who can influence a filter, can make the database do.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.mongodb</groupId>
  <artifactId>mongodb-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

You also need the Operaton Connect plugin (`operaton-engine-plugin-connect`); the Spin JSON plugin and the Jackson data
format are needed only for `resultAs: json`. Register the plugins in the engine configuration:

```java
MongoConnectionProperties business = new MongoConnectionProperties();
business.setUri("mongodb://mongo.example.org:27017/business");
business.setUsername("app");
business.setPassword(password);
business.setTls(true);

MongoConnectorPlugin mongodb = new MongoConnectorPlugin();
mongodb.setConnections(Map.of("default", business));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(mongodb);
// after engine.close(): mongodb.close()
```

Java properties of the plugin: `connections` (map of name to `MongoConnectionProperties`) and `clients` (map of name to
a ready `MongoClient`, never closed by the plugin). For calls made outside an engine, build a `MongoClientRegistry` and
pass it to `MongoConnectors.setShared(registry)`.

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.mongodb</groupId>
  <artifactId>mongodb-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Add `operaton-engine-plugin-connect` as well (the example does) and set the connection properties below. The starter
registers the plugin as a `ProcessEnginePlugin` bean, so the Operaton starter applies it, and closes the clients on
shutdown.

Shared engine / distribution: put `mongodb-connector` and its dependencies (`mongodb-driver-sync`,
`mongodb-driver-core`, `bson`) into the shared `lib/` and add
`io.github.kthoms.operaton.connector.mongodb.MongoConnectorPlugin` to the engine's `<plugins>` in `bpm-platform.xml`.
The Connect SPI keeps one connector instance per JVM, so the plugin registers its connections per engine name; one
plugin per engine, a second one for the same engine name fails.

## Usage

### Find

```xml
<serviceTask id="lookUpCustomer" name="Look up customer">
  <extensionElements>
    <operaton:connector>
      <operaton:connectorId>mongodb-find</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="collection">customers</operaton:inputParameter>
        <operaton:inputParameter name="filter">{"_id": {"$param": "customerId"}}</operaton:inputParameter>
        <operaton:inputParameter name="customerId">${customerId}</operaton:inputParameter>
        <operaton:inputParameter name="resultFormat">SINGLE_DOCUMENT</operaton:inputParameter>
        <operaton:outputParameter name="customer">${result}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Filters, updates, documents and pipelines are **MongoDB Extended JSON** text (so `{"$oid": "..."}` and
`{"$date": "..."}` work), or a map or list from a process variable, or Spin JSON.

### Insert, update, delete, aggregate, count

```xml
<operaton:connectorId>mongodb-update</operaton:connectorId>
<operaton:inputOutput>
  <operaton:inputParameter name="collection">orders</operaton:inputParameter>
  <operaton:inputParameter name="filter">{"_id": {"$param": "orderNumber"}}</operaton:inputParameter>
  <operaton:inputParameter name="update">{"$setOnInsert": {"customerId": {"$param": "customerId"}, "status": "PLACED"}}</operaton:inputParameter>
  <operaton:inputParameter name="upsert">true</operaton:inputParameter>
  <operaton:inputParameter name="orderNumber">${orderNumber}</operaton:inputParameter>
  <operaton:inputParameter name="customerId">${customerId}</operaton:inputParameter>
</operaton:inputOutput>
```

`mongodb-aggregate` takes a `pipeline` (a JSON array of stages) and returns documents like `mongodb-find`.
`mongodb-update` takes an update document (`{"$set": ...}`) or an update pipeline (`[{"$set": ...}]`).
`mongodb-delete` and `mongodb-update` require a `filter`; pass `{}` to match every document.

### Delegates

```xml
<serviceTask id="lookup" operaton:class="io.github.kthoms.operaton.connector.mongodb.delegate.MongoFindDelegate">
  <extensionElements>
    <operaton:field name="collection"><operaton:string>customers</operaton:string></operaton:field>
    <operaton:field name="filter"><operaton:string>{"_id": {"$param": "customerId"}}</operaton:string></operaton:field>
    <operaton:field name="resultFormat"><operaton:string>SINGLE_DOCUMENT</operaton:string></operaton:field>
    <operaton:field name="resultVariable"><operaton:string>customer</operaton:string></operaton:field>
  </extensionElements>
</serviceTask>
```

Fields are the connector inputs (see below) plus one `<output>Variable` field per output (`resultVariable`,
`countVariable`, `truncatedVariable`, `insertedIdVariable`, `insertedIdsVariable`, `insertedCountVariable`,
`matchedCountVariable`, `modifiedCountVariable`, `upsertedIdVariable`, `deletedCountVariable`). `mongodb-find` and
`mongodb-aggregate` need `resultVariable`, `mongodb-count` needs `countVariable`. A field the operation does not read
fails the delegate. A `$param` not in the `parameters` field is read from the process variable of the same name; if
there is none the delegate fails.

### `$param` placeholders

`{"$param": "name"}` anywhere in a filter, update, document or pipeline is replaced, after parsing, by the typed value
of the parameter `name`:

- **Connector:** every input that is not a known input name (tables below) is a parameter; alternatively pass them in a
  `parameters` map (`<operaton:map>`). A name in both is an error. A placeholder without a value fails before the call.
- **Reserved names:** the input names of all operations cannot be used as parameter names: `connection`, `database`,
  `collection`, `parameters`, `timeout`, `filter`, `projection`, `sort`, `skip`, `maxDocuments`, `truncate`,
  `resultFormat`, `resultAs`, `decimalsAsStrings`, `allowEmpty`, `emptyResultErrorCode`, `document`, `documents`,
  `ordered`, `update`, `upsert`, `many`, `arrayFilters`, `pipeline`, `estimated`. Name the parameter `customerId`, not
  `filter`. Put a value for a reserved name in the `parameters` map.
- **Types:** strings, booleans, `Integer`/`Long` (int32/int64), `Double` (double), `BigDecimal` (`Decimal128`),
  dates and `java.time` types (UTC date), `UUID`, `byte[]`, maps (documents) and lists (arrays). A map with the single
  key `$oid` and a 24 character hex string as value binds an `ObjectId`. A `null` binds BSON null.
- **A bound value is data, not query structure.** A map with `$`-prefixed keys (an operator such as `$ne`) is
  rejected (`$oid` excepted); the placeholder value is never scanned for further placeholders.
- **Field paths.** Inside an aggregation expression (an aggregate `pipeline`, a pipeline-form `update`, anything below
  `$expr`; not below `$match` outside `$expr`) MongoDB reads a text that starts with `$` as a field path or variable, so
  a bound text starting with `$` is rejected there. Write `{"$literal": {"$param": "x"}}` to bind it as a plain value.

**Injection.** Values are safe in placeholders. The JSON text itself is not protected against being built from process
data: the connector cannot tell literal text from text produced by an expression, so JSON-valued inputs must never be
built by string interpolation (`{"name": "${name}"}`): a value such as `x", "age": {"$gt": 0}` changes the query. The
server-side JavaScript and write-stage policy above is checked on the final query and blocks `$where`-style abuse even
then, but operators such as `$gt` still get through. The delegates enforce the rule: a JSON-valued field that is not
literal text must yield a map, list or Spin value, and JSON text taken from an expression is rejected. A map, list or
Spin value is the query structure itself and is trusted, so do not fill it from untrusted data either.

### Result shapes

| Format | Value |
|---|---|
| `LIST` (default) | list of documents (maps); an empty result is an empty list |
| `SINGLE_DOCUMENT` | the document (a map); zero documents fail unless `allowEmpty` (then `null`), several documents always fail |

More documents than the limit (`maxDocuments`, default 1000, `0` none) fail unless `truncate` is `true` (then the first
documents are returned with `truncated=true`). `emptyResultErrorCode` raises a BPMN error with that code on an empty
result (catch it with an error boundary event); it takes precedence over `allowEmpty`.

### Result types

`ObjectId` becomes its hex string, dates `Instant`, `Decimal128` `BigDecimal` (never a double), 32-bit integers
`Integer`, 64-bit `Long`, doubles `Double`, binary subtype 4 (standard UUID, 16 bytes) `UUID`, every other binary
(including legacy UUID subtype 3) `byte[]`, documents `LinkedHashMap`, arrays `ArrayList`. A BSON type with no mapping
fails loudly. Documents are `LinkedHashMap`s, so the variables serialize with the default Java serialization. With
`resultAs: json` the value is Spin JSON (needs `operaton-spin-core` and the Jackson data format); decimals are then
strings by default (`decimalsAsStrings: true`), because Spin's JSON parser reads numbers as double.

### Inputs

Inputs of every operation:

| Input | Default | Meaning |
|---|---|---|
| `collection` | required | Collection name. |
| `connection` | `default` | Name of the connection. |
| `database` | connection's database | Database of this call. |
| `parameters` | | Map of `$param` values. |
| `timeout` | connection `default-timeout` | Seconds, client-side limit of the call; `0` none. |

Per operation:

| Operation | Input | Default | Meaning |
|---|---|---|---|
| find | `filter` | all documents | Query document. A `filter` that is present but null fails. |
| find | `projection`, `sort` | | Documents. |
| find | `skip` | | Documents to skip. |
| find, aggregate | `maxDocuments` | connection `default-max-documents` | Document limit. |
| find, aggregate | `truncate` | `false` | See "Result shapes". |
| find, aggregate | `resultFormat` | `LIST` | `LIST` or `SINGLE_DOCUMENT` (limit forced to one). |
| find, aggregate | `allowEmpty` | `false` | `SINGLE_DOCUMENT`: zero documents give `null`. |
| find, aggregate | `emptyResultErrorCode` | | An empty result throws a BPMN error with this code. |
| find, aggregate | `resultAs` | `java` | `java` or `json` (Spin JSON). |
| find, aggregate | `decimalsAsStrings` | `true` | JSON only: decimals as strings. |
| insert | `document` | | One document. Exactly one of `document` and `documents`. |
| insert | `documents` | | List of documents (not empty). |
| insert | `ordered` | `true` | `documents` only: stop at the first failure. |
| update | `filter` | required | Which documents; `{}` for all. |
| update | `update` | required | Update document or update pipeline. |
| update | `upsert` | `false` | Insert when nothing matches. |
| update | `many` | `false` | `true`: update every match, else the first. |
| update | `arrayFilters` | | List of filter documents for `$[identifier]`. |
| delete | `filter` | required | Which documents; `{}` for all. |
| delete | `many` | `false` | `true`: delete every match, else the first. |
| aggregate | `pipeline` | required | List of stages. |
| count | `filter` | all documents | Query document. A `filter` that is present but null fails. |
| count | `estimated` | `false` | `true`: count from collection metadata (fast, no `filter`). |

An input that the operation does not read fails the call.

### Outputs

| Operation | Outputs |
|---|---|
| find, aggregate | `result`, `count` (documents in `result`), `truncated` |
| insert | `insertedId` (first), `insertedIds`, `insertedCount` |
| update | `matchedCount`, `modifiedCount`, `upsertedId` (`null` when nothing was inserted) |
| delete | `deletedCount` |
| count | `count` |

### Errors

Every failure is thrown as `MongoConnectorException` (a `RuntimeException`) and reaches the engine as an incident
(or a failed job to retry). Invalid input fails the same way and names the input. A MongoDB error keeps the driver
exception as its cause and the message includes the server error code and the driver's message (which can quote
values, for example a duplicate key) and names the connection, database and collection; it never contains the
connection URI or passwords. A BPMN error is thrown only when `emptyResultErrorCode` is set and the result is empty.

## Configuration

Spring Boot properties, prefix `operaton.extensions.connector.mongodb` (`MongoConnectionProperties` in plain Java).

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Enable the auto-configuration. |
| `connections.<name>.uri` | string | | Connection string, `mongodb://` or `mongodb+srv://`; the connector builds a client. |
| `connections.<name>.bean-name` | string | | Use an existing Spring `MongoClient` bean instead (explicit; no bean is reachable unless named here). |
| `connections.<name>.username` / `.password` | string | | Credentials when not in the URI; give both or neither, and not together with credentials in the URI. |
| `connections.<name>.auth-source` | string | URI's `authSource`, else `admin` | Database that holds the user. |
| `connections.<name>.database` | string | URI's database | Default database of the calls. |
| `connections.<name>.tls` | boolean | as in the URI | `true`/`false` forces TLS on or off. |
| `connections.<name>.tls-ca-file` | path | JVM trust store | PEM file with the CA certificate(s); replaces the trust store. |
| `connections.<name>.tls-allow-invalid-hostnames` | boolean | `false` | Skip the host name check; weakens TLS, leave off in production. |
| `connections.<name>.max-pool-size` / `.min-pool-size` | int | driver default | Pool sizes. |
| `connections.<name>.connect-timeout` / `.socket-timeout` | duration | driver default | Timeouts. |
| `connections.<name>.server-selection-timeout` | duration | `30s` (driver) | Wait for a suitable server. |
| `connections.<name>.application-name` | string | | Reported to the server. |
| `connections.<name>.default-max-documents` | int | `1000` | Document limit of find and aggregate when a call sets none; `0` none. |
| `connections.<name>.default-timeout` | duration | `30s` | Client-side time limit of a call when it sets none; `0` none. |
| `connections.<name>.allow-server-side-javascript` | boolean | `false` | Permit `$where`, `$function`, `$accumulator`. |
| `connections.<name>.allow-write-stages` | boolean | `false` | Permit `$out`, `$merge` in `mongodb-aggregate`. |

Exactly one of `uri` and `bean-name` per connection; invalid settings stop the startup. With `bean-name`, only
`database`, the two `default-*` limits and the two `allow-*` flags apply: any property that would configure the client
(`username`, `password`, `auth-source`, `tls`, `tls-ca-file`, `tls-allow-invalid-hostnames`, pool sizes, timeouts,
`application-name`) fails the startup instead of being ignored. The connection used by a call is its `connection`
input, default `default`.

**Secrets.** Keep credentials in the engine or environment configuration (environment variables, a secret store), not
in the model. The connector never logs the URI or password and its `toString` hides both; the only log line names the
connection and database. Every network call has an explicit time limit: `default-timeout` per call (client-side
operation timeout) and `server-selection-timeout`, `connect-timeout`, `socket-timeout` for the client.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

The tests run against MongoDB 8 and 7 (Testcontainers) with the 5.x Java driver.

## Example

[`example/`](example/): an order-intake process looks up a customer in a MongoDB business database, checks the credit
limit, stores the order idempotently and recomputes the customer's statistics, with PostgreSQL holding the engine
database.

```bash
cd connectors/mongodb                                 # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit http://localhost:8080 (demo / demo)
./mvnw verify                                         # extension tests and Testcontainers end-to-end tests of the example
```

## Development

```bash
cd connectors/mongodb   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                 # needs Docker for the MongoDB tests
./mvnw -B -pl mongodb-connector -am verify -Doperaton.version=2.1.6
```

Tests: converter and registry unit tests, every operation against real MongoDB 8 and 7 (Testcontainers), TLS against a
real server, engine tests with `ProcessEngineExtension` (connectors, delegates, injection and null-filter failures),
a Spring Boot starter test.

Design notes and best-guess decisions:

- Fresh implementation; nothing ported.
- The Connect SPI creates connectors with `ServiceLoader`, so they cannot receive configuration. `MongoConnectors` is
  the one static, thread-safe holder, keyed by engine name, filled by `MongoConnectorPlugin`.
- Clients are created by the plugin and live until `plugin.close()` (Spring: bean destroy). The engine has no hook for
  closing plugins.
- `resultFormat`/`maxDocuments` fail loudly instead of truncating silently; `allowEmpty` and `truncate` are explicit
  opt-ins.
- Known limits, with mitigations:
  - the JSON inputs of the connector can be an expression (the SPI cannot tell), so build JSON in the model, not from
    process data; the delegates reject it, and the connector path still checks the JavaScript and write-stage policy;
  - no multi-document transactions: write idempotently (see "Write semantics");
  - no change streams or inbound triggers: start processes from a message of the system that writes to MongoDB;
  - the connector does not retry a failed call: use the job's retry configuration.

# OpenSearch connector

Index, get, update, delete, search and bulk-index documents in OpenSearch from BPMN service tasks, with query results
mapped to process variables.

## When to use

Use it when a process needs to store or find documents in an OpenSearch index: save a ticket or an order as a
searchable document, look a document up by id, change a field, remove documents, or run a full-text query (the OpenSearch
query DSL, written as JSON) and continue with the hits, the total or an aggregation. Values from the process are passed
as typed **`{"$param": "name"}` placeholders** that are bound after the JSON is parsed, never concatenated into the JSON
text.

Connector ids: `opensearch-index`, `opensearch-get`, `opensearch-update`, `opensearch-delete`, `opensearch-search`,
`opensearch-bulk`.

Do not use it for the engine's own history (use the [history-opensearch plugin](../../plugins/history-opensearch/),
which writes after the engine transaction commits), for bulk data movement or large exports (results become process
variables; one search returns at most `max-size` hits, default 10 000, 10 by default), for scrolling or deep paging
(`from` + `size` is limited by the index's `max_result_window`), for managing indices, mappings or templates (create
them with your deployment tooling), or as an inbound trigger (it only runs operations a process step asks for).

### Write semantics

OpenSearch writes are **not part of the engine transaction**. Each call writes and is acknowledged at once.

- If a later step fails, the engine rolls back, but what OpenSearch already stored stays.
- A job retry, or a retry after an incident, runs the step again with the same inputs. The connector gives
  at-least-once behaviour. Which operations are safe to run again:

  | Operation | Run again with the same inputs |
  |---|---|
  | `opensearch-index` with `id` | safe (replaces the document with the same content; the version grows) |
  | `opensearch-index` without `id` | stores **a second document**: give it an id |
  | `opensearch-index` with `createOnly` | the second run fails with status 409: use it to detect a repeat, not to retry |
  | `opensearch-update` with `document` | safe |
  | `opensearch-update` with a `script` | safe only if the script is (`+= 1` is not) |
  | `opensearch-delete` | safe (`not_found` is a result, not an error) |
  | `opensearch-bulk` `index` with `idField` | safe |
  | `opensearch-bulk` `create`, or without `idField` | `create` fails the second time, no `idField` stores duplicates |

- A call that fails is never reported as an empty success: it throws `OpenSearchConnectorException` (an incident,
  unless a retry handles it). The message carries the HTTP status and OpenSearch's error type and reason.
- The connector does not retry a failed request itself (a write may have been applied); it only moves on to the next
  configured URI when a connection could not be established at all. Use the job's retry configuration.
- A write is visible to search after the next index refresh (about a second). Set `refresh` to `true` or `wait_for`,
  per connection or per call, when the next step searches for what the previous one wrote.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.opensearch</groupId>
  <artifactId>opensearch-connector</artifactId>
  <version>0.2.1</version>
</dependency>
```

You also need the Operaton Connect plugin (`operaton-engine-plugin-connect`); `resultAs: json` additionally needs the
Spin JSON plugin and the Jackson data format. The connector talks to OpenSearch with the JDK's HTTP client and uses the
Jackson 2 that the engine brings (`provided`); it adds no other dependency.

Register the plugin in `processEnginePlugins` (after `ConnectProcessEnginePlugin`):

```java
OpenSearchConnectionProperties tickets = new OpenSearchConnectionProperties();
tickets.setUris(List.of("https://search.example.org:9200"));
tickets.setUsername("app");
tickets.setPassword(secret);
tickets.setDefaultIndex("tickets");

OpenSearchConnectorPlugin plugin = new OpenSearchConnectorPlugin();
plugin.setConnections(Map.of("default", tickets));
configuration.getProcessEnginePlugins().add(plugin);
```

Call `plugin.close()` after closing the engine. Spring Boot: add the starter and configure the connections in
`application.yaml`; the plugin is registered for you.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.opensearch</groupId>
  <artifactId>opensearch-connector-spring-boot-starter</artifactId>
  <version>0.2.1</version>
</dependency>
```

## Usage

A connector is a service task with `operaton:connector`. A search that mapped the hits and the total to variables:

```xml
<bpmn:serviceTask id="findOpen" name="Find open tickets of the customer">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>opensearch-search</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="index">tickets</operaton:inputParameter>
        <operaton:inputParameter name="query">{"bool": {"filter": [
          {"term": {"customerId.keyword": {"$param": "customerId"}}},
          {"term": {"status.keyword": "OPEN"}}]}}</operaton:inputParameter>
        <operaton:inputParameter name="sort">[{"createdAt": "desc"}]</operaton:inputParameter>
        <operaton:inputParameter name="size">20</operaton:inputParameter>
        <operaton:inputParameter name="customerId">${customerId}</operaton:inputParameter>
        <operaton:outputParameter name="tickets">${result}</operaton:outputParameter>
        <operaton:outputParameter name="ticketCount">${total}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

### Index, get, update, delete

```xml
<!-- store a document under a known id; a repeat replaces it with the same content -->
<operaton:connectorId>opensearch-index</operaton:connectorId>
<operaton:inputParameter name="id">${ticketId}</operaton:inputParameter>
<operaton:inputParameter name="document">{"subject": {"$param": "subject"}, "status": "OPEN"}</operaton:inputParameter>
<operaton:inputParameter name="subject">${subject}</operaton:inputParameter>

<!-- read it back: ${result} is the document as a map, ${found} says whether it exists -->
<operaton:connectorId>opensearch-get</operaton:connectorId>
<operaton:inputParameter name="id">${ticketId}</operaton:inputParameter>
<operaton:outputParameter name="ticket">${result}</operaton:outputParameter>

<!-- merge fields into it (or run a script) -->
<operaton:connectorId>opensearch-update</operaton:connectorId>
<operaton:inputParameter name="id">${ticketId}</operaton:inputParameter>
<operaton:inputParameter name="document">{"status": "CLOSED"}</operaton:inputParameter>

<!-- delete one document by id, or every match of a query -->
<operaton:connectorId>opensearch-delete</operaton:connectorId>
<operaton:inputParameter name="query">{"term": {"status.keyword": "CLOSED"}}</operaton:inputParameter>
```

### Bulk

`opensearch-bulk` sends a list of documents in batches (`batchSize`, default 500). With `idField`, the value of that
field in each document is its id, so the call can be repeated. It validates every document before it sends the first
batch. With `failOnError` (the default) the call stops after the first batch that has a rejected document and fails,
naming how many documents were written, how many were not sent and the first failure; with `failOnError: false` every
batch is sent and the rejections are returned in `failures`. A transport failure in the middle names how many documents
earlier batches had written. A bulk is not transactional, and the documents of an aborted bulk become searchable at the
next index refresh (the `refresh` input applies to the last batch).

```xml
<operaton:connectorId>opensearch-bulk</operaton:connectorId>
<operaton:inputParameter name="documents">${orders}</operaton:inputParameter>   <!-- a list of maps, or JSON text -->
<operaton:inputParameter name="idField">orderId</operaton:inputParameter>
<operaton:outputParameter name="stored">${indexed}</operaton:outputParameter>
```

### `$param` placeholders

JSON inputs (`document`, `documents`, `query`, `sort`, `aggregations`, `script`, `upsert`) may contain
`{"$param": "name"}` objects. Each is replaced by the value of the input or entry of the `parameters` map called
`name`, as a JSON value: a text stays one JSON string whatever it contains, a map or list becomes an object or array.
A value can therefore not add a clause to a query or end a string early. A name without a value fails the call. Every
input that is not a connector input (here `customerId`, `subject`) is a placeholder value and must be named by a
`$param` of the call: an input that no operation reads and no `$param` refers to (`createonly`, `refrsh`) is a
misspelt input and fails the call. The optional `parameters` map adds placeholder values that need no reference.

JSON text must be one complete JSON value: trailing text and duplicate keys in an object fail the call. A `document`
that comes from a process variable is scanned for placeholders as well, so a stored object whose only key is `$param`
cannot be written. In a `script`, use `$param` only under `params`; a placeholder in the Painless `source` puts outside
text into the script.

Do not build JSON by pasting process data into the text (`{"term": {"id": "${id}"}}`): the connector cannot tell an
expression result from a literal, so use placeholders for anything that comes from outside the model.

### Result shapes

`opensearch-search` `resultFormat`:

| Format | `result` |
|---|---|
| `DOCUMENTS` (default) | a list of the documents (`_source`), each a map; `includeId: true` adds `_id` to each |
| `HITS` | a list of maps with `id`, `index`, `score`, `source` |
| `SINGLE_DOCUMENT` | the one document as a map; no hit fails unless `allowEmpty` (then `null`); more than one match always fails |

`resultAs: json` returns `result` (and `aggregations`) of `opensearch-get` and `opensearch-search` as a Spin JSON value
instead of maps and lists, for `S(result).prop(..)` and JSON path expressions.

### Inputs

Common: `connection` (name; default `default`, or the only connection), `index` (default: the connection's
`default-index`), `parameters` (placeholder values).

| Connector | Inputs |
|---|---|
| `opensearch-index` | `document` (required), `id`, `createOnly`, `routing`, `refresh` |
| `opensearch-get` | `id` (required), `sourceIncludes`, `sourceExcludes` (comma separated or list), `allowMissing`, `resultAs`, `routing` |
| `opensearch-update` | `id` (required), exactly one of `document` (merged) or `script`, `upsert`, `docAsUpsert`, `retryOnConflict`, `routing`, `refresh` |
| `opensearch-delete` | exactly one of `id` or `query` (`{"match_all": {}}` must be written out), `proceedOnConflicts`, `ignoreUnavailable`, `routing`, `refresh` |
| `opensearch-search` | `query` (default match all), `sort` (JSON array, a sort object, or `field` / `field:desc`), `from`, `size`, `sourceIncludes`, `sourceExcludes`, `aggregations`, `resultFormat`, `resultAs`, `includeId`, `allowEmpty`, `ignoreUnavailable`, `routing` |
| `opensearch-bulk` | `documents` (required), `action` (`index` or `create`), `idField`, `batchSize`, `failOnError`, `routing`, `refresh` |

`index` of the writing operations (and `opensearch-get`) names exactly one index; an alias that points to one index
works. `opensearch-search` and delete by query accept a list (`a,b`), a pattern (`logs-*`) or an alias. A search
or a delete by query on an index that does not exist yet fails (status 404, `index_not_found_exception`); set
`ignoreUnavailable: true` to treat it as an index without documents, as the first step of a process that creates the index
with its first write does. An input that the connector does not read fails the call instead of being ignored.

### Outputs

| Connector | Outputs |
|---|---|
| `opensearch-index` | `id`, `index`, `result` (`created` or `updated`), `version`, `seqNo`, `primaryTerm` |
| `opensearch-get` | `found`, `result` (map or `null`), `id`, `version`, `seqNo`, `primaryTerm` (`null` when not found) |
| `opensearch-update` | `id`, `result` (`updated`, `created` or `noop`), `version`, `seqNo`, `primaryTerm` |
| `opensearch-delete` | `result` (`deleted` or `not_found`), `deleted` (count), `total` and `versionConflicts` (by query only) |
| `opensearch-search` | `result`, `total` (all matches, not the page), `totalRelation` (`eq`), `count` (hits returned), `took` (ms), `aggregations` (map or `null`) |
| `opensearch-bulk` | `indexed`, `failed`, `failures` (list of `position`, `id`, `status`, `error`), `ids` (in the order of the documents) |

### Errors

Every failure is an `OpenSearchConnectorException`: invalid inputs (the message names the input), a missing document
(`opensearch-get`, status 404), a version conflict (status 409), an invalid query (status 400, with OpenSearch's
reason), a timeout, an unreachable cluster. `getStatus()` is the HTTP status, `0` when there was none. The message
names the connection and the endpoint and never contains credentials. For a failure OpenSearch reports it carries
OpenSearch's error type and reason, which can quote a value of the request (a field that failed to parse, for example),
and the `failures` of a bulk carry the same text.

The connector throws no BPMN error and defines no error code: a failed call is a failed job, so it ends as an incident
once the retries are used up, and an error boundary event on the task does not catch it. React with the job's retry
configuration, or model the outcome as data (`allowMissing`, `allowEmpty`, `failOnError: false`).

A call that runs into `request-timeout` fails on the client side only: OpenSearch may still be working on a
`_delete_by_query` or a bulk, and the retry of the job then runs it again next to it. Raise `request-timeout` for slow
bulk loads and delete by query, and keep those calls repeatable.

An id or an index name with a `.` or `..` part between `/` (`..`, `x/..`, `a/./b`) is rejected before any request and
with a message that does not repeat it: a proxy in front of the cluster that decodes `%2F` would resolve it and change
the path of the request. Every other id stays legal and is sent as one percent-encoded path segment: `/`, `,`, a
leading or later `_` (`tenant/_default`), control characters and Unicode. A bulk `idField` value goes into the request
body and only has the length limit below.

An id longer than 512 bytes (UTF-8), the most OpenSearch accepts, is rejected before any request, in every operation
that takes one (and for an `idField` of a bulk), so that a text output never carries more than that.

An id or an index name of `.` or `..` is rejected: a proxy in front of the cluster would resolve it and change the path
of the request.

A search never returns a partial result: it fails when a shard fails or the search times out.

## Configuration

Per connection, under `operaton.extensions.connector.opensearch.connections.<name>` (Spring Boot) or as
`OpenSearchConnectionProperties` (plain engine):

| Property | Default | Meaning |
|---|---|---|
| `operaton.extensions.connector.opensearch.enabled` | `true` | Registers the plugin (Spring Boot starter). |
| `…connections.<name>.uris` | required | Endpoints, `http://host:9200` or `https://host:9200`; requests rotate over them and skip one that cannot be reached. No credentials in the URI. |
| `…username`, `…password` | none | Basic authentication. |
| `…default-index` | none | Index used when a call gives none. |
| `…refresh` | `false` | When a write is visible to search: `false`, `true`, `wait_for`. A call can override it. |
| `…default-size` | `10` | Hits returned by a search that sets no `size`. |
| `…max-size` | `10000` | Largest `size` a search may ask for; more fails. |
| `…connect-timeout` | `5s` | Time to establish a connection. |
| `…request-timeout` | `30s` | Time limit of one request. |
| `…max-response-bytes` | `16777216` (16 MiB) | Largest answer of one request, in bytes; valid `1` to `2147483638`. A larger answer fails the call; a large `size` or `max-size` may need a higher value. |
| `…trust-store`, `…trust-store-password`, `…trust-store-type` | JVM trust, `PKCS12` | Trust store with the cluster's CA for `https`. |
| `…key-store`, `…key-store-password`, `…key-store-type` | none, `PKCS12` | Client certificate for mutual TLS. |
| `…insecure-skip-verify` | `false` | Turns certificate and host name checks off (logs a warning); for local experiments only. |
| `…allow-insecure-http` | `false` | Allows `http://` URIs for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only, so credentials and data do not travel in clear text. Only `http` and `https` are accepted either way. Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |

TLS settings need an `https` URI: with only `http` URIs they would be ignored, so the connection is rejected. Basic
credentials sent to an `http` URI are in clear text; the connector logs a warning. A `connections` section that is
missing or empty does not stop the application from starting; the first call that needs a connection fails.

A call that names no `connection` uses the connection `default`, or the only one when there is just one.

**Secrets.** Keep credentials in the engine or environment configuration (environment variables, a secret store), not
in the model. The connector never logs credentials, and its `toString` and error messages do not contain them. Only
basic authentication is supported; API-key authentication is not.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against OpenSearch 2.19.1 (Testcontainers) only. Other OpenSearch versions and Elasticsearch are not
tested and not claimed.

## Example

[`example/`](example/): a ticket-intake process looks for an open ticket of the same customer with a similar subject,
counts a mention on it or stores a new ticket, and counts the open tickets by priority with an aggregation, with
PostgreSQL holding the engine database and OpenSearch the tickets.

```bash
cd connectors/opensearch                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit http://localhost:8080 (demo / demo)
./mvnw verify                                         # extension tests and Testcontainers end-to-end tests of the example
```

## Development

```bash
cd connectors/opensearch   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                          # needs Docker
./mvnw -B -pl opensearch-connector -am verify -Doperaton.version=2.1.6
```

Tests: placeholder and input unit tests, the REST client against a stub HTTP server (authentication, error mapping,
failover, no retry of a failed request), registry validation, every operation against a real single-node OpenSearch 2.19
(Testcontainers: the request that is sent, the mapped answer, conflicts, missing documents, invalid queries, injection
attempts, batching), engine tests with `ProcessEngineExtension` running every connector from BPMN, a Spring Boot
starter test. The test container keeps its data in memory (`tmpfs`) and its heap at 512 MB.

Design notes and best-guess decisions:

- Fresh implementation; nothing ported. The connector uses the JDK HTTP client and Jackson (which the engine provides)
  instead of the OpenSearch Java client, so that it adds no HTTP stack, no second Jackson and no dependency to the
  engine's class path; the [history-opensearch plugin](../../plugins/history-opensearch/) makes the same choice.
- The Connect SPI creates connectors with `ServiceLoader`, so they cannot receive configuration. `OpenSearchConnectors`
  is the one static, thread-safe holder, keyed by engine name, filled by `OpenSearchConnectorPlugin`.
- No delegates (the other connectors with operations offer `JavaDelegate`s as well): the connector ids cover the use,
  and a delegate can be written in a few lines over `OpenSearchOperations` when a model needs one.
- Fail loudly instead of defaulting: a missing document, a `SINGLE_DOCUMENT` that matches nothing or several, a `size`
  over `max-size`, an unknown input, a rejected bulk document and a partial search are errors, each with an explicit
  opt-in (`allowMissing`, `allowEmpty`, `failOnError: false`) where a caller may want the outcome as data.
- `opensearch-delete` by query needs the query written out, so that an empty variable cannot delete every document.
- `_delete_by_query` only knows a boolean refresh; `wait_for` is mapped to `true`.
- The connector does not create indices or mappings: the first write creates the index with dynamic mapping. Create
  an index with the mapping you need before the first write when text fields should be exact (`keyword`).
- Known limits, with mitigations: no scroll or `search_after` (use `from`/`size` within `max_result_window`, or an
  aggregation); no multi-document transactions (write idempotently, see "Write semantics"); JSON inputs of the
  connector can be an expression (the SPI cannot tell), so use `$param` placeholders for outside data.

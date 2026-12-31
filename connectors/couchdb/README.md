# Apache CouchDB connector

Create, read, update, delete and query (Mango and views) documents in Apache CouchDB from BPMN service tasks, with
revision conflicts mapped to BPMN errors.

## When to use

Use it when a process keeps its business documents in CouchDB: store an inspection, an order or a case file as a JSON
document, read it back by id, write a new revision of it with the revision the process read, delete it, write many
documents in one request, find documents with a Mango selector, or read a view of a design document. CouchDB's
optimistic concurrency is part of the model: an update names the revision it is based on, and when someone else wrote
the document in between, the call ends with a **BPMN error** (`conflictErrorCode`) that an error boundary event catches,
so the process can reload, let a person review the change and try again. Values from the process are passed as typed
**`{"$param": "name"}` placeholders** that are bound after the JSON is parsed, never concatenated into the JSON text.

Writes are **not part of the engine transaction**: a rollback of the engine does not undo what CouchDB stored, and a
retried job runs the call again (at-least-once). A revision-based `couchdb-put` or `couchdb-delete` turns a repeat into
a conflict, a `couchdb-put` without `id` stores a second document, and the reads are safe to repeat; see
[Write semantics](#write-semantics) for every operation.

Connector ids: `couchdb-get`, `couchdb-put`, `couchdb-delete`, `couchdb-bulk`, `couchdb-find`, `couchdb-view`.

Do not use it for bulk data movement, replication or exports (results become process variables; one query returns at
most `max-limit` documents (default 10 000; `default-limit` is 25)), for managing databases, design documents, indexes, users or
security objects (create them with your deployment tooling; ids starting with `_` are refused), for attachments, for the
`_changes` feed or as an inbound trigger (it only runs operations a process step asks for), or for PouchDB or IBM
Cloudant specifics (not tested, see Compatibility).

### Write semantics

CouchDB writes are **not part of the engine transaction**. Each call writes and is acknowledged at once.

- If a later step fails, the engine rolls back, but what CouchDB already stored stays.
- A job retry, or a retry after an incident, runs the step again with the same inputs. The connector gives
  at-least-once behaviour, and CouchDB's revisions make most repeats visible:

  | Operation | Run again with the same inputs |
  |---|---|
  | `couchdb-put` with `id` and `rev` | the second run is a **conflict** (the revision it names is no longer current): the BPMN error of `conflictErrorCode`, or a failure with status 409 |
  | `couchdb-put` with `id`, no `rev` (create) | the second run is a conflict: the document already exists |
  | `couchdb-put` without `id` | stores **a second document** under a new server-generated id: give it an id |
  | `couchdb-delete` | the second run finds the document deleted: a failure with status 404, or `deleted: false` with `allowMissing` |
  | `couchdb-bulk` | documents with `_id` (with or without `_rev`) conflict on the second run; documents without `_id` are stored twice |
  | `couchdb-get`, `couchdb-find`, `couchdb-view` | safe (read only) |

  Where a step must be repeatable without a conflict, make the step after the write the one that can fail, or read the
  current revision again before the write (as the example does after a conflict).
- `couchdb-put` replaces the whole document: fields that are not in `document` are gone in the new revision. Read the
  document, change it and write it back with its revision when other fields must stay.
- A call that fails is never reported as an empty success: it throws `CouchDbConnectorException` (an incident, unless a
  retry handles it), or the BPMN error of `conflictErrorCode` for a revision conflict. The message carries the HTTP
  status and CouchDB's `error` and `reason`.
- A write that CouchDB answers with **202 Accepted** (on a cluster: the write quorum was not met, the revision is not
  confirmed as stored) fails the call with status 202 instead of reporting a revision; the write may still be applied,
  so read the document before the retry.
- The connector does not retry a failed request itself (a write may have been applied). Use the job's retry
  configuration.
- After CouchDB confirmed a write, an answer the connector cannot read (no `rev` in it, for example) is logged as a
  warning and the outputs it cannot fill are left `null`, instead of failing the call and having the job write a second
  time. The outputs that can be unset are `id` and `rev` of `couchdb-put`, `rev` of `couchdb-delete`, and `written`,
  `failed`, `failures`, `conflicts` and `results` of `couchdb-bulk` (all five together, when the answer is not one
  result per document). A step that reads these outputs must accept `null`.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.couchdb</groupId>
  <artifactId>couchdb-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

You also need the Operaton Connect plugin (`operaton-engine-plugin-connect`); `resultAs: json` additionally needs the
Spin JSON plugin and the Jackson data format. The connector talks to CouchDB with the JDK's HTTP client and uses the
Jackson 2 that the engine brings (`provided`); it adds no other dependency.

Register the plugin in `processEnginePlugins` (after `ConnectProcessEnginePlugin`):

```java
CouchDbConnectionProperties inspections = new CouchDbConnectionProperties();
inspections.setUrl("https://couch.example.org:6984");
inspections.setUsername("app");
inspections.setPassword(secret);
inspections.setDefaultDatabase("inspections");

CouchDbConnectorPlugin plugin = new CouchDbConnectorPlugin();
plugin.setConnections(Map.of("default", inspections));
configuration.getProcessEnginePlugins().add(plugin);
```

Call `plugin.close()` after closing the engine.

**Spring Boot**: add the starter (the Operaton Connect plugin, `operaton-engine-plugin-connect`, must be on the
classpath as well; the example module adds it) and configure the connections in `application.yaml` (see
[Configuration](#configuration)); the plugin is registered for you. Set
`operaton.extensions.connector.couchdb.enabled=false` to switch it off.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.couchdb</groupId>
  <artifactId>couchdb-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      couchdb:
        connections:
          default:
            url: https://couch.example.org:6984
            username: app
            password: ${COUCHDB_PASSWORD}
            default-database: inspections
```

**Shared engine / distribution**: put `couchdb-connector-VERSION.jar` into the engine's `lib/` folder and register the
plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe the connections map, so
register a small subclass whose constructor builds the connections, reading the secret from the environment:

```java
public class EnvCouchDbConnectorPlugin extends CouchDbConnectorPlugin {
    public EnvCouchDbConnectorPlugin() {
        CouchDbConnectionProperties couch = new CouchDbConnectionProperties();
        couch.setUrl(System.getenv("COUCHDB_URL"));
        couch.setUsername(System.getenv("COUCHDB_USERNAME"));
        couch.setPassword(System.getenv("COUCHDB_PASSWORD"));
        couch.setDefaultDatabase("inspections");
        setConnections(Map.of("default", couch));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvCouchDbConnectorPlugin</class>
</plugin>
```

This is covered by `CouchDbSharedEnginePluginTest`. A shared engine has no hook that closes the plugin when the engine
stops: the HTTP clients stay open until the JVM exits (the JDK client holds no non-daemon thread), unless your own code
calls `close()` on the plugin, which is the same instance the engine holds.

## Usage

A connector is a service task with `operaton:connector`. URL, user name and password are configuration only; there are
no inputs for them. A process author can reach only the CouchDB servers configured as connections, by name, with that
connection's credentials; the model cannot choose a host, a URL or credentials.

The next example closes an inspection with the revision the process read and maps a conflict to a BPMN error:

```xml
<bpmn:error id="inspectionChanged" errorCode="INSPECTION_CHANGED"/>

<bpmn:serviceTask id="closeInspection" name="Close inspection">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>couchdb-put</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="id">${inspectionId}</operaton:inputParameter>
        <operaton:inputParameter name="rev">${inspectionRev}</operaton:inputParameter>
        <operaton:inputParameter name="document">{"site": {"$param": "site"}, "status": "CLOSED"}</operaton:inputParameter>
        <operaton:inputParameter name="site">${site}</operaton:inputParameter>
        <operaton:inputParameter name="conflictErrorCode">INSPECTION_CHANGED</operaton:inputParameter>
        <operaton:outputParameter name="inspectionRev">${rev}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:boundaryEvent id="changed" attachedToRef="closeInspection">
  <bpmn:errorEventDefinition errorRef="inspectionChanged" operaton:errorMessageVariable="conflictMessage"/>
</bpmn:boundaryEvent>
```

### Get, put, delete

```xml
<!-- read a document: ${result} is the document as a map (with _id and _rev), ${rev} its revision -->
<operaton:connectorId>couchdb-get</operaton:connectorId>
<operaton:inputParameter name="id">${inspectionId}</operaton:inputParameter>
<operaton:outputParameter name="inspection">${result}</operaton:outputParameter>
<operaton:outputParameter name="inspectionRev">${rev}</operaton:outputParameter>

<!-- create a document under a known id (no rev): a second create of the same id is a conflict -->
<operaton:connectorId>couchdb-put</operaton:connectorId>
<operaton:inputParameter name="id">${inspectionId}</operaton:inputParameter>
<operaton:inputParameter name="document">{"site": {"$param": "site"}, "status": "OPEN"}</operaton:inputParameter>
<operaton:inputParameter name="site">${site}</operaton:inputParameter>

<!-- delete the revision the process read -->
<operaton:connectorId>couchdb-delete</operaton:connectorId>
<operaton:inputParameter name="id">${inspectionId}</operaton:inputParameter>
<operaton:inputParameter name="rev">${inspectionRev}</operaton:inputParameter>
```

`couchdb-put` takes the id and revision from `id` and `rev`, or from `_id` and `_rev` in `document`; when both are given
they must agree. A document with `_deleted` is refused (use `couchdb-delete`). `couchdb-get` with `rev` reads that
revision while CouchDB still keeps it.

### Conflicts

A revision conflict (HTTP 409: the document changed since the revision was read, or a create of an id that exists) is:

- with `conflictErrorCode` set (on `couchdb-put` and `couchdb-delete`): a `BpmnError` with that code and a message that
  names the document, the database and the revision. An error boundary event or an error event subprocess with that
  code catches it; `operaton:errorMessageVariable` receives the message. **Model a catching event for the code:** the
  engine decides what a BPMN error that nothing catches does (no incident is raised for it by the connector).
- without `conflictErrorCode`: a `CouchDbConnectorException` with status 409, like every other failure.

`couchdb-bulk` reports conflicts as data instead (see below), since one request can mix written and conflicting
documents.

### Bulk

`couchdb-bulk` writes a list of documents in one `_bulk_docs` request (at most 10 000). A document with `_id` and `_rev`
updates that revision, one with `_id` only creates it, one without `_id` gets a server-generated id, and one with
`"_deleted": true` and its `_rev` deletes it. Every document is checked before the request is sent. CouchDB answers per
document: with `failOnError` (the default) a rejected document fails the call, naming how many documents were written,
how many conflicts there were and the first failure (the written documents stay written); with `failOnError: false` the
call succeeds and returns the rejections in `failures` and the conflicting ids in `conflicts`.

```xml
<operaton:connectorId>couchdb-bulk</operaton:connectorId>
<operaton:inputParameter name="documents">${followUps}</operaton:inputParameter>   <!-- a list of maps, or JSON text -->
<operaton:inputParameter name="failOnError">false</operaton:inputParameter>
<operaton:outputParameter name="writtenCount">${written}</operaton:outputParameter>
<operaton:outputParameter name="conflictingIds">${conflicts}</operaton:outputParameter>
```

### Find (Mango)

```xml
<operaton:connectorId>couchdb-find</operaton:connectorId>
<operaton:inputParameter name="selector">{"site": {"$param": "site"}, "status": "OPEN"}</operaton:inputParameter>
<operaton:inputParameter name="fields">_id, inspector</operaton:inputParameter>
<operaton:inputParameter name="sort">due</operaton:inputParameter>
<operaton:inputParameter name="limit">10</operaton:inputParameter>
<operaton:inputParameter name="site">${site}</operaton:inputParameter>
<operaton:outputParameter name="openInspections">${result}</operaton:outputParameter>
<operaton:outputParameter name="more">${hasMore}</operaton:outputParameter>
```

`selector` is required (`{}` matches every document and must be written out, so that an empty variable cannot select
everything). `limit` defaults to the connection's `default-limit` and may not exceed `max-limit`; `hasMore` says whether
there are more matches after this page (the connector asks for one more document than `limit`). Page with `skip`.
`sort` is a JSON array as CouchDB takes it, or `field` / `field:desc`; CouchDB needs an index for a sort.
`warning` returns CouchDB's warning, for example that no index matched the selector.

`resultFormat: SINGLE_DOCUMENT` returns the one match as a map: no match fails unless `allowEmpty` (then `null`), more
than one match always fails.

### View

```xml
<operaton:connectorId>couchdb-view</operaton:connectorId>
<operaton:inputParameter name="designDoc">inspections</operaton:inputParameter>
<operaton:inputParameter name="view">by-status</operaton:inputParameter>
<operaton:inputParameter name="group">true</operaton:inputParameter>
<operaton:outputParameter name="statusCounts">${result}</operaton:outputParameter>
```

`result` is the list of rows, each a map with `id`, `key`, `value` (and `doc` with `includeDocs`). Keys are JSON values:
`key`, `keys` (a JSON array), or a range with `startKey` and `endKey`. `designDoc` is the name with or without
`_design/`.

- A key input that is `null` (an unset process variable) fails the call: it must not turn a keyed lookup into a read of
  every row. Omit the input to read without a key, or use a `$param` placeholder with a null value for a JSON `null` key.
- Text for a key is parsed as JSON, so the string `10042` is the **number** 10042 and matches a numeric key only. To
  pass a string key whatever it looks like, use `{"$param": "orderNo"}`.
- The first call on a large database makes CouchDB build the view index inside that request; it can run into
  `request-timeout` (a client-side failure, the job retries and the index keeps building). Warm the view up with a first
  call, or raise `request-timeout`.

### `$param` placeholders

JSON inputs (`document`, `documents`, `selector`, `sort`, `key`, `keys`, `startKey`, `endKey`) may contain
`{"$param": "name"}` objects. Each is replaced by the value of the input or entry of the `parameters` map called `name`,
as a JSON value: a text stays one JSON string whatever it contains, a map or list becomes an object or array. A value
can therefore not add an operator to a selector (`{"$gt": null}` sent as a site name is a string that matches nothing).
A name without a value fails the call. A placeholder value that is a map, a list or a Spin JSON value is inserted as
structure; a key starting with `$` anywhere inside it (`{"$ne": null}`, `{"$regex": ".*"}`) is a query operator and is
refused, because a value from a form or another system could otherwise widen a selector to documents the model never
meant to reach. Set `allowOperatorsInValues: true` on the call only when the value is trusted (built by the model, not
taken from outside); with it, such a value can select any document of the database the connection can read.

Every input that is not a connector input (here `site`) is a placeholder value
and must be named by a `$param` of the call: an input that no operation reads and no `$param` refers to (`alowMissing`)
is a misspelt input and fails the call, and so does a connector input that this operation does not read (`limit` on
`couchdb-get`). The optional `parameters` map adds placeholder values that need no reference. **The names of connector inputs
(`id`, `rev`, `key`, `limit`, `view`, `database`, …) cannot be placeholder names**: give such a value in the `parameters`
map. A text value is always a JSON string as a placeholder value; a `$`-prefixed key in a map, list or Spin value is
refused on `couchdb-put` and `couchdb-bulk` as well, unless `allowOperatorsInValues: true`. Values of other types (such
as a `java.util.Date`) are refused: pass ISO-8601 text.

JSON text must be one complete JSON value: trailing text and duplicate keys fail the call. Do not build JSON by pasting
process data into the text (`{"site": "${site}"}`): the connector cannot tell an expression result from a literal, so
use placeholders for anything that comes from outside the model.

### Result shapes

`resultAs: json` returns `result` of `couchdb-get`, `couchdb-find` and `couchdb-view` as a Spin JSON value instead of
maps and lists, for `S(result).prop(..)` and JSON path expressions.

Decimal numbers with more than about 15 significant digits are read as `double`, so a get, change and put round trip
can round them: store such values as text.

### Parameters

"Used by" names the connectors that read the input; "required" in the Default column means required by that connector. An input that an operation does not read fails the call.

| Input | Type | Default | Used by | Meaning |
|---|---|---|---|---|
| `connection` | text | `default`, or the only connection | all | Name of the configured connection. |
| `database` | text | the connection's `default-database` | all | Database of the call. |
| `parameters` | map | none | all | Placeholder values that need no `$param` reference. |
| `id` | text | none (`couchdb-put`: a server-generated id) | `couchdb-get` (required), `couchdb-put`, `couchdb-delete` (required) | Document id. |
| `rev` | text | none | `couchdb-get`, `couchdb-put`, `couchdb-delete` (required) | Revision that was read (`couchdb-put` update, `couchdb-delete`, `couchdb-get` of an older revision). |
| `document` | JSON object (text, map or Spin) | required | `couchdb-put` | The document to store; replaces the whole document. |
| `documents` | JSON array (text, list or Spin) | required | `couchdb-bulk` | The documents of a bulk, at most 10 000. |
| `allowMissing` | boolean | `false` | `couchdb-get`, `couchdb-delete` | A missing document is a result (`found`/`deleted` `false`) instead of a failure. |
| `conflictErrorCode` | text | none | `couchdb-put`, `couchdb-delete` | Error code of the BPMN error thrown on a revision conflict; without it a conflict fails with status 409. |
| `failOnError` | boolean | `true` | `couchdb-bulk` | A rejected bulk document fails the call; `false` returns the rejections as outputs. |
| `allowOperatorsInValues` | boolean | `false` | `couchdb-put`, `couchdb-bulk`, `couchdb-find`, `couchdb-view` | Allows `$` keys (query operators) inside map, list or Spin placeholder values. |
| `selector` | JSON object | required | `couchdb-find` | Mango selector. |
| `fields` | text (comma separated) or list | all fields | `couchdb-find` | Fields of each returned document. |
| `sort` | JSON array, or `field` / `field:desc` | none | `couchdb-find` | Sort order; needs an index. |
| `limit` | integer | the connection's `default-limit` | `couchdb-find`, `couchdb-view` | Documents or rows returned, at most `max-limit`. |
| `skip` | integer | `0` | `couchdb-find`, `couchdb-view` | Documents or rows skipped first. |
| `useIndex` | text or list | none | `couchdb-find` | Design document, or design document and index name, of the index to use. |
| `resultFormat` | `DOCUMENTS` or `SINGLE_DOCUMENT` | `DOCUMENTS` | `couchdb-find` | A list, or exactly one document. |
| `resultAs` | `map` or `json` | `map` | `couchdb-get`, `couchdb-find`, `couchdb-view` | Maps and lists, or a Spin JSON value. |
| `allowEmpty` | boolean | `false` | `couchdb-find` | `SINGLE_DOCUMENT` without a match returns `null` instead of failing. |
| `designDoc` | text | required | `couchdb-view` | Design document, with or without `_design/`. |
| `view` | text | required | `couchdb-view` | View name. |
| `key`, `keys`, `startKey`, `endKey` | JSON value (`keys`: array) | none | `couchdb-view` | View keys; `key` cannot be combined with the others. |
| `inclusiveEnd` | boolean | `true` (CouchDB) | `couchdb-view` | Whether `endKey` is included. |
| `descending` | boolean | `false` | `couchdb-view` | Reverse order. |
| `includeDocs` | boolean | `false` | `couchdb-view` | Adds each row's document as `doc`. |
| `reduce` | boolean | `true` when the view has a reduce function (CouchDB) | `couchdb-view` | Runs the reduce function. |
| `group` | boolean | `false` | `couchdb-view` | Groups the reduce by key. |
| `groupLevel` | integer | none | `couchdb-view` | Groups the reduce by the first n key elements. |

Any other input is a placeholder value and must be named by a `$param` of the call.

A database name must be a valid CouchDB name (`[a-z][a-z0-9_$()+/-]*`, at most 238 characters); system databases
(`_users`, `_replicator`) are refused. A document id must not start with `_` (design and local documents are managed by
deployment tooling), must not contain a `.` or `..` segment or a segment starting with `_` between `/`, nor control characters, and may be
at most 512 bytes (UTF-8); it is sent as one encoded path segment, so `/`, `?` and spaces in an id are part of the id.
A database name follows the same rule (no `_` right after a `/`). A reverse proxy in front of CouchDB must pass `%2F` through undecoded (nginx: `proxy_pass` without a URI part, no
`rewrite`), or an id with `/` is routed to another path. A revision must look like one (`3-abc…`).

### Outputs

| Connector | Outputs |
|---|---|
| `couchdb-get` | `found`, `result` (map or `null`), `id`, `rev` (`null` when not found) |
| `couchdb-put` | `id`, `rev` (the new revision) |
| `couchdb-delete` | `deleted`, `id`, `rev` (the revision of the deletion; `null` when not found) |
| `couchdb-bulk` | `written`, `failed`, `failures` (list of `position`, `id`, `error`, `reason`), `conflicts` (ids), `results` (per document: `id`, and `rev` or `error`/`reason`) |
| `couchdb-find` | `result`, `count` (documents returned), `hasMore`, `warning` (CouchDB's text, shortened to 300 characters and to `string-variable-limit`, or `null`) |
| `couchdb-view` | `result` (rows), `count`, `hasMore`, `totalRows`, `offset` (`null` for a reduced view) |

### Errors

Every failure is a `CouchDbConnectorException`, except a revision conflict with `conflictErrorCode` (a BPMN error):
invalid inputs (the message names the input), a missing document (`couchdb-get` and `couchdb-delete`, status 404,
unless `allowMissing`), a missing database (status 404, always, also with `allowMissing`), a conflict without
`conflictErrorCode` (status 409), wrong credentials (status 401), an invalid selector (status 400), a timeout, an
unreachable server. `getStatus()` is the HTTP status, `0` when there was none. The message names the connector, the
connection and the endpoint (without its query) and never contains credentials. For a failure CouchDB reports, it
carries CouchDB's `error` and `reason`, each shortened to 300 characters, which can quote a value of the request (a
field name of a selector, for example), and the `failures` and `results` of a bulk carry the same shortened text. An
invalid `url` setting is never shown in a message, since a mistyped URL may contain credentials.

A call that runs into `request-timeout` fails on the client side only: CouchDB may still apply the write, and the retry
of the job then meets a conflict. Keep writes revision-based so that a repeat is visible.

## Configuration

Per connection, under `operaton.extensions.connector.couchdb.connections.<name>` (Spring Boot) or as
`CouchDbConnectionProperties` (plain engine):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `operaton.extensions.connector.couchdb.enabled` | boolean | `true` | Registers the plugin (Spring Boot starter). |
| `…connections.<name>.url` | text | required | The server, `http://host:5984` or `https://host:6984`, optionally with a path prefix for a reverse proxy. No credentials, query or fragment in the URL. |
| `…username`, `…password` | text, text | none | Basic authentication; both or neither. The user name must not contain `:`. |
| `…default-database` | text | none | Database used when a call gives none. |
| `…default-limit` | int | `25` | Documents or rows returned by a find or view that sets no `limit`; `1` to `max-limit`. |
| `…max-limit` | int | `10000` | Largest `limit` a call may ask for; `1` to `100000`. |
| `…connect-timeout` | duration | `5s` | Time to establish a connection. |
| `…request-timeout` | duration | `30s` | Time limit of one request, including reading the answer. |
| `…string-variable-limit` | int | `2000` | Longest text output handed to the engine as a string variable, `1` to `4000`; set it to the width of your engine's text column (2000 on Oracle, 4000 on the other databases). See "Long text outputs" below. |
| `…max-response-bytes` | bytes | `16777216` (16 MiB) | Largest answer of one request, in bytes; valid `1` to `2147483638`. A larger answer fails the call; a large `limit` may need a higher value. |
| `…trust-store`, `…trust-store-password`, `…trust-store-type` | path, text, text | JVM trust, `PKCS12` | Trust store with the server's CA for `https`. |
| `…key-store`, `…key-store-password`, `…key-store-type` | path, text, text | none, `PKCS12` | Client certificate for mutual TLS. |
| `…insecure-skip-verify` | boolean | `false` | Turns certificate and host name checks off (logs a warning); for local experiments only. Cannot be combined with `trust-store`. |
| `…allow-insecure-http` | boolean | `false` | Allows an `http://` URL for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x` and `::1` only, so credentials and documents do not travel in clear text. |

Every setting is checked when the engine starts: an invalid URL, a limit out of range, a user name without password or
with `:`, TLS settings with an `http` URL, or `insecure-skip-verify` together with a trust store stop the startup with a message that names the connection and the setting. A
`connections` section that is missing or empty does not stop the application from starting; the first call that needs a
connection fails.

A call that names no `connection` uses the connection `default`, or the only one when there is just one.

**Long text outputs.** A string variable is stored in the engine's text column, 2000 characters on Oracle and 4000 on
the other databases; a longer text fails when the engine flushes, after CouchDB already applied a write. A connector's
outputs reach process variables through output mappings (`${id}`), which hand the engine the plain text (a JSON object
value would arrive as a string again), so the connector keeps every text output within
`string-variable-limit` instead: `couchdb-put` and `couchdb-delete` with an `id` longer than the limit are refused before
anything is sent, and so is any call that returns a `rev` when the limit is below 139 characters (the longest revision
the connector accepts); CouchDB's `warning` is shortened to the limit; a server-generated id that does not fit (not
possible with CouchDB's 32-character ids, which a limit of at least 139 holds) is logged and left `null` after the
write; a read whose text output does not fit fails.
Documents, rows and bulk results are maps and lists, stored as object variables without that limit.

**Secrets.** Keep credentials in the engine or environment configuration (environment variables, a secret store), not
in the model; they cannot be given as call inputs. The connector never logs credentials, and its `toString` and error
messages do not contain them. Only basic authentication is supported; cookie and JWT authentication are not.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Apache CouchDB 3.5.1 (single node, Testcontainers) only. Other CouchDB versions, clusters,
PouchDB Server and IBM Cloudant are not tested and not claimed.

## Example

[`example/`](example/): a field-inspection process registers an inspection document, lets the inspector record the
findings, closes the inspection with the revision it read (a concurrent change becomes a BPMN error, the process
reloads the document and a person reviews the change before it is closed again) and finds the other open inspections of
the site with a Mango query, with PostgreSQL holding the engine database and CouchDB the inspections.

```bash
cd connectors/couchdb                                 # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit http://localhost:8080 (demo / demo)
./mvnw verify                                         # extension tests and Testcontainers end-to-end tests of the example
```

## Development

```bash
cd connectors/couchdb   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                          # needs Docker
./mvnw -B -pl couchdb-connector -am verify -Doperaton.version=2.1.6
```

Tests: placeholder and input unit tests, the REST client against a stub HTTP server (authentication, error mapping, no
redirects, the response size cap, a stalled answer), TLS settings, registry and plugin validation, every operation
against a real single-node CouchDB 3.5.1 (Testcontainers: the request that is sent, the mapped answer, revision
conflicts, missing documents and databases, wrong credentials, injection attempts, encoded ids, Mango paging, views with
keys, ranges and reduce), engine tests with `ProcessEngineExtension` running every connector from BPMN and the conflict
caught by an error boundary event, the shared-engine plugin subclass, Spring Boot starter tests. The test container keeps
its data in memory (`tmpfs`).

Design notes and best-guess decisions:

- Provenance: only `internal/LongText` (reduced: the limit check and `fits`) is ported from CIB seven connect/ai-agent
  `AgentResponseImpl` (Apache-2.0, via connectors/neo4j, copied from its `internal/LongText.java`), see `NOTICE`, the
  root `NOTICE` and `origin.yml`. `CouchDbConnectors`, `connect/*`, `TlsContexts`, `CappedBody` and `JsonValues` are
  copied from connectors/opensearch of this repository. The rest is written for this connector.
  The connector uses the JDK HTTP client and Jackson (which the engine provides) instead of a CouchDB client library,
  so that it adds no HTTP stack and no second Jackson to the engine's class path.
- The Connect SPI creates connectors with `ServiceLoader`, so they cannot receive configuration. `CouchDbConnectors` is
  the one static, thread-safe holder, keyed by engine name, filled by `CouchDbConnectorPlugin`.
- No delegates (as in the OpenSearch connector): the connector ids cover the use, and a delegate can be written in a few
  lines over `CouchDbOperations` when a model needs one.
- A conflict becomes a BPMN error only when the model asks for it with `conflictErrorCode`: the connector raises no
  incident for a BPMN error that nothing catches, so the default is a failure with status 409. Bulk conflicts are data
  (`failOnError: false`) or a failure, never a BPMN error, since one request can mix written and conflicting documents.
- One `url` per connection, no failover between nodes: a CouchDB cluster is normally reached through one load balancer.
- Ids starting with `_` are refused, so that a process cannot write design documents (code that CouchDB runs) or local
  documents; database names are validated, so that a name cannot address a system database or change the request path.
- Mango paging uses `skip` and `hasMore`; CouchDB's `bookmark` is not offered, which keeps every text output short.
- Long text outputs (CFG-9): every text output is bounded by `string-variable-limit` (default 2000, 1 to 4000), see
  "Long text outputs" under Configuration. The `LongText` of the other connectors stores a long text as a JSON object
  value, which works for delegates that set typed variables. The CouchDB connector has no delegates and its output
  mappings hand the engine the plain text, so its `internal/LongText` (ported, see `NOTICE`) carries only the limit
  check and the limit is enforced: a text over it is refused or left unset, as described under Configuration. The Neo4j
  connector ships `LongText` for its delegates and refuses over-limit text on its Connect path (`neo4j-value`). Server
  text (`error`, `reason`, `warning`, bulk ids and reasons) is shortened to 300 characters wherever it reaches a message
  or an output.
- Placeholder values are data: `$` keys inside a map, list or Spin value are refused unless `allowOperatorsInValues`.
- Fail loudly instead of defaulting: a missing document, a missing database, a `SINGLE_DOCUMENT` that matches nothing or
  several, a `limit` over `max-limit`, an unknown input and a rejected bulk document are errors, each with an explicit
  opt-in (`allowMissing`, `allowEmpty`, `failOnError: false`) where a caller may want the outcome as data.
- The title in `extension.yml` is "Apache CouchDB connector", like the titles of the other connectors.
- Known limits, with mitigations: no attachments, no `_changes` feed, no database or index management (use deployment
  tooling); no multi-document transactions, which CouchDB does not have (write revision-based, see "Write semantics").

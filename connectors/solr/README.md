# Apache Solr

Index, atomically update, delete and query documents in Apache Solr collections from BPMN service tasks, with query results and facets mapped to process variables.

A process stores the metadata of a document, an order or a ticket as a searchable Solr document, changes single fields
of it later, removes documents, and runs a query with filters, fields, sorting and facets whose hits, total and
facet counts become process variables. For process developers and operators of Operaton engines that already run a
Solr server or a SolrCloud cluster (SolrCloud: untested, see [Compatibility](#compatibility)).

## When to use

Use it when a process needs to put documents into a Solr collection or find them there: index the metadata extracted
from an incoming document, look for duplicates before an approval, mark a document as approved, count documents by
status, delete documents that a process withdraws. Values from the process reach a query as **request parameters**
that the query references as `$p_name` (`{!term f=checksum_s v=$p_checksum}`), never concatenated into the query text.

Connector ids: `solr-add`, `solr-atomic-update`, `solr-delete`, `solr-query`. Each also exists as a `JavaDelegate`
(`io.github.kthoms.operaton.connector.solr.delegate.Solr*Delegate`).

Solr writes are **not part of the engine transaction**: a rollback of the engine does not undo them, and a retried job
runs the write again (at-least-once). `solr-add` with an id and `solr-delete` by ids are safe to repeat; an `inc` or
`add` atomic update is not. Details per operation: [Write semantics](#write-semantics).

Do not use it for bulk data movement or large exports (results become process variables; a query returns at most
`max-rows` documents, 1000 by default), for deep paging (use Solr's cursor or export handlers outside a process), for
managing collections, schemas or configsets (use your deployment tooling or the Solr admin API), for the engine's own
history, or as an inbound trigger (it only runs operations a process step asks for). For Elasticsearch or OpenSearch,
use the [Elasticsearch](../elasticsearch/) or [OpenSearch](../opensearch/) connector.

### Write semantics

Each call writes and is acknowledged at once; what Solr stored stays when a later step fails and the engine rolls back.
A job retry, or a retry after an incident, runs the step again with the same inputs:

| Operation | Run again with the same inputs |
|---|---|
| `solr-add` (documents have an id) | safe: replaces each document with the same content |
| `solr-atomic-update` with `set`, `add-distinct`, `remove`, `removeregex` | safe (`removeregex` runs the regular expression inside Solr, see [Security](#security-notes)) |
| `solr-atomic-update` with `inc` or `add` | `inc` counts twice, `add` appends twice: give a `version` to make a repeat fail with 409 instead |
| `solr-atomic-update` with `version` | the second run fails with HTTP 409 (the version changed): use it to detect a repeat |
| `solr-atomic-update` without `version` on a missing id | Solr creates the document from the update (a `set` on a missing document adds it): give `version` `1` to require that it exists |
| `solr-delete` by `ids` | safe (an unknown id is no error) |
| `solr-delete` by `query` | deletes again whatever matches now, including documents written since the first run. The `parameters` values of a delete by query travel in the request URL (see [Security](#security-notes)) |

- A failed call is never reported as an empty success: it throws `SolrConnectorException` (an incident, unless a
  retry handles it).
- A connector task whose `outputParameter` mapping fails after Solr confirmed a write fails the task, and a job retry
  writes again (see the table); only the delegates log such a failure and go on (ERR-9, see below).
- The connector does not retry a failed request itself (a write may have been applied).
- A call that runs into `request-timeout` is abandoned on the client side; Solr may still apply the write. The message
  says so for writes.
- **Commit policy.** A write is searchable after Solr opens a new searcher. `commit` (per connection, or per call)
  says when: `within` (default: Solr commits within `commit-within`, 1 s), `soft` (a soft commit before the call
  returns: the next step sees the write), `hard` (a hard commit before the call returns: searchable and durable),
  `none` (Solr's own `autoCommit`/`autoSoftCommit` settings decide). Use `soft` when the next step queries for what the
  previous one wrote, as the example does; a soft commit per write costs Solr throughput under load.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.solr</groupId>
  <artifactId>solr-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

You also need the Operaton Connect plugin (`operaton-engine-plugin-connect`); `resultAs: json` additionally needs the
Spin JSON plugin and the Jackson data format (`operaton-spin-dataformat-json-jackson`; without Spin on the classpath
the call fails with a `SolrConnectorException` that says so). The connector talks to Solr with SolrJ (`org.apache.solr:solr-solrj`
10.1, Apache-2.0) over the JDK's HTTP client (`HttpJdkSolrClient`, javabin format) and brings, besides it, only
`solr-api` (Apache-2.0). SolrJ's Jackson libraries, `jcl-over-slf4j`, `jakarta.ws.rs-api`,
`swagger-annotations-jakarta` and `semver4j` are excluded. The connector's own code does not use Jackson. SolrJ needs
it only for JSON requests and core admin answers, which the connector does not send. The
Testcontainers tests run with Jackson (docker-java needs it, and the Spin JSON data format brings it); the build
also runs the transport tests (add, atomic update, delete and query against a javabin stub, surefire execution
`no-jackson`) with `jackson-core`, `jackson-databind` and `jackson-annotations` removed from the classpath. Jackson is
needed for `resultAs: json`; no test runs the engine or a real Solr without it. If a
`NoClassDefFoundError` for `com.fasterxml.jackson` appears, add Jackson as a dependency. Spring Boot 4.2 does not manage SolrJ, so the application gets the tested version.

Register the plugin in `processEnginePlugins` (after `ConnectProcessEnginePlugin`):

```java
SolrConnectionProperties documents = new SolrConnectionProperties();
documents.setBaseUrl("https://solr.example.org/solr");
documents.setCollection("documents");
documents.setUsername("app");
documents.setPassword(secret);
documents.setCommit(CommitPolicy.SOFT);

SolrPlugin plugin = new SolrPlugin();
plugin.setConnections(Map.of("default", documents));
configuration.getProcessEnginePlugins().add(plugin);
```

Call `plugin.close()` after closing the engine (it releases the HTTP clients the plugin created; a `SolrClientRegistry`
passed to `new SolrPlugin(registry)` stays open and belongs to the caller). One `SolrPlugin` per engine; a second one
fails the engine start.

**Spring Boot**: add the starter and configure the connections under
`operaton.extensions.connector.solr.connections.<name>` (see [Configuration](#configuration)); the starter registers
the plugin and Spring closes it with the context. Set `operaton.extensions.connector.solr.enabled=false` to switch it
off; a `SolrPlugin` bean of the application replaces the default one.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.solr</groupId>
  <artifactId>solr-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

**Shared engine** (`lib/` folder of the distribution and `bpm-platform.xml`): put `solr-connector`, `solr-solrj` and
`solr-api` into the server's library folder next to the Connect plugin. `bpm-platform.xml` converts plugin properties
only to text and primitive types, so the connections (a map of objects) and their secrets come from a small subclass
that the container instantiates by its class name:

```java
public class DocumentSearchPlugin extends SolrPlugin {
    public DocumentSearchPlugin() {
        SolrConnectionProperties documents = new SolrConnectionProperties();
        documents.setBaseUrl(System.getenv("SOLR_URL"));
        documents.setCollection("documents");
        documents.setUsername(System.getenv("SOLR_USER"));
        documents.setPassword(System.getenv("SOLR_PASSWORD"));
        setConnections(Map.of("default", documents));
    }
}
```

```xml
<plugin>
  <class>com.example.DocumentSearchPlugin</class>
</plugin>
```

## Usage

A connector is a service task with `operaton:connector`. A duplicate search by checksum, with the checksum passed as a
request parameter:

```xml
<bpmn:serviceTask id="searchDuplicates" name="Search duplicates by checksum">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>solr-query</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="query">{!term f=checksum_s v=$p_checksum}</operaton:inputParameter>
        <operaton:inputParameter name="parameters">
          <operaton:map>
            <operaton:entry key="p_checksum">${checksum}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="fields">id,title_s</operaton:inputParameter>
        <operaton:inputParameter name="rows">5</operaton:inputParameter>
        <operaton:outputParameter name="duplicateCount">${numFound}</operaton:outputParameter>
        <operaton:outputParameter name="duplicates">${result}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Index a document, then change one field of it:

```xml
<operaton:connectorId>solr-add</operaton:connectorId>
<operaton:inputOutput>
  <operaton:inputParameter name="document">
    <operaton:map>
      <operaton:entry key="id">${documentId}</operaton:entry>
      <operaton:entry key="title_s">${title}</operaton:entry>
      <operaton:entry key="status_s">received</operaton:entry>
    </operaton:map>
  </operaton:inputParameter>
</operaton:inputOutput>

<operaton:connectorId>solr-atomic-update</operaton:connectorId>
<operaton:inputOutput>
  <operaton:inputParameter name="id">${documentId}</operaton:inputParameter>
  <operaton:inputParameter name="update">
    <operaton:map>
      <operaton:entry key="status_s">
        <operaton:map><operaton:entry key="set">approved</operaton:entry></operaton:map>
      </operaton:entry>
    </operaton:map>
  </operaton:inputParameter>
</operaton:inputOutput>
```

Facets: `facetFields` (`status_s`) gives `facets` = `{status_s: {approved: 3, received: 1}}`, ordered by count;
`facetQueries` (`amount_i:[100 TO *]`) gives `facetQueryCounts` = `{"amount_i:[100 TO *]": 3}`. A facet query with a
`key` local parameter (`{!key=cheap}...`) is refused, because Solr answers under the key; a `facets` or
`facetQueryCounts` output is null unless `facetFields` or `facetQueries` is given (a delegate with `facetsVariable`
and no `facetFields` fails before Solr is called).

The same operations as `JavaDelegate`s, configured with `operaton:field` (the inputs below, plus one
`<output>Variable` field per output that names the variable to set):

```xml
<bpmn:serviceTask id="find" operaton:class="io.github.kthoms.operaton.connector.solr.delegate.SolrQueryDelegate">
  <bpmn:extensionElements>
    <operaton:field name="query"><operaton:string>{!term f=checksum_s v=$p_checksum}</operaton:string></operaton:field>
    <operaton:field name="parameters"><operaton:expression>${searchParameters}</operaton:expression></operaton:field>
    <operaton:field name="resultFormat"><operaton:string>singleDocument</operaton:string></operaton:field>
    <operaton:field name="resultVariable"><operaton:string>document</operaton:string></operaton:field>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The delegates refuse `query`, `filterQueries`, `facetQueries`, `sort`, `fields` and `facetFields` given as an expression
(they must be literal text, so process data cannot become query syntax, function queries or local parameters), any field the operation does not read, and a `solr-query` without
an output variable. The output variable names are resolved before Solr is called; after a confirmed `solr-add`, a
failure to set `countVariable` is logged and does not fail the task (a retry would write again).

### `$p_name` request parameters

`parameters` is a map of request parameters sent with the query (and with a delete by query). The query text references
them as `$p_name` inside local parameters: `{!term f=owner_s v=$p_owner}`, `{!terms f=kind_s v=$p_kinds}`,
`{!field f=title_t v=$p_title}`. A hostile value (`x" OR *:*`) is then just a term that matches nothing. Solr does not
expand `${p_x}` macros in a literal query: every query is sent with `expandMacros=false`.

A **list** value is sent as a multi-valued request parameter. What is verified is the form `{!terms f=kind_s v=$p_kinds}`
with a **comma-separated text** (`invoice,receipt`): use that. Solr's `v=$p_x` dereference is expected to read a
single value of the parameter (not verified here), so do not rely on a list in a parameter that a parser reads through
`v=` to give several values; the tests do not cover it. `BigDecimal` values are sent as plain text (`toPlainString`).

A `$` followed by a letter in query text is always read as a parameter reference (also after a backslash), and the call
fails when `parameters` has no entry for it. A regular expression like `/foo$bar/` therefore cannot be written
literally: separate the `$` from the letter (`/foo[$]bar/`) or give the pattern as a `p_` parameter.

**Names** are an allow-list: `p_` followed by letters, digits or `_`, at most 64 characters in all (`p_owner`,
`p_checksum`). Nothing else is accepted, so Solr never meets a parameter it interprets itself (`rows`, `shards`, `qt`,
`wt`, `commit`, `rollback`, `NOW`, `stream.body`, `useParams`, ... whatever Solr adds later): such a name is refused
before the call. **Values** are text, numbers, booleans, dates (`Instant`, `OffsetDateTime`, `ZonedDateTime`, `Date`;
sent as ISO-8601 UTC) or a list of them. A query text that references `$p_name` without a `parameters` entry for it
fails before the call.

**Use a parser that does not parse the value.** `{!term v=$p_x}`, `{!terms v=$p_x}` and `{!field v=$p_x}` treat the
value as data. `{!lucene v=$p_x}`, `{!edismax v=$p_x}` and the default parser read the value as query syntax again, so
a process value that reaches one of them can use all of it (`_query_:"{!join fromIndex=other ...}"`, field names,
ranges, `*:*`): bind only values you validated there, and prefer `term`, `terms` or `field`. The query text of
`query`, `filterQueries`, `facetQueries` and a delete `query` is Solr syntax: it can name any query parser through local
parameters (`{!join}`, `{!lucene}`, `{!edismax}`, `{!frange}`, `{!func}`, ...) and its functions. Only `sort`, `fields`
and `facetFields` are restricted to names.

### Inputs

All operations take `connection` (name of the connection; default `default`, or the only one) and `collection`
(default: the connection's `collection`). An input the operation does not read fails the call.

| Input | Operations | Type | Default | Meaning |
|---|---|---|---|---|
| `connection` | all | text | `default` or the only connection | Which configured connection to use. |
| `collection` | all | text | connection's `collection` | Collection (or core) name: letters, digits, `.`, `_`, `-`. With `allowed-collections` set on the connection, only those. |
| `document` | add | map | – | One document: field name → value. Exactly one of `document` or `documents`. |
| `documents` | add | list of maps | – | A batch, at most `max-batch-size` documents. |
| `commit` | add, atomic-update, delete | `none`, `within`, `soft`, `hard` | connection's `commit` | When the write becomes searchable, see [Write semantics](#write-semantics). |
| `commitWithin` | add, atomic-update, delete | number (ms) | connection's `commit-within` | 1 to 86 400 000; makes the call's policy `within`, so it cannot be combined with another `commit` in the same call. |
| `id` | atomic-update | text | required | The id of the document to change. |
| `update` | atomic-update | map | required | Field → `{operation: value}`, one of `set` (null removes the field), `add`, `add-distinct`, `remove`, `removeregex` (the value is a Java regular expression that Solr runs on each stored value), `inc` (a number). The id field and `_version_` cannot be changed. |
| `version` | atomic-update | number | none | Optimistic locking: `> 1` the stored `_version_` must match, `1` the document must exist, `< 0` it must not exist; otherwise HTTP 409. Not `0`. |
| `ids` | delete | text or list | – | Ids to delete, at most `max-batch-size`. Exactly one of `ids` or `query`. |
| `query` | delete, query | text | query: `*:*` | Solr query (standard parser, or local parameters). Required for delete, so an empty variable cannot delete everything. |
| `parameters` | delete (with `query`), query | map | none | Request parameters named `p_...`, referenced as `$p_name`, see above. |
| `filterQueries` | query | text or list | none | Filter queries (`fq`). |
| `fields` | query | comma-separated text or list | all stored fields | Returned fields (`fl`), e.g. `id,title_s,[child]`: names, `*`, `alias:name` or a bare transformer; no function queries or local parameters. |
| `sort` | query | text | relevance | `<field> asc|desc` items, e.g. `received_dt desc, id asc`; no function queries or local parameters. |
| `start` | query | number | `0` | Offset of the first document. |
| `rows` | query | number | connection's `default-rows` | 0 to `max-rows`; `0` returns only counts and facets. |
| `facetFields` | query | comma-separated text or list | none | Fields to count values of (`facet.field`); plain field names. |
| `facetQueries` | query | text or list | none | Queries to count matches of (`facet.query`); no `key` local parameter. |
| `facetLimit` | query | number | `100` | Values per facet field, 1 to 1000. Only with facets. |
| `facetMinCount` | query | number | `1` | Smallest count a facet value needs to be listed. Only with facets. |
| `resultFormat` | query | `documents`, `singleDocument` | `documents` | `singleDocument`: `result` is one map; zero or several matches fail (`rows` and `start` not allowed). |
| `allowEmpty` | query | boolean | `false` | With `singleDocument`: no match gives `result` = null instead of failing. |
| `resultAs` | query | `native`, `json` | `native` | `json`: `result`, `facets` and `facetQueryCounts` as Spin JSON. |
| `resultVariable`, `numFoundVariable`, `countVariable`, `facetsVariable`, `facetQueryCountsVariable` | delegates only | text or expression | none | Name of the process variable that receives that output. |

Document values: text, `Boolean`, `Integer`, `Long`, `Float`, `Double`, `byte[]` as they are; `Short` and `Byte` as
integers; `BigDecimal`, `BigInteger`, `UUID` and `Character` as text; `Date`, `Instant`, `OffsetDateTime`,
`ZonedDateTime` as dates. `LocalDate` and `LocalDateTime` are refused (no zone), as is any other type. A list is a
multi-valued field; a list of maps is a list of child documents (nested documents, at most 32 levels). A map as a
field value is refused.

### Outputs

| Output | Operations | Type | Meaning |
|---|---|---|---|
| `count` | add, query | Integer | add: documents sent; query: documents returned. |
| `result` | query | list of maps, or a map | The documents. Dates as ISO-8601 UTC text, binary values as Base64 text, multi-valued fields as lists, child documents as lists of maps (anonymous children under `_childDocuments_`). |
| `numFound` | query | Long | Total number of matches. |
| `facets` | query | map field → (value → Long) | Facet field counts, in Solr's order; null when no `facetFields`. |
| `facetQueryCounts` | query | map query → Long | Facet query counts; null when no `facetQueries`. |

`solr-atomic-update` and `solr-delete` have no outputs.

### Errors

Every failure is a `SolrConnectorException`: invalid inputs (the message names the input and does not echo a text
value), a document Solr refuses (HTTP 400), a version conflict (409), a missing collection (404), authentication
(401/403), a timeout, an unreachable server, an answer over `max-response-bytes`. `getStatus()` is the HTTP status, `0`
when there was none. The message names the operation, the collection and the connection and never contains
credentials. Solr's reason is redacted, a value of the request (a document value, the value of a `$p_name`
parameter, query text) is never part of the message: only three known value-free formats are shown, cut after the
field name (`Error adding field 'pages_i' (value and reason hidden)`, `multiple values encountered for non
multiValued field f (values hidden)`, `Invalid Date String (value hidden)`, each with the `[doc=id]` when Solr names
one). Every other reason, also an unquoted one like `Invalid Number: 12abc`, is replaced by the fixed text "the reason
is not shown because Solr may quote a value of the request"; the HTTP status stays and Solr's log has the reason, so a
syntax error of a query shows only that Solr refused it. The cause keeps only Solr's exception type and status. The engine stores messages and stack traces in its history, which is why no
value goes into either.

The connector throws no BPMN error: a failed call is a failed job, so it ends as an incident once the retries are used
up, and an error boundary event does not catch it. Model expected outcomes as data (`allowEmpty`, `numFound`).

A query never returns a partial result: it fails when Solr reports `partialResults` (a shard failed or a time limit
was reached). Redirects are not followed (a redirect fails the call).

No output is a String variable: every output is a number, a map or a list (or Spin JSON), so the engine's String
variable limit (4000 characters, 2000 on Oracle) does not apply to them.

## Configuration

Per connection, under `operaton.extensions.connector.solr.connections.<name>` (Spring Boot) or as
`SolrConnectionProperties` (plain engine). Connections are validated when the engine starts; an invalid one fails the
start.

| Property | Default | Meaning |
|---|---|---|
| `operaton.extensions.connector.solr.enabled` | `true` | Whether the Spring Boot auto-configuration is active. |
| `…connections.<name>.base-url` | required | Solr's base URL, `http(s)://host:port/solr` (standalone or any SolrCloud node; SolrCloud: untested, see [Compatibility](#compatibility)). No credentials, query or fragment. |
| `…collection` | none | Collection (or core) used when a call gives none. |
| `…allowed-collections` | empty (any) | Collections a call may name (a list, e.g. `documents,archive`); with it set, any other `collection` input fails before Solr is called, and `collection` above must be one of them. With it set, the query text (`query`, `filterQueries`, `facetQueries`, the delete `query`, parameter values) is also scanned for a `fromIndex` local parameter (`{!join ... fromIndex=other}`): one that names a collection outside the list, or is a `$` reference (cannot be checked), fails before Solr is called. Empty allows every collection the credentials can reach and checks nothing. |
| `…username`, `…password` | none | Basic authentication, sent with every request; both or neither. |
| `…id-field` | `id` | The schema's unique key field (protected from atomic updates). |
| `…commit` | `within` | Commit policy of writes: `none`, `within`, `soft`, `hard`. |
| `…commit-within` | `1s` | Time for `within`, 1 ms to 1 day. |
| `…default-rows` | `10` | Rows of a query that sets none. |
| `…max-rows` | `1000` | Largest `rows` a query may ask for (at most 100 000). |
| `…max-batch-size` | `1000` | Most documents per `solr-add` and ids per `solr-delete` (at most 100 000). |
| `…max-response-bytes` | `16777216` (16 MiB) | Largest answer read; a bigger one fails the call (at most 512 MiB). |
| `…connect-timeout` | `5s` | Time to establish a connection. |
| `…request-timeout` | `30s` | Deadline of a whole call, answer included; then the call is abandoned. |
| `…trust-store`, `…trust-store-password`, `…trust-store-type` | JVM trust, `PKCS12` | Trust store with Solr's CA for `https`. |
| `…key-store`, `…key-store-password`, `…key-store-type` | none, `PKCS12` | Client certificate for mutual TLS. |
| `…allow-insecure-http` | `false` | Allows `http://` to a host that is not a loopback address (logs a warning). **Credentials (basic authentication), documents and query results then travel in clear text** and anyone on the network path can read or change them; use it only on a network you fully control. Without it, plain http is accepted for `localhost`, `127.x.x.x` and `::1` only. |

TLS settings need an `https` base URL; with `http` they would be ignored, so the connection is rejected. Certificate
and host name verification cannot be switched off. A missing or empty `connections` section does not stop the
application from starting; the first call that needs a connection fails.

**Secrets.** Keep credentials in the engine or environment configuration (environment variables, a secret store),
never in the model. The connector reads them only from configuration, never from process variables, never logs them,
and its `toString` and error messages do not contain them.

**What a process author can reach.** Only the systems configured by name, with that connection's credentials and
rights: a model chooses a connection by name and a collection name (checked, and limited by `allowed-collections` when
set), never a host or a path. The collection comes from process data when the model says so: set
`allowed-collections` when the credentials reach more collections than the process should.

**`allowed-collections` is not an access-control boundary.** It limits the collection a call targets and the
`fromIndex` of a join in query text, as a guard against mistakes (also against escaped spellings of `fromIndex`) and the known way a query reaches another
collection. Query text is Solr syntax, and the connector does not parse it. The real control is on the Solr side: give
the connection a Solr user with reduced rights (Solr's authorization plugin, e.g. a role that may only read the
collections a process needs). There is no read-only switch in the connector: for a connection that must never write,
use a Solr role that has no update permission.

### Security notes

- **Response size.** `max-response-bytes` counts the bytes read from the network. SolrJ's javabin decoder allocates
  from length prefixes inside the data, so a hostile server can make the engine allocate more than the cap before the
  cap is reached. The cap protects against a large honest answer, not against a malicious server: talk to a Solr you
  trust over `https` (with `allow-insecure-http` a machine on the network path can pose as Solr).
- **Delete by query puts `parameters` in the URL.** Solr reads the `$p_name` values of an update request from the URL
  (SolrJ also repeats them in the request body), so they appear in Solr's access log and in the logs of any proxy in front of it. `solr-query` sends them in the POST
  body. Do not bind secrets into a delete by query; delete by `ids` where possible.
- **`removeregex` runs a regular expression of the model inside Solr.** A pathological expression on a large field
  value can occupy a Solr thread (regex backtracking). Give it only expressions written in the model, not taken from
  process data.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The connector and the Spring Boot starter run on every minor above; the example runs on the newest minor only.

Solr servers, verified by the build with SolrJ 10.1.0 (Testcontainers, official `solr` images, standalone mode):

| Solr | Verified with |
|---|---|
| 10.1 | `solr:10.1.0-slim`: every test of the connector, the starter and the example |
| 9.11 | `solr:9.11.0-slim`: the connector's integration tests, run a second time (failsafe execution `solr-9`) |

Other Solr versions (other 9.x minors, 8.x) are not part of the build and not claimed.

**SolrCloud is not verified.** The build runs against standalone ("user-managed") Solr only. The connector uses SolrJ's
plain HTTP client (`HttpJdkSolrClient`) against the one base URL of a connection; it does not use the cloud-aware
`CloudSolrClient` (no ZooKeeper, no node discovery, no leader-aware routing, no failover: when that node is down, calls
fail). A collection of a SolrCloud cluster should answer through the same HTTP API on any node, but no test of this
project proves it: test your cluster (a query, an add, a delete by ids and an atomic update against a real collection)
before relying on it, and point the base URL at a load balancer in front of the nodes for availability.

**Verification limits.** TLS is verified against a local TLS stub server (trust store, host name check, mutual TLS), not
against a real Solr with `SOLR_SSL`. The handling of `partialResults` is verified against a javabin stub that sends the
flag, not against a real Solr answer. Solr 9.11 runs the connector's integration tests only; the starter and the
example run against 10.1.

### Internal API

The connector reads the process engine configuration through `org.operaton.bpm.engine.impl.context.Context` and
`ProcessEngineConfigurationImpl` (the engine's implementation API, as the other connectors of this repository do) to
find the connections of the running engine. It is verified for every declared Operaton minor by the compatibility
matrix above.

### Calls and threads

Each connection runs its calls on a cached thread pool of daemon threads; its size is bounded in practice by the callers
(job executor threads, threads that call the delegates), the connector sets no cap. A call that passes
`request-timeout` is interrupted, but a call stalled in a way that ignores the interrupt keeps its thread until it
ends. `start` has no cap (only `rows` is capped by `max-rows`): set limits on Solr's side as well.

## Example

[`example/`](example/): a document-intake process searches the index for a document with the same checksum, counts a
duplicate on the original or indexes the new document's metadata, waits for an approval, marks the document approved
with an atomic update and counts the documents by status with a facet; PostgreSQL holds the engine database and Solr
the document metadata.

```bash
cd connectors/solr                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit http://localhost:8080 (demo / demo)
./mvnw verify                                         # extension tests and Testcontainers end-to-end tests of the example
```

## Development

```bash
cd connectors/solr   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                          # needs Docker
./mvnw -B -pl solr-connector -am verify -Doperaton.version=2.1.6
```

Tests: unit tests of the inputs, the connection settings, the registry and the plugin lifecycle (registration, a second
plugin on the same engine, idempotent `close()`, a registry of the caller left open); the transport against a local
stub HTTP server answering javabin (basic authentication header, a stalled answer abandoned after `request-timeout`, an
answer one byte over `max-response-bytes`, an HTML error page, a non-javabin answer, a redirect, an unreachable
server) and against a local HTTPS server (trust store, host name check, mutual TLS, broken stores); every operation and
input against a real Solr 10.1 and 9.11 (Testcontainers, `tmpfs` data dir; the starter and the example: 10.1),
including commit policies, atomic operations, optimistic locking, child documents, facets, `$p_name` parameters with a
hostile value, and refused documents; basic authentication against a Solr whose `security.json` blocks anonymous
requests (password generated per run); engine tests with `ProcessEngineExtension` running every connector and every
delegate from BPMN, with rollback on failure; engine tests against a stub Solr (a `partialResults` answer fails the task,
a `solr-query` delegate without output variable never reaches Solr); a confirmed `solr-add` whose count variable the
engine refuses to store (the instance goes on, one warning); `allowed-collections`, the `p_` parameter allow-list, field
and sort checks and the hiding of quoted values in table tests; the shared-engine subclass; the Spring Boot starter (property binding,
engine startup failure, an engine IT against Solr). The 9.11 image of the second run is the property `solr9.image` in
the extension's root `pom.xml`. `-Dsolr.image=...` changes only the default (10.1) run; `-Dsolr9.image=...` changes the
9.11 run.

Design notes and best-guess decisions:

- SolrJ 10.1 with `HttpJdkSolrClient` (the JDK's `java.net.http`, no Jetty or Apache HttpClient), javabin answers,
  HTTP/1.1 (which also turns off the client's `HEAD` probe), redirects off. The connector's own response parser counts
  the bytes it reads (`max-response-bytes`, SEC-10; see [Security notes](#security-notes) for what that does not cover) and declares no content type, so the client never reads a
  mismatching body unbounded before failing. The javabin decoding is SolrJ's; there is no hand-written parser.
- `request-timeout` is a deadline for the whole call: each call runs on a daemon thread of the connection's pool and
  is interrupted when the deadline passes, so a server that trickles bytes cannot hold a job executor thread.
- The commit policy defaults to `within` 1 s (Solr's recommended way to batch commits) rather than a commit per write;
  `soft` is the per-connection or per-call choice for read-your-writes, as the example uses.
- Query values go through request parameters (`$p_name` in local parameters), the injection-safe way Solr offers;
  parameter names are an allow-list (`p_` prefix) so `parameters` cannot change the request (`rows`, `shards`, `qt`,
  `wt`, ...). `fields`, `facetFields` and `sort` accept only field names (and `asc|desc`), never function queries or
  local parameters. The query texts (`query`, `filterQueries`, `facetQueries`) are model text: the delegates refuse
  all six as expressions; the connector inputs cannot tell (the Connect SPI evaluates input expressions before the
  connector sees them), so pass outside data only in `parameters`.
- Solr's reason of a refused request quotes values (`Error adding field 'pages_i'='many'`, `Invalid Date String:'x'`,
  `multiple values encountered for non multiValued field f: [a, b]`): the connector cuts the three known formats after the
  field name, replaces every other reason by a fixed text, and keeps only the type and status of Solr's exception as
  the cause, so document contents and parameter values do not reach the engine history (ERR-7). Field names and
  document ids stay.
- `numFound` is a `Long` and `count` an `Integer`, as Solr reports them.
- Scope is the issue's document and query operations: no collection or schema management, no streaming expressions,
  no JSON Facet API, no cursor paging. These can be added as new inputs later without changing the existing ones.
- Authentication: basic authentication and mutual TLS. Solr's Kerberos, JWT and PKI authentication plugins are not
  supported. If your Solr uses one of them, use Solr's basic authentication or mutual TLS for the connector's account
  instead, or put a proxy in front of Solr that terminates the other authentication (for example OIDC or SPNEGO) and
  give the connector the proxy's `https` URL with basic authentication or a client certificate for the proxy.
- Dependencies: `solr-solrj` 10.1.0 and `solr-api` 10.1.0 (Apache-2.0). Excluded from SolrJ: its Jackson libraries
  (used only by its JSON content writer and core-admin responses, which the connector does not use; the transport tests
  also run without Jackson, the Testcontainers tests have it through docker-java and the Spin JSON data format, see
  [Installation](#installation)), `jcl-over-slf4j` (would clash with Spring's commons logging bridge), and `jakarta.ws.rs-api`,
  `swagger-annotations-jakarta` and `semver4j` (annotations and helpers of `solr-api`'s generated V2 model, unused).
- Fresh code; nothing copied from another project, so there is no NOTICE entry.
- Test and example credentials are throwaway: the secured test Solr's password is generated per run, the example's
  PostgreSQL uses `operaton` / `operaton` and the web apps `demo` / `demo`; the example's Solr has no authentication.

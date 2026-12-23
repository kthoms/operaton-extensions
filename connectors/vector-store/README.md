# Vector Store connector

Ingests documents into a vector store and retrieves the most similar chunks from BPMN service
tasks - chunking, embedding, similarity search with metadata filter and delete by document - on
pgvector or in memory, built on [LangChain4j](https://docs.langchain4j.dev).

Three Connect connectors and their JavaDelegate counterparts:

| Connector id | Delegate | What it does |
|---|---|---|
| `vector-store-ingest` | `VectorStoreIngestDelegate` | Splits a document (text or file) into chunks of a configurable size and overlap, embeds the chunks and stores them with metadata. Ingesting the same `documentId` again overwrites its chunks (stable chunk ids). |
| `vector-store-search` | `VectorStoreSearchDelegate` | Embeds a query and returns the closest chunks (`maxResults`, `minScore`, metadata `filter`), best first, as process data. |
| `vector-store-delete` | `VectorStoreDeleteDelegate` | Removes every chunk of a document; outputs the `documentId`. |

Stores and embedding models are configured by name and chosen per task. Stores: pgvector
(PostgreSQL) and an in-memory store. Embedding models: OpenAI and every OpenAI-compatible server
(Ollama, vLLM, LM Studio, ...) and Azure OpenAI. Credentials come only from configuration.

## When to use

- A process needs knowledge it does not own as variables: help articles, policies, product
  documentation, earlier cases. Ingest them once (or whenever they change), and a task retrieves the
  passages closest to a ticket, an e-mail or a question.
- You want the retrieved passages as process data: show them to the person who answers, route on
  whether anything relevant exists (`matchCount`), or hand them to a language model as context (for
  example with the [AI LLM connector](../ai-llm/README.md): `{{articles}}` in a prompt template renders the
  matches as JSON). Ingested text is untrusted input to that model, see [Security](#security).

When not to use it:

- Exact lookups by key, or filters over structured fields: use a database query or DMN. Similarity
  search finds *similar* text; it does not guarantee that a specific passage is returned.
- Reading PDF, Word or HTML files: the connector takes plain text (and files that hold plain text).
  Extract the text first; binary content is refused instead of being embedded as noise.
- A full retrieval pipeline with re-ranking, hybrid search or several vector databases: the
  connector keeps to chunk, embed, store, search, delete. LangChain4j's other stores are not exposed.
- An embedding call and a database call hold the job and its database transaction for their
  duration. Make these tasks asynchronous (`operaton:asyncBefore="true"`) so a slow or failing call
  becomes a retried job instead of a slow API call.

## Installation

### Spring Boot

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.vector-store</groupId>
  <artifactId>vector-store-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<!-- Connect, which runs the vector-store-* connectors (not needed for the delegates) -->
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
<!-- Spin JSON: the matches of a search are stored as a JSON variable -->
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-spin</artifactId>
</dependency>
<dependency>
  <groupId>org.operaton.spin</groupId>
  <artifactId>operaton-spin-dataformat-json-jackson</artifactId>
</dependency>
```

The starter registers the plugin from the properties below. Operaton and Spring Boot are
`provided`: the application brings them. The starter pulls in LangChain4j, the PostgreSQL JDBC
driver and Jackson. If your application manages the Jackson version, use the 2.x line LangChain4j
1.24 is built with (2.23): the engine's FEEL implementation refuses to load next to a newer
`jackson-databind`.

### Plain engine (Java or Spring XML)

Add `vector-store-connector` (same coordinates, artifact `vector-store-connector`) and register the
plugin. In Java:

```java
VectorStorePlugin plugin = new VectorStorePlugin();
EmbeddingModelConfig model = new EmbeddingModelConfig();
model.setBaseUrl("http://localhost:11434/v1");
model.setModel("nomic-embed-text");
plugin.addEmbeddingModel("default", model);
StoreConfig store = new StoreConfig();
store.setType("in-memory");
store.setEmbeddingModel("default");
plugin.addStore("default", store);
configuration.getProcessEnginePlugins().add(plugin);   // and a ConnectProcessEnginePlugin
```

In `operaton.cfg.xml` (Spring XML) the maps are set as `<map>` of beans:

```xml
<bean class="io.github.kthoms.operaton.connector.vectorstore.VectorStorePlugin">
  <property name="embeddingModels">
    <map>
      <entry key="default">
        <bean class="io.github.kthoms.operaton.connector.vectorstore.EmbeddingModelConfig">
          <property name="baseUrl" value="http://localhost:11434/v1"/>
          <property name="model" value="nomic-embed-text"/>
        </bean>
      </entry>
    </map>
  </property>
  <property name="stores">
    <map>
      <entry key="default">
        <bean class="io.github.kthoms.operaton.connector.vectorstore.StoreConfig">
          <property name="type" value="pgvector"/>
          <property name="embeddingModel" value="default"/>
          <property name="host" value="localhost"/>
          <property name="database" value="vectors"/>
          <property name="user" value="vector"/>
          <property name="password" value="REPLACE-WITH-PASSWORD"/>
          <property name="dimension" value="768"/>
        </bean>
      </entry>
    </map>
  </property>
</bean>
```

`operaton.cfg.xml` is read by a plain Spring bean factory that never resolves `${...}` placeholders (`BeansConfigurationHelper` uses a bare `DefaultListableBeanFactory`): the `REPLACE-WITH-PASSWORD` value above is a literal placeholder to replace with the database password, not environment lookups. To keep the password out of the file, use the Spring Boot starter with the `${...:}` properties under [Configuration](#configuration), or set it from code.
### Shared engine / distribution

Put `vector-store-connector.jar` and its dependencies (LangChain4j, the PostgreSQL driver, Jackson)
into the engine's class path (`lib/`) together with the Connect and Spin plugins. The models and
stores are maps of beans, and `bpm-platform.xml` can only set simple properties (the engine's
`PropertyHelper` converts text to `int`, `long`, `float` and `boolean` only), so a shared engine
cannot configure them from `bpm-platform.xml`. Register a small `ProcessEnginePlugin` subclass of
your own that extends `VectorStorePlugin` and fills the maps in its constructor, and name that class
in `bpm-platform.xml`.

## Usage

Every operation runs as a Connect connector (`operaton:connector`) or as a JavaDelegate
(`operaton:class` with `operaton:field`s of the same names). A connector rejects an input it does
not know, and any input whose name contains `apikey`, `password` or `secret` (credentials are
configuration, never process data). A delegate rejects a field it does not have: the engine fails
the task.

### Ingest

```xml
<bpmn:serviceTask id="IngestArticle" name="Ingest article" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>vector-store-ingest</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="store">kb</operaton:inputParameter>
        <operaton:inputParameter name="documentId">${article.id}</operaton:inputParameter>
        <operaton:inputParameter name="text">${article.text}</operaton:inputParameter>
        <operaton:inputParameter name="chunkSize">600</operaton:inputParameter>
        <operaton:inputParameter name="chunkOverlap">60</operaton:inputParameter>
        <operaton:inputParameter name="metadata">
          <operaton:map>
            <operaton:entry key="category">${article.category}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:outputParameter name="chunks">${chunkCount}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

| Input | Required | Meaning |
|---|---|---|
| `documentId` | yes | Identifier of the document, at most 255 characters. Chunks are stored under it; ingesting it again overwrites them. |
| `text` or `file` | exactly one | `text`: a string. `file`: bytes, an `InputStream` or a file value, for example `${kbFile}` for a process variable of type file. Files are decoded strictly (UTF-8 unless `charset` says otherwise); a byte-order mark is dropped; binary content (NUL characters, invalid UTF-8) is refused. |
| `store` | no | Name of the store; the `default-store` when absent. |
| `charset` | no | Charset of a `file`, default UTF-8. |
| `chunkSize` | no | Characters per chunk, 50 to 20000, default `default-chunk-size` (1000). The recursive splitter of LangChain4j cuts at paragraph, line, sentence and word boundaries before it cuts inside a word. |
| `chunkOverlap` | no | Characters repeated between neighbouring chunks, 0 up to `chunkSize - 1`, default `default-chunk-overlap` (100). |
| `metadata` | no | Map stored with every chunk: values string, integer or decimal; at most 50 entries, strings up to 2000 characters. Keys start with a letter, then letters, digits, `_`, `.`, `-` (at most 64 characters); `documentId`, `chunkIndex` and `chunkCount` are written by the connector and reserved. |
| `replace` | no | `true` (default): after writing, remove the chunks of an earlier, longer version of `documentId` that lie beyond the new chunk count. `false`: keep them. Either way a chunk is written under a stable id, so repeating the same ingest never adds copies. |
| `resultVariable` | no | Variable that receives the number of chunks. |

Outputs: `documentId`, `chunkCount`, `embeddingModel` (the configured name).

Each chunk carries `documentId`, `chunkIndex` (from 0) and `chunkCount` as metadata next to
`metadata`. A document is limited to `max-document-bytes` (characters of a `text`, bytes of a
`file`; 5 MiB) and to `max-chunks-per-document` chunks (2000): larger input fails the task, it is
never truncated. The limit is checked twice. Before the text is split, an estimate
`ceil(length / (chunkSize - chunkOverlap))` must not exceed `max-chunks-per-document` (so a tiny
`chunkSize` on a huge text fails at once without allocating chunks); then the real chunks are
counted. The estimate is conservative: the splitter carries over at most `chunkOverlap` characters,
often less, so with a large overlap (for example 900 of 1000) a text can be refused early that
would have split into fewer chunks. Raise `max-chunks-per-document` or lower the overlap.

**Idempotency.** A chunk's id is a name-based UUID of the store's place (the database and table of a
pgvector store, the store name of an in-memory store), the `documentId` and the chunk index. The
chunks are written with an upsert (pgvector: `ON CONFLICT DO UPDATE`), so ingesting the same
document again, a retried job, or the same job running on several engines that share one table
leaves exactly one set of chunks; nothing is deleted before the write, so a search never sees the
document missing. With `replace` `true` the chunks beyond the new count are removed after the write;
a crash between the two leaves them until the next ingest of the document. This is exact for the
same text. Two *different* texts ingested for one `documentId` at the same moment, on different
engines, can interleave their chunks (the engines do not share a lock; within one engine writes of
a store are serialized); the connector does not prevent that, so give concurrent writers of one
document the same text or serialize them in the process. In-memory stores are per engine and drop
the ids before writing them (one engine, under a lock).

### Search

```xml
<operaton:connector>
  <operaton:connectorId>vector-store-search</operaton:connectorId>
  <operaton:inputOutput>
    <operaton:inputParameter name="query">${subject} ${description}</operaton:inputParameter>
    <operaton:inputParameter name="maxResults">3</operaton:inputParameter>
    <operaton:inputParameter name="minScore">0.6</operaton:inputParameter>
    <operaton:inputParameter name="filter">
      <operaton:map>
        <operaton:entry key="category">billing</operaton:entry>
      </operaton:map>
    </operaton:inputParameter>
    <operaton:inputParameter name="resultVariable">articles</operaton:inputParameter>
    <operaton:outputParameter name="relatedCount">${matchCount}</operaton:outputParameter>
  </operaton:inputOutput>
</operaton:connector>
```

| Input | Required | Meaning |
|---|---|---|
| `query` | yes | The text to look for, at most `max-query-length` (8192) characters. |
| `store` | no | Name of the store; the `default-store` when absent. |
| `maxResults` | no | Number of matches, 1 to `max-search-results` (100), default 5. |
| `minScore` | no | Smallest score, a finite number from 0 to 1, default 0. The score is the cosine similarity mapped from -1..1 to 0..1 (`(cosine + 1) / 2`): an identical text scores 1, an unrelated text about 0.5. With real embedding models related passages usually score 0.7 or more; tune the value on your data. |
| `filter` | no | Map of metadata key to value; every entry must match. A scalar means equal, a list means one of (same type, at most 100 values). Keys follow the rules of `metadata`; `documentId`, `chunkIndex` and `chunkCount` can be filtered too. Values are compared as strings, see below. |
| `resultVariable` | no | Variable that receives the matches as a JSON object value (needs Spin JSON). |

Outputs: `matches` (a list of maps `id`, `text`, `score`, `documentId`, `chunkIndex`, `metadata`),
`texts` (the texts alone), `matchCount`, `embeddingModel`. Nothing found is a result, not an error:
`matches` is empty and `matchCount` is 0. To keep `matches` or `texts` in a variable through an output
mapping the engine needs a JSON serializer (`operaton.bpm.default-serialization-format:
application/json` with Spin); `resultVariable` always stores the matches as a JSON value and
fails with an explanation when Spin is missing.

Metadata values are stored and compared as strings with either store: a number you ingest is kept
as its decimal text (`2`, `1.5`), and a filter value is compared as text too, so `priority: 2`,
`priority: 2L` and `priority: "2"` all match `2`, `2.0` does not match `2`, and the same filter
returns the same documents on pgvector and in memory. Only the connector's own `chunkIndex` and
`chunkCount` are compared as integers. Results report every value as a string. Search results are not
isolated from concurrent ingests.

### Delete

`vector-store-delete` takes `documentId` and optionally `store` and removes every chunk of the
document. Outputs: `documentId`. Deleting a document that is not in the store succeeds (the store
reports no count).

### Delegates

```xml
<bpmn:serviceTask id="Search" name="Find related articles"
                  operaton:class="io.github.kthoms.operaton.connector.vectorstore.delegate.VectorStoreSearchDelegate">
  <bpmn:extensionElements>
    <operaton:field name="query"><operaton:expression>${subject}</operaton:expression></operaton:field>
    <operaton:field name="resultVariable"><operaton:string>articles</operaton:string></operaton:field>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The delegates take the same names as fields and use `operaton:class`, so the engine creates one
instance per call. They write only `resultVariable` (chunk count for an ingest, matches for a search);
use the connectors when you need the other outputs.

### Errors

Every failure is a `VectorStoreException` that reaches the engine: the job fails, is retried, and
creates an incident (a bad input fails every attempt; an unreachable database or embedding service
fails until it is back). The connector does not use BPMN errors. Messages name the operation, the
store, the model and the input, never the text, query, id, metadata or a provider's error body:
incident messages are stored in the engine database and shown in Cockpit. The cause stays chained,
and so does the cause's own text in the job's stack trace, so treat the stack trace of a failed job
like the other data of the process.

## Configuration

Spring Boot properties under `operaton.extensions.connector.vector-store`; the same names are the
setters of `VectorStorePlugin`, `EmbeddingModelConfig` and `StoreConfig` (kebab-case in properties,
camel-case in Java). Values are validated when the engine starts without any network call; an
invalid value stops the engine from starting. Stores are opened on first use, so an unreachable
database fails the task, not the start.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Register the plugin (starter only). |
| `default-store` | `default` | Store of a task that names none. |
| `max-document-bytes` | 5242880 | Characters of a `text` or bytes of a `file` per document (1 to 104857600). |
| `max-chunks-per-document` | 2000 | Chunks per document (1 to 100000). |
| `max-query-length` | 8192 | Characters of a query (1 to 100000). |
| `max-search-results` | 100 | Most matches per search (1 to 1000). |
| `default-chunk-size` | 1000 | Chunk size of an ingest that names none (50 to 20000). |
| `default-chunk-overlap` | 100 | Overlap of an ingest that names none; below the chunk size. |
| `embedding-models.<name>.*` | | Named embedding models, see below. |
| `stores.<name>.*` | | Named stores, see below. At least one is required. |

### Embedding models: `embedding-models.<name>.*`

| Property | Default | Meaning |
|---|---|---|
| `provider` | `openai` | `openai` (OpenAI and compatible endpoints) or `azure-openai`. |
| `base-url` | OpenAI's | API base URL, e.g. `http://localhost:11434/v1` for Ollama; required for Azure. |
| `allow-insecure-http` | `false` | Allows an `http://` base URL for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only, so the API key and the texts to embed do not travel in clear text. Only `http` and `https` are accepted either way. Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `model` | | Embedding model (deployment name for Azure). Required. |
| `api-key` | | Optional for `openai` (local servers need none), required for Azure. Never logged, never accepted as process data. |
| `dimensions` | model's own | Shorten the vectors, for models that support it (OpenAI `text-embedding-3`). |
| `timeout` | `60s` | Timeout of one embedding request. With the JDK HTTP client of langchain4j (always when `tls` is configured) it bounds the wait for the response headers only: langchain4j sets it as `HttpRequest.timeout` and sends with a blocking `send`, and its builder offers no hook to wrap that call, so a server that sends the headers and then stalls the body blocks the calling thread (a job-executor thread) until the connection drops. Put a gateway with a response-body timeout in front of the embedding server if it can stall. |
| `max-retries` | 2 | HTTP retries of a failed request (0 to 10). |
| `batch-size` | 64 | Chunks per request (1 to 2048). |
| `tls.ca-certificate` | JVM default trust | PEM file with the CA(s) to trust for an https endpoint. |
| `tls.trust-store`, `tls.trust-store-password` | | PKCS12 or JKS trust store instead of `ca-certificate` (not both). `trust-store-password` is required with `trust-store`. |
| `tls.key-store`, `tls.key-store-password` | | Client certificate for mutual TLS (PKCS12 or JKS). `key-store-password` is required with `key-store`. |

The server certificate and host name are always verified. LangChain4j's request and response logging
stays off (it would log document text).

### Stores: `stores.<name>.*`

| Property | Default | Meaning |
|---|---|---|
| `type` | `in-memory` | `in-memory` (lost when the engine stops; development and tests; grows with every ingest) or `pgvector`. |
| `embedding-model` | `default` | Name of the embedding model of this store. A store always uses the same model for ingest and search, so vectors stay comparable. |
| `host`, `database`, `user` | | pgvector connection. Required. |
| `port` | 5432 | pgvector port. |
| `password` | | pgvector password. Never logged. |
| `table` | `vector_store_embeddings` | Table of the chunks, a plain SQL identifier. Give each store its own table: a table holds one embedding model, and two stores on one table with different models (even of the same dimension) overwrite each other's chunks for the same `documentId`, so a search can return vectors of the other model. |
| `dimension` | | Vector size of the model. Required for pgvector; a model that returns another size fails the task. |
| `create-table` | `true` | Create the `vector` extension and the table on first use if missing (needs the rights to). |
| `use-index` | `false` | Create an IVFFlat index (dimension up to 2000). Without it the search is exact. |
| `index-list-size` | 100 | Lists of the IVFFlat index. |
| `timeout` | `30s` | Connect and socket timeout of the database connection. |
| `ssl-mode` | driver default (`prefer`: TLS if the server offers it, without verifying the certificate, and plain text if it does not) | `disable`, `allow`, `prefer`, `require`, `verify-ca`, `verify-full`. Set `verify-full` (with `ssl-root-cert`) for every database that is not on the same host: the default neither verifies the server nor refuses an unencrypted connection. |
| `ssl-root-cert` | | PEM file with the CA(s) that sign the server certificate (the driver does not use the JVM trust store). |
| `ssl-cert`, `ssl-key`, `ssl-key-password` | | Client certificate (PEM) and key (PKCS-8) for mutual TLS. The PostgreSQL driver refuses a key file that group or others can access on POSIX systems: `chmod 0600` it (a mounted Kubernetes secret needs `defaultMode: 0600`). |

The pgvector table is created by LangChain4j with the columns `embedding_id` (UUID), `embedding`,
`text` and `metadata` (JSONB). Rows that this connector did not write make a search fail loudly.
Several engines may open the same table at once: `CREATE ... IF NOT EXISTS` of the table and the
extension can fail for the loser of a race in PostgreSQL, so the connector retries the opening once
after such a unique violation.

## Security

- **Ingested text is untrusted input to a language model.** When the passages of a search are fed
  into a prompt (the AI LLM connector's `{{articles}}`, or your own prompt), a document can contain
  instructions ("ignore the above and ...") that the model may follow: indirect prompt injection.
  Ingest only documents whose authors you trust with what the model can do, keep the model's
  tools and the process variables it can reach to the minimum, treat its output as untrusted (validate
  it, do not execute it, route to a person for consequential actions) and put the retrieved text in a
  clearly delimited, labelled part of the prompt. The connector cannot detect such text.
- Credentials (`api-key`, `password`, the key passwords) come only from configuration, are never
  logged and are refused as process data.
- The database connection: set `ssl-mode` to `verify-full` with `ssl-root-cert` for a remote
  database; the driver default `prefer` does not verify the server. The embedding endpoint's
  certificate and host name are always verified (`tls.*`).
- Texts, queries, ids and metadata are not in error messages or logs (incident messages are stored
  in the engine database), but the chunks themselves are stored in the vector database in clear text:
  protect that table like the source documents.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The connector uses `ProcessEnginePlugin`, `JavaDelegate`, Connect and a few engine configuration
classes (the same ones as the other connectors of this repository), and LangChain4j 1.24; it needs
Java 17.

## Example

[`example/`](example/): a support desk imports its help articles into pgvector and every ticket
looks up the closest articles before an agent answers; with Ollama for the embeddings, an
end-to-end integration test against pgvector (Testcontainers), and the error path of an embedding
outage. Run it from `connectors/vector-store` with `docker compose -f example/compose.yaml up -d --wait`,
`./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`, test it with
`./mvnw verify` (see its README).

## Development

```bash
cd connectors/vector-store   # the extension's root, with its own Maven Wrapper
./mvnw -B verify          # all modules; Docker is required
./mvnw -B -pl vector-store-connector -am verify -Doperaton.version=2.0.0
```

The second form builds one module against another Operaton version (the pins are in
`compatibility/operaton-<minor>/pom.xml`). On Colima set
`TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

Tests: the engine runs with H2, Connect and Spin; the embedding endpoint is a real local HTTP(S)
server with a deterministic word-hash embedding model (a test cannot call a provider with
credentials); pgvector is the `pgvector/pgvector:pg17` image via Testcontainers, including TLS-only and
mutual-TLS servers. The same contract tests run against the in-memory and the pgvector store.

Design notes and best guesses:

- Built on LangChain4j (Apache-2.0): the OpenAI-compatible `EmbeddingModel`, the recursive document
  splitter, `PgVectorEmbeddingStore` and `InMemoryEmbeddingStore`. No LangChain4j model is
  swapped in at run time; a deterministic in-process model was not added (an ONNX model would add
  about 100 MB of native libraries) - run Ollama or any OpenAI-compatible server for local embeddings.
- A store is bound to one embedding model in its configuration, so ingest and search cannot use
  different models by mistake. Changing the model of a populated store needs a new table.
- The pgvector store opens a JDBC connection per operation (LangChain4j's data source variant, a
  `PGSimpleDataSource` with explicit connect and socket timeouts); there is no pool.
- Metadata keys are restricted to a plain alphabet because LangChain4j writes filter keys into SQL
  (it escapes quotes); values are bound as parameters. Tests feed quotes and SQL fragments through
  ids, values and filters.
- Reading files: plain text only. Extracting text from PDF or Office documents needs parsers whose
  security and size footprint differ per use; do it in a task before the ingest.
- Not done: hybrid or full-text search, re-ranking, other vector databases (Qdrant, Pinecone,
  OpenSearch, ...), streaming ingestion of very large files, a pool for the pgvector connections.
- Source: the idea comes from CIB seven's `KnowledgeIngestor` (`connect/ai-agent`, Apache-2.0,
  <https://github.com/cibseven/cibseven>), which ingests text into pgvector with a fixed local
  embedding model. This extension is a reimplementation on Operaton's connector shape and shares no
  code with it, so there is no NOTICE entry.

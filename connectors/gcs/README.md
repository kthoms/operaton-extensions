# Google Cloud Storage Connector

Uploads, downloads, lists, copies and deletes objects and creates signed URLs on Google Cloud Storage from BPMN processes.

## When to use

Use it when a process has to keep documents or other binary results outside the engine database: upload a file variable, hand a reviewer or a partner a time-limited download link, move or delete the object when the process decides. A claims process, for example, stores the documents a customer uploads in a bucket, passes a signed URL to a task and deletes the objects when the case is closed. It authenticates with a service account key (file or content), with Application Default Credentials (workload identity, the metadata server, `GOOGLE_APPLICATION_CREDENTIALS`) or, against an emulator, without credentials.

Not for moving large files through process variables: `gcs-get` loads the object into memory and the engine database, so it fails above a configurable size (default 10 MiB). Give users or systems a signed URL (`gcs-signed-url`) instead. There is no streaming or resumable upload; uploads read the source variable fully into memory. The connector never creates buckets or projects; provision them with your infrastructure code.

It has the same operations and parameter names as the [S3 connector](../s3/README.md) and the [Azure Blob Storage connector](../azure-blob/README.md) where the concept matches (`key`, `maxKeys`, `maxSize`, `move`, `expiresIn`, `bucket`, ...), so a process can be switched between them by changing the connector ids and the storage-specific parameters (`generation` is `versionId`, `signed-url` is `presign`).

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.gcs</groupId>
  <artifactId>gcs-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one store (see Configuration); the application refuses to start without one.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.gcs</groupId>
  <artifactId>gcs-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
GcsStoreConfig docs = new GcsStoreConfig();
docs.setCredentialsFile("/etc/operaton/gcs-key.json");   // or leave unset for Application Default Credentials
docs.setBucket("documents");
GcsConnectorPlugin gcs = new GcsConnectorPlugin();
gcs.setStores(Map.of("docs", docs));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(gcs);
// after the engine is closed: gcs.close();
```

**Shared engine / distribution**: put `gcs-connector-VERSION.jar` and the jars it depends on (`google-cloud-storage` with its Google client, Gax, protobuf and Guava dependencies; `mvn dependency:copy-dependencies` lists them) into the engine's `lib/` and add `io.github.kthoms.operaton.connector.gcs.GcsConnectorPlugin` with its `stores` to the process engine plugins in `bpm-platform.xml`. The SDK reads JSON with Gson, so it brings no Jackson of its own and does not conflict with the engine's.

## Usage

All operations take the optional parameters `store` (name of a configured store; default store when absent) and `bucket` (overrides the store's bucket).

| Connector id | Parameters | Response parameters |
|---|---|---|
| `gcs-put` | `key`*, `content`* (file variable, `byte[]`, `String`, `InputStream`; never a `File` or `Path`, see below), `contentType`, `metadata` (map) | `bucket`, `key`, `etag`, `generation`, `lastModified` |
| `gcs-get` | `key`*, `generation`, `maxSize` (bytes, 1 to 2147483631) | `download`, `bucket`, `key`, `contentType`, `contentLength`, `etag`, `generation`, `lastModified`, `metadata`, `metadataJson` |
| `gcs-list` | `prefix`, `maxKeys` (1-1000, default 1000), `delimiter`, `continuationToken` | `keys`, `keysJson`, `objects`, `objectsJson`, `commonPrefixes`, `commonPrefixesJson`, `count`, `truncated`, `nextContinuationToken` |
| `gcs-copy` | `sourceKey`*, `targetKey`*, `sourceBucket`, `targetBucket`, `sourceGeneration`, `move` (delete the source afterwards), `contentType`, `metadata` (both replace the source's) | `sourceBucket`, `sourceKey`, `bucket`, `key`, `etag`, `generation`, `moved` |
| `gcs-delete` | `key`*, `generation` (deleting a missing object succeeds with `deleted=false`; a missing bucket fails) | `bucket`, `key`, `generation`, `deleted`, `bucketVerified` |
| `gcs-signed-url` | `key`*, `method` (`GET` default, or `PUT`), `expiresIn` (`PT15M` or seconds, at most 7 days), `contentType` (GET: overrides the response Content-Type; PUT: the uploader must send exactly this Content-Type), `fileName` (GET: download name) | `bucket`, `key`, `method`, `url`, `expiresAt`, `requiredHeaders`, `requiredHeadersJson`, `signedBy` |

\* required. `generation` is the number the service reports for one version of an object (`1797353534246009`); versions other than the live one exist only in a bucket with object versioning. Custom metadata is a map of names to values; Google stores it as object metadata and returns it with `gcs-get`.

```xml
<bpmn:serviceTask id="store" name="Store document">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="key">incoming/${documentId}/${documentName}</operaton:inputParameter>
        <operaton:inputParameter name="content">${document}</operaton:inputParameter>
        <operaton:inputParameter name="contentType">${documentContentType}</operaton:inputParameter>
        <operaton:outputParameter name="documentKey">${key}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>gcs-put</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

`content` never accepts a `java.io.File` or `java.nio.file.Path`: it comes from process data, and a variable must not be able to make the connector read a file of the engine host. Such a value is refused with an error; read the file yourself and pass the bytes or a file variable.

A file variable reaches the connector as a stream, so its file name and content type are not passed: set `contentType` explicitly.

**Download into a file variable.** A connector output mapping cannot store a typed value directly, so `gcs-get` returns a `download` object; pick the form you need:

```xml
<operaton:outputParameter name="document">${download.fileValue}</operaton:outputParameter>   <!-- file variable: name from the key, content type from the object -->
<operaton:outputParameter name="body">${download.text}</operaton:outputParameter>            <!-- UTF-8 string -->
<operaton:outputParameter name="raw">${download.bytes}</operaton:outputParameter>            <!-- byte[] -->
```

The size of the object is checked before it is read (`GcsTooLargeException` above the limit; a size the service does not report is not guessed, the capped read decides) and the read itself is capped at the limit plus one byte, so an object that grew in the meantime is refused as well. A download is bounded by `max-download-bytes`, by `socket-timeout` per read and by `copy-timeout` in total.

**Lists.** Lists and maps are not storable as variables unless Java serialization is enabled, so `gcs-list` also returns `keysJson` and `objectsJson` as JSON text (use Spin, `${S(keysJson)}`, to iterate); `keys` and `objects` are available to expressions. With a `delimiter` the listing groups names into `commonPrefixes` (the folders below `prefix`); `maxKeys` then counts objects and prefixes together. Every listing is one page of at most 1000 results: page through a large bucket by passing `nextContinuationToken` as `continuationToken` while `truncated` is `true`.

**Signed URLs.** `gcs-signed-url` creates a V4 signed URL for one object and returns the full URL. Signing is local for a service account key (nothing is sent to the service), so the object need not exist. It needs credentials that can sign:

- a service account key (`credentials-file`, `credentials-json`): signed locally with the private key;
- Application Default Credentials of a service account on Google Cloud (workload identity, a metadata server): signed through the IAM Credentials API, which needs the role *Service Account Token Creator* on that service account;
- `signing-credentials-file` or `signing-credentials-json`: a service account key used only for signing, whatever the store authenticates with (a dedicated signer, or an emulator that has no service accounts);
- user credentials (`gcloud auth application-default login`) or no credentials cannot sign: the call fails and says so. The other operations of such a store work.

`signedBy` names the service account that signed the URL. The lifetime is at most seven days, the limit of V4 signatures.

**A signed URL is a bearer secret.** Whoever holds the URL can use it until it expires. Mapping the `url` response parameter to a process variable stores it in the engine database and in history (and, in a task description, in the task tables), where everyone who can read the instance can see it. Keep the lifetime short, and for sensitive objects create the URL on demand (Java API) instead of keeping it in process data. Delegates write only text results, so `gcsUrl` is a variable too.

A `GET` URL grants read access, a `PUT` URL grants an upload of that object. The holder of a `PUT` URL created with `contentType` has to send the header `Content-Type: <contentType>` (returned in `requiredHeaders`); any other Content-Type fails the signature check. The URL carries the host of `public-endpoint`, else of `endpoint`, else Google's (`https://storage.googleapis.com`), in path style (`<host>/<bucket>/<key>`).

**Copy and move.** Copies are server side (the object is rewritten in as many rounds as the service needs; `sourceBucket` and `targetBucket` may differ, also across locations and storage classes). The source is read first and the copy is pinned to the generation found; a move deletes exactly that generation after the copy succeeded (`ifGenerationMatch`, or the `sourceGeneration` you passed). If the source is gone or was replaced meanwhile, or the delete fails, the move fails loudly and says the target exists and the source may still be there; it never reports `moved=true` for a source it did not delete. Without `contentType` and `metadata` the request carries no destination resource, so the service copies the source's Content-Type and custom metadata (documented behaviour of `objects.rewrite`; the SDK's `setTarget(BlobId)` sends none). With one of them given, the connector sends a destination resource that replaces the source's metadata as a whole, so it fills the one you did not give from the source: `contentType` alone keeps the metadata, `metadata` alone keeps the Content-Type, and `metadata` replaces the custom metadata completely (no merge).

**Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry repeats the Google Cloud Storage call. `keysJson`, `objectsJson`, `commonPrefixesJson`, `metadataJson`, `requiredHeadersJson`, a signed `url` (about 600 characters, longer with `fileName`) and a `nextContinuationToken` can be that long. **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and without it the call fails with an explanation instead of the database error. A delegate that changes objects (put, copy, delete) is refused before the call when its result might exceed the limit (an object name has up to 1024 bytes, so a limit below 1024) and the engine has no JSON serializer, because a failure to store the result after Google Cloud Storage applied the change would make every retry repeat it. On a database other than Oracle you may raise the limit up to 4000. **Connectors** cannot do this conversion: an output mapping such as `${keysJson}` unwraps the value to a plain `String`. Map JSON results through Spin, `<operaton:outputParameter name="keys">${S(keysJson)}</operaton:outputParameter>` (a JSON variable without a length limit; `S(objectsJson)`, `S(commonPrefixesJson)`, `S(metadataJson)` and `S(requiredHeadersJson)` likewise), or narrow the listing (`prefix`, `delimiter`, a smaller `maxKeys`) so that it stays below the limit of your database. A long `url` or `nextContinuationToken` is plain text, not JSON: use the delegate for them.

**Delegates.** `GcsPutDelegate`, `GcsGetDelegate`, `GcsListDelegate`, `GcsCopyDelegate`, `GcsDeleteDelegate` and `GcsSignedUrlDelegate` (package `io.github.kthoms.operaton.connector.gcs.delegate`) take the same parameters from the service task's input parameters and write the responses as process variables `<resultPrefix><Name>` (default prefix `gcs`: `gcsEtag`, `gcsKeysJson`, ...; only text, number and boolean results). Extra parameters: `resultPrefix`; `contentVariable` (put: name of the variable to upload; a file variable keeps its file name and content type); `targetVariable` (get: file variable that receives the object, default `gcsContent`). Use `operaton:class="io.github.kthoms.operaton.connector.gcs.delegate.GcsPutDelegate"` or, with the starter, `operaton:delegateExpression="${gcsPutDelegate}"` (`gcsGetDelegate`, `gcsListDelegate`, `gcsCopyDelegate`, `gcsDeleteDelegate`, `gcsSignedUrlDelegate`). Declare the parameters as input parameters; without `operaton:inputOutput` the delegate would read all variables of the scope.

**Delete and the bucket check.** Google answers 404 for a missing object and for a missing bucket. When nothing was deleted the connector therefore reads the bucket's metadata: a missing bucket fails with `GcsNotFoundException`. A service account with an object-only role (no `storage.buckets.get`) gets 403 there and cannot tell; that is not an error of the delete, so the call returns `deleted=false`, **`bucketVerified=false`** and logs a WARN naming the store and the bucket. A process that must not miss a mistyped bucket branches on `bucketVerified`, or the service account gets `storage.buckets.get` (for example through a custom role). `bucketVerified` is `true` whenever an object was deleted or the bucket was seen.

**Errors.** Every failure is an exception that reaches the engine (job retries and incident, or the caller of a synchronous start); the connector deliberately throws no BPMN error, as the S3 connector does, so a process that has to branch on a missing object puts an error boundary or its own check around the task: `GcsNotFoundException` (a missing object or generation, a missing bucket), `GcsTooLargeException`, `GcsConnectorException` (unknown store, missing parameter, service error with bucket, object, reason and HTTP status). Nothing is turned into an empty result. Messages and the cause chain never contain private keys, bearer tokens or signatures: the connector replaces the SDK's exception by a copy with the same class name and stack trace and a redacted message (so `instanceof` checks on SDK exception types do not work on the cause).

**Retries and idempotency.** The engine retries a failed job, and the SDK retries connection errors, 408, 429 and 5xx responses inside one call (`max-tries`, with exponential backoff; every operation of the connector is safe to repeat, so all are retried). `gcs-put` overwrites, so a retry stores the object again (a new generation each time). `gcs-delete` is idempotent. `gcs-copy` copies again onto the same target. A move is not repeatable once it succeeded: if the transaction rolls back after the move, the retry finds no source and fails with `GcsNotFoundException`. If the source delete of a move fails after a successful copy, the message says so; the target then exists and the source is still there.

**Java API.** `GcsStoreRegistry` / `GcsStore` expose the same operations without BPMN.

## Configuration

Stores are configured by name; a call selects one with `store`. Properties of the starter are under `operaton.extensions.connector.gcs.` and map one to one onto `GcsConnectorPlugin` / `GcsStoreConfig` setters.

| Property | Default | Meaning |
|---|---|---|
| `enabled` (starter) | `true` | Switches the auto-configuration off |
| `default-store` | the only store | Store used when a call names none |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`; with a `GcsStoreRegistry` passed to the plugin, the third constructor argument. See [Usage](#usage). |
| `stores.<name>.project-id` | from the environment | Project of the calls; optional, object operations need none |
| `stores.<name>.endpoint` | `https://storage.googleapis.com` | Service endpoint; for fake-gcs-server `http://127.0.0.1:4443`; `http` or `https`, no query |
| `stores.<name>.public-endpoint` | `endpoint` | Bare host (scheme, host, optional port; no path) written into signed URLs when clients reach the store under another address |
| `stores.<name>.bucket` | none | Default bucket; a call may override it |
| `stores.<name>.credentials-file` | none | Path of a service account key file (JSON) |
| `stores.<name>.credentials-json` | none | Content of a service account key (JSON), for example from a secret |
| `stores.<name>.anonymous` | `false` | No credentials, for an emulator or a public bucket; needs `endpoint` |
| `stores.<name>.signing-credentials-file`, `signing-credentials-json` | none | A service account key that signs URLs instead of the store's credentials; the two are exclusive, the key must be a service account |
| `stores.<name>.max-download-bytes` | `10485760` | `gcs-get` fails above this size; a call may pass `maxSize`. Both must be between 1 and 2147483631 (`Integer.MAX_VALUE - 16`, downloads are held in memory); a larger value is rejected, never silently truncated |
| `stores.<name>.signed-url-expiry` | `PT15M` | Default lifetime of signed URLs, at most 7 days |
| `stores.<name>.connect-timeout` | `PT10S` | HTTP connect timeout |
| `stores.<name>.socket-timeout` | `PT60S` | Read timeout of the HTTP connection |
| `stores.<name>.copy-timeout` | `PT5M` | The total deadline of one call: the retries, the rewrite rounds of a copy and the read loop of a download (the name is historical: it bounds every call) |
| `stores.<name>.allow-insecure-http` | `false` | Allows `http://` endpoints for hosts that are not loopback addresses; a WARN is logged at startup for every such endpoint. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `*.localhost` only (emulators), so bearer tokens and signed URLs do not travel in clear text |
| `stores.<name>.max-tries` | `4` | Attempts per request including the first (1-10); the SDK retries connection errors, 408, 429 and 5xx with exponential backoff |
| `stores.<name>.retry-delay` | `PT1S` | Base delay of that backoff (doubling, at most 32 s per wait) |

At most one way to authenticate per store: `credentials-file`, `credentials-json` or `anonymous`; with none of them the store uses Application Default Credentials (`GOOGLE_APPLICATION_CREDENTIALS`, gcloud user credentials, workload identity, the metadata server). Contradicting settings are rejected at startup. Credentials are never logged, never part of `toString()`, and never accepted per call. Configuration is validated at startup (application and engine refuse to start); the SDK client of a store, and with it the loading of its credentials, is created on first use, so a missing key file fails the first call of that store, naming the store and the path.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a document review process. An uploaded document is stored in Google Cloud Storage, a reviewer user task gets a signed download link, approved documents are moved to an `archive/` prefix with new metadata and rejected ones are deleted. `example/compose.yaml` starts PostgreSQL and fake-gcs-server (from `connectors/gcs`: `docker compose -f example/compose.yaml up -d --wait`, then `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`); `./mvnw verify` runs the process end to end with Testcontainers.

## Development

```bash
cd connectors/gcs   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                                                  # whole extension incl. the example (Docker needed)
./mvnw -B -pl gcs-connector,gcs-connector-spring-boot-starter -am verify -Doperaton.version=2.1.6   # another Operaton version (connector and starter)
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests: unit tests, engine tests with `ProcessEngineExtension` (H2) and the store tests run against a real object service implementation (fake-gcs-server 1.52.3 via Testcontainers). A JVM-local stub of the JSON API covers what the emulator cannot (paging and the deletion of one generation), a throwaway RSA key generated per test run signs URLs (never a real credential), and an independent verifier in the tests rebuilds the V4 canonical request from a signed URL and checks the signature with the public key.

Design notes and best-guess decisions:

- Fresh implementation; the only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value in the delegates. Google Cloud Storage client for Java (`com.google.cloud:google-cloud-storage`, Apache-2.0; version from `libraries-bom`, as in the Pub/Sub connector).
- The structure follows the S3 and Azure Blob Storage connectors (store registry, engine plugin, connectors plus delegates, starter). The Connect SPI instantiates connectors through `ServiceLoader` without configuration, so a connector finds its stores through the engine that runs the command: `Context.getProcessEngineConfiguration()` is caught for `IllegalStateException` (Operaton 2.2 throws outside a command, 2.0 and 2.1 return `null`; both end in the same "must run inside a process engine command" error), then the registered `GcsConnectorPlugin` is looked up, also inside Spring Boot's composite plugin. There is no static state; two engines in one JVM have independent stores.
- Names: `bucket` and `key` as in S3; `generation` for `versionId` (it is Google's name, a number the service reports); `gcs-signed-url` for `s3-presign`. Object addresses in messages are `gs://<bucket>/<key>`.
- The issue lists put, get, list, delete and signed URLs; `gcs-copy` (with move) is added because both sibling connectors have it and a review process needs it to archive.
- Delete of a missing object succeeds (`deleted=false`), as `s3-delete` does. The service answers 404 both for a missing object and a missing bucket, so a miss is followed by a bucket check and a missing bucket fails. A 403 on that check (object-only role) is not turned into a failure of the delete, because that would break a common least-privilege setup; it is logged at WARN and returned as `bucketVerified=false`, so nothing is swallowed silently (see Usage).
- Signing: V4 only (V2 is deprecated); path style, because the host of an emulator or a proxy cannot carry the bucket name. Signing uses `ServiceAccountSigner`, which a key, the IAM signer of Google Cloud and an impersonated identity implement. A separate signing key (`signing-credentials-*`) exists because an emulator has no service accounts and so the same test needs no OAuth token server, and because a dedicated signer with minimal rights is a usual production setup. A `PUT` URL signs the `Content-Type` header through the SDK's extension headers: in the tested SDK version (2.79.0) `withContentType()` did not sign it in a V4 signature.
- The SDK takes the scheme of the service endpoint for signed URLs, not of the `public-endpoint`; the connector corrects the scheme (it is not part of the signature) so `https://files.example.org` really yields an `https` URL while `endpoint` is plain http.
- The retry strategy is the SDK's uniform one: it retries every retryable failure, also of operations that carry no precondition (a put replaces, a delete is idempotent, a copy repeats). `copy-timeout` doubles as the total timeout of one call, so a call cannot hang beyond it whatever `max-tries` says.
- The reader is pinned to the generation found by the metadata call, so content and metadata of one `gcs-get` belong together.
- Connectors read file variables as streams, which loses file name and content type; delegates can read the typed variable (`contentVariable`).
- `GcsConnectorPlugin.close()` closes the SDK clients of the stores it created and makes later use of the registry fail; a failure to close is thrown. The starter calls it through the Spring bean lifecycle.
- What was verified, and what was not. Verified against fake-gcs-server 1.52.3 on Operaton 2.0.0, 2.1.6 and 2.2.2: all operations, a service account key file and key content, Application Default Credentials through the well-known gcloud file (`GcsCredentialsTest`), signing from the store's own key and from a separate one, V4 signatures against the public key, an end-to-end download through a signed URL, a signed upload with a required `Content-Type`, versioned buckets (get and copy of a generation), and, through a JDK stub of the JSON API, paging, the delete of one generation, and the failure paths of a move. **Not verified against real Google Cloud Storage**, each with what to do about it:
  - *Signing through the IAM Credentials API* (Application Default Credentials of a service account on Google Cloud, no key). Only the contract is tested (`ServiceAccountSigner` of the SDK, `signedBy`). Before relying on it, create one URL from your environment and fetch it; the service account needs *Service Account Token Creator* on itself. Or use a key (`credentials-file`) or `signing-credentials-*`, which are fully tested.
  - *Other Application Default Credentials sources* (`GOOGLE_APPLICATION_CREDENTIALS`, the metadata server, workload identity federation): resolved by the SDK; the connector fails at the first call of the store, naming the store, when none resolves. A smoke call (`gcs-list` with `maxKeys` 1) after deployment shows it.
  - *Paging and the delete of one generation against the real service*: `GcsStoreTest.pagingPassesTheTokenAndReturnsTheNextOne` and `deleteOfOneGenerationSendsThatGeneration` pin the parameters sent and the answer read. fake-gcs-server drops the live version on such a delete, so do not read behaviour of versioned buckets from the emulator.
  - *The failure of the source delete of a move and a replaced source*: covered by the stub tests `aMoveWhoseSourceCannotBeDeletedFailsLoudlyAndSaysTheTargetExists`, `aMoveDeletesOnlyTheGenerationThatWasCopied` and `aMoveWhoseSourceIsGoneOrReplacedAfterTheCopyFailsInsteadOfReportingMoved`, which pin the requests (`sourceGeneration`, `ifGenerationMatch`) and the messages.
  - *Copy keeping Content-Type and metadata when none is given*: the request carries no destination resource (`copyKeepsTheSourceAndMoveRemovesIt` and `copyKeepsWhatIsNotOverriddenOfTheSource` on the emulator); the rule is the documented one of `objects.rewrite`. Check once on your bucket if your process depends on it.
  - *`response-content-type` and `response-content-disposition`* are asserted on the URL and its signature; the emulator does not apply them to the download. A browser download under a file name is the check to make on the real service.
  - *Signature validation by the service*: the emulator accepts any signature; the test verifier rebuilds the V4 canonical request independently and verifies it with the public key, which is the contract of the V4 specification.
- Known limits, each with its way around: no streaming or resumable transfer (use a signed `PUT` URL and let the client upload; keep large files out of process variables), no per-call credentials (configure one store per identity and pass `store`), no customer-managed encryption keys (set a default CMEK on the bucket; the service applies it), no preconditions on put (`ifGenerationMatch`: use a versioned bucket, or check with `gcs-get` before), no requester-pays billing project (use a bucket that is not requester-pays), no object holds or retention parameters (use the bucket's retention policy), no batch delete (`gcs-list`, then delete per key in a multi-instance loop), no bucket management (Terraform or `gcloud`).

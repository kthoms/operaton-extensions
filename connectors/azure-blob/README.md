# Azure Blob Storage connector

Uploads, downloads, lists, copies and deletes blobs and creates SAS URLs on Azure Blob Storage from BPMN processes.

## When to use

Use it when a process has to keep documents or other binary results outside the engine database: upload a file variable, hand a reviewer or a partner a time-limited download link, move or delete the blob when the process decides. It authenticates with a connection string, an account key, a SAS token or an Azure identity (Microsoft Entra ID: client secret, managed identity, or the `DefaultAzureCredential` chain), and works against Azurite for local development.

Not for moving large files through process variables: `azure-blob-get` loads the blob into memory and the engine database, so it fails above a configurable size (default 10 MiB). Give users or systems a SAS URL (`azure-blob-sas`) instead. There is no streaming or block-wise upload; uploads read the source variable fully into memory. The connector never creates containers or storage accounts; provision them with your infrastructure code.

It has the same operations and parameter names as the [S3 connector](../s3/README.md) where the concept matches (`key`, `maxKeys`, `maxSize`, `move`, `expiresIn`, ...), so a process can be switched between the two by changing the connector ids and the storage-specific parameters (`bucket` is `container`, `presign` is `sas`).

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.azure-blob</groupId>
  <artifactId>azure-blob-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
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
  <groupId>io.github.kthoms.operaton.connector.azure-blob</groupId>
  <artifactId>azure-blob-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
AzureBlobStoreConfig docs = new AzureBlobStoreConfig();
docs.setAccountName("contosodocs");      // Azure identity: managed identity, environment or developer login
docs.setContainer("documents");
AzureBlobConnectorPlugin blob = new AzureBlobConnectorPlugin();
blob.setStores(Map.of("docs", docs));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(blob);
// after the engine is closed: blob.close();
```

**Shared engine / distribution**: put `azure-blob-connector-0.2.0.jar` and the jars it depends on (Azure SDK for Java, `jackson-datatype-jsr310`, MSAL; the other Jackson jars are the engine's, which the connector uses) into the engine's `lib/` and add `io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorPlugin` with its `stores` to the process engine plugins in `bpm-platform.xml`. The dependencies bring the JDK HTTP client of the Azure SDK, not Netty, so no Netty version has to match the host.

## Usage

All operations take the optional parameters `store` (name of a configured store; default store when absent) and `container` (overrides the store's container).

| Connector id | Parameters | Response parameters |
|---|---|---|
| `azure-blob-put` | `key`*, `content`* (file variable, `byte[]`, `String`, `InputStream`; never a `File` or `Path`, see below), `contentType`, `metadata` (map) | `container`, `key`, `etag`, `versionId`, `lastModified` |
| `azure-blob-get` | `key`*, `versionId`, `maxSize` (bytes, 1 to 2147483631) | `download`, `container`, `key`, `contentType`, `contentLength`, `etag`, `versionId`, `lastModified`, `metadata`, `metadataJson` |
| `azure-blob-list` | `prefix`, `maxKeys` (1-5000, default 1000), `delimiter`, `continuationToken` | `keys`, `keysJson`, `blobs`, `blobsJson`, `commonPrefixes`, `commonPrefixesJson`, `count`, `truncated`, `nextContinuationToken` |
| `azure-blob-copy` | `sourceKey`*, `targetKey`*, `sourceContainer`, `targetContainer`, `sourceVersionId`, `move` (delete the source afterwards), `contentType`, `metadata` (both replace the source's) | `sourceContainer`, `sourceKey`, `container`, `key`, `etag`, `versionId`, `moved` |
| `azure-blob-delete` | `key`*, `versionId` (deleting a missing blob succeeds with `deleted=false`; a blob is deleted with its snapshots) | `container`, `key`, `versionId`, `deleted` |
| `azure-blob-sas` | `key`*, `method` (`GET` default, or `PUT`), `expiresIn` (`PT15M` or seconds), `contentType` (GET: overrides the response Content-Type), `fileName` (GET: download name) | `container`, `key`, `method`, `url`, `expiresAt`, `requiredHeaders`, `requiredHeadersJson`, `userDelegation` |

\* required. `etag` has the surrounding quotes removed. The metadata of a blob is a map of names to values; Azure only allows letters, digits and underscores in a name, starting with a letter or underscore (`submitted_by`, not `submitted-by`), and the connector refuses anything else before calling the service. Azure treats names case-insensitively and Azurite returns them in lower case: use lower-case names to read back what you wrote.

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
      <operaton:connectorId>azure-blob-put</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

`content` never accepts a `java.io.File` or `java.nio.file.Path`: it comes from process data, and a variable must not be able to make the connector read a file of the engine host. Such a value is refused with an error; read the file yourself and pass the bytes or a file variable.

A file variable reaches the connector as a stream, so its file name and content type are not passed: set `contentType` explicitly.

**Download into a file variable.** A connector output mapping cannot store a typed value directly, so `azure-blob-get` returns a `download` object; pick the form you need:

```xml
<operaton:outputParameter name="document">${download.fileValue}</operaton:outputParameter>   <!-- file variable: name from the key, content type from the blob -->
<operaton:outputParameter name="body">${download.text}</operaton:outputParameter>            <!-- UTF-8 string -->
<operaton:outputParameter name="raw">${download.bytes}</operaton:outputParameter>            <!-- byte[] -->
```

**Lists.** Lists and maps are not storable as variables unless Java serialization is enabled, so `azure-blob-list` also returns `keysJson` and `blobsJson` as JSON text (use Spin, `${S(keysJson)}`, to iterate); `keys` and `blobs` are available to expressions. With a `delimiter` the listing groups names into `commonPrefixes`; `maxKeys` then counts blobs and prefixes together. Page through a large container by passing `nextContinuationToken` as `continuationToken` while `truncated` is `true`.

**SAS URLs.** `azure-blob-sas` creates a shared access signature for one blob and returns the full URL. Nothing is sent to the store for an account-key SAS, so the blob need not exist. How the SAS is signed depends on the store's credentials:

- account key or connection string with an account key: signed locally with the key, any lifetime;
- Azure identity: the connector requests a *user delegation key* for the lifetime of the SAS and signs with it (`userDelegation` is `true`); the service limits this to 7 days. This needs the role *Storage Blob Delegator* (and read or write access to the data) on the storage account;
- SAS token or connection string without an account key: a SAS cannot be created and the call fails.

**A SAS URL is a bearer secret.** Whoever holds the URL can use it until it expires. Mapping the `url` response parameter to a process variable stores it in the engine database and in history (and, in a task description, in the task tables), where everyone who can read the instance can see it. Keep the lifetime short, and for sensitive blobs create the SAS on demand (Java API) instead of keeping it in process data. Delegates write only text results, so `azureBlobUrl` is a variable too.

A `GET` SAS grants read access, a `PUT` SAS grants create and write access to that blob. The holder of a `PUT` URL has to send the header `x-ms-blob-type: BlockBlob` (returned in `requiredHeaders`); a SAS cannot constrain the Content-Type of an upload, so `contentType` is refused for `PUT`. The SDK writes a blob name with encoded slashes; the connector returns them as plain `/`.

**Copy and move.** Copies are server side and stay inside the storage account (`sourceContainer` and `targetContainer` may differ). With a SAS-token store the source is read through the store's own token, so that token needs read permission on the source, and the synchronous copy-from-URL operation it uses accepts smaller sources than Copy Blob (large sources fail with a service error). A connection string of the form `UseDevelopmentStorage=true` carries no explicit account key and is not supported for SAS URLs; use the explicit Azurite connection string. A move deletes the source after the copy succeeded. Passing `contentType` or `metadata` replaces the source's value; without them the blob keeps what it had.

**Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry repeats the Azure call. `keysJson`, `blobsJson`, `commonPrefixesJson`, `metadataJson`, `requiredHeadersJson`, a SAS `url` and a `nextContinuationToken` can be that long. **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and without it the call fails with an explanation instead of the database error. A delegate that changes blobs (put, copy, delete) is refused before the call when its result might exceed the limit (a blob name has up to 1024 characters, so a limit below 1024) and the engine has no JSON serializer, because a failure to store the result after Azure applied the change would make every retry repeat it. On a database other than Oracle you may raise the limit up to 4000. **Connectors** cannot do this conversion: an output mapping such as `${keysJson}` unwraps the value to a plain `String`. Map JSON results through Spin, `<operaton:outputParameter name="keys">${S(keysJson)}</operaton:outputParameter>` (a JSON variable without a length limit; `S(blobsJson)`, `S(commonPrefixesJson)`, `S(metadataJson)` and `S(requiredHeadersJson)` likewise), or narrow the listing (`prefix`, `delimiter`, a smaller `maxKeys`) so that it stays below the limit of your database. A long `url` or `nextContinuationToken` is plain text, not JSON: use the delegate for them.

**Delegates.** `AzureBlobPutDelegate`, `AzureBlobGetDelegate`, `AzureBlobListDelegate`, `AzureBlobCopyDelegate`, `AzureBlobDeleteDelegate` and `AzureBlobSasDelegate` (package `io.github.kthoms.operaton.connector.azureblob.delegate`) take the same parameters from the service task's input parameters and write the responses as process variables `<resultPrefix><Name>` (default prefix `azureBlob`: `azureBlobEtag`, `azureBlobKeysJson`, ...; only text, number and boolean results). Extra parameters: `resultPrefix`; `contentVariable` (put: name of the variable to upload; a file variable keeps its file name and content type); `targetVariable` (get: file variable that receives the blob, default `azureBlobContent`). Use `operaton:class="io.github.kthoms.operaton.connector.azureblob.delegate.AzureBlobPutDelegate"` or, with the starter, `operaton:delegateExpression="${azureBlobPutDelegate}"`. Declare the parameters as input parameters; without `operaton:inputOutput` the delegate would read all variables of the scope.

**Errors.** Every failure is an exception that reaches the engine (job retries and incident, or the caller of a synchronous start); the connector deliberately throws no BPMN error, as the S3 connector does, so a process that has to branch on a missing blob puts an error boundary or its own check around the task: `AzureBlobNotFoundException`, `AzureBlobTooLargeException`, `AzureBlobConnectorException` (unknown store, missing parameter, storage error with container, blob, error code and HTTP status). Nothing is turned into an empty result. Messages and the cause chain never contain account keys, SAS tokens or SAS signatures: the connector replaces the SDK's exception by a copy with the same class name and stack trace and a redacted message (so `instanceof` checks on SDK exception types do not work on the cause).

**Retries and idempotency.** The engine retries a failed job, and the SDK retries connection errors and 5xx responses inside one call. `azure-blob-put` overwrites, so a retry stores the blob again (a new version each time when blob versioning is on). `azure-blob-delete` is idempotent. `azure-blob-copy` copies again onto the same target. A move is not repeatable once it succeeded: if the transaction rolls back after the move, the retry finds no source and fails with `AzureBlobNotFoundException`. If the source delete of a move fails after a successful copy, the message says so; the target then exists and the source is still there. If a copy runs into `copy-timeout`, the service may still be completing it and a retry onto the same target can be refused while that copy is pending (`PendingCopyOperation`); the connector does not abort it.

**Java API.** `AzureBlobStoreRegistry` / `AzureBlobStore` expose the same operations without BPMN.

## Configuration

Stores are configured by name; a call selects one with `store`. Properties of the starter are under `operaton.extensions.connector.azure-blob.` and map one to one onto `AzureBlobConnectorPlugin` / `AzureBlobStoreConfig` setters.

Credential and endpoint names (`token`, `secret`, `url`, `password`, `accountKey`, `sasToken`, `connectionString`, `clientSecret`, `endpoint`, ... in any case) are refused as call parameters, on connectors and delegates alike.

| Property | Default | Meaning |
|---|---|---|
| `enabled` (starter) | `true` | Switches the auto-configuration off |
| `default-store` | the only store | Store used when a call names none |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. Plugin setter `setStringVariableLimit`; with an `AzureBlobStoreRegistry` passed to the plugin, the third constructor argument. See [Usage](#usage). |
| `stores.<name>.endpoint` | `https://<account-name>.blob.core.windows.net` | Blob endpoint; for Azurite `http://127.0.0.1:10000/devstoreaccount1`; no query |
| `stores.<name>.public-endpoint` | `endpoint` | Endpoint written into SAS URLs when clients reach the store under another address (same path structure as `endpoint`) |
| `stores.<name>.container` | none | Default container; a call may override it |
| `stores.<name>.connection-string` | none | Storage account connection string; exclusive with every other credential and with `endpoint` |
| `stores.<name>.account-name`, `account-key` | none | Shared key (`account-key` needs `account-name`); `account-name` alone selects an Azure identity |
| `stores.<name>.sas-token` | none | SAS token with or without the leading `?`; needs `endpoint` or `account-name` |
| `stores.<name>.tenant-id`, `client-id`, `client-secret` | none | Azure identity with a client secret (all three together) |
| `stores.<name>.managed-identity` | `false` | Azure identity limited to the managed identity of the host; `client-id` selects a user-assigned one |
| `stores.<name>.authority-host` | Azure public cloud | Microsoft Entra authority for sovereign clouds |
| `stores.<name>.max-download-bytes` | `10485760` | `azure-blob-get` fails above this size; a call may pass `maxSize`. Both must be between 1 and 2147483631 (`Integer.MAX_VALUE - 16`, downloads are held in memory); a larger value is rejected, never silently truncated |
| `stores.<name>.sas-expiry` | `PT15M` | Default lifetime of SAS URLs |
| `stores.<name>.connect-timeout` | `PT10S` | HTTP connect timeout |
| `stores.<name>.socket-timeout` | `PT60S` | Response, read and write timeout of the HTTP connection |
| `stores.<name>.copy-timeout` | `PT5M` | How long a copy may take before the call fails |
| `stores.<name>.allow-insecure-http` | `false` | Allows `http://` endpoints (also in a connection string) for hosts that are not loopback addresses. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `*.localhost` only (Azurite), so keys, SAS tokens and SAS URLs do not travel in clear text |
| `stores.<name>.max-tries` | `4` | Attempts per request including the first (1-10); the SDK retries connection errors and 5xx with exponential backoff. Worst case for one call: `max-tries` times `socket-timeout` plus the backoff (capped at 120 s per wait), while the job holds its engine transaction |
| `stores.<name>.retry-delay` | `PT4S` | Base delay of that backoff |

Exactly one way to authenticate per store, chosen in this order: `connection-string`; `account-key`; `sas-token`; otherwise an Azure identity: `client-secret` (a client secret credential), `managed-identity`, or the `DefaultAzureCredential` chain (environment variables, workload identity, managed identity, Azure CLI, ...). Contradicting settings are rejected at startup. Credentials are never logged, never part of `toString()`, and never accepted per call. The only operation-wide timeout is `copy-timeout`; every other call is bounded by the HTTP timeouts above and the retries. Configuration is validated at startup (application and engine refuse to start); the SDK client of a store is created on first use.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a document review process. An uploaded document is stored in Azure Blob Storage, a reviewer user task gets a SAS download link, approved documents are moved to an `archive/` prefix with new metadata and rejected ones are deleted. `example/compose.yaml` starts PostgreSQL and Azurite (from `connectors/azure-blob`: `docker compose -f example/compose.yaml up -d --wait`, then `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`); `./mvnw verify` runs the process end to end with Testcontainers.

## Development

```bash
cd connectors/azure-blob   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                          # whole extension incl. the example (Docker needed)
./mvnw -B -pl azure-blob-connector,connectors/azure-blob/azure-blob-connector-spring-boot-starter -am verify -Doperaton.version=2.1.6   # another Operaton version (connector and starter)
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests: unit tests, engine tests with `ProcessEngineExtension` (H2) and the store tests run against a real blob service implementation (Azurite 3.38, blob service only, via Testcontainers).

Design notes and best-guess decisions:

- Fresh implementation; the only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value in the delegates. Azure SDK for Java (`azure-storage-blob`, `azure-identity`, both MIT; versions from `azure-sdk-bom`) with the JDK HTTP client (`azure-core-http-jdk-httpclient`, MIT) instead of the default Netty client: the extension runs inside other teams' engines, and a Netty that differs from the host's would break either side.
- The structure follows the S3 connector (store registry, engine plugin, connectors plus delegates, starter). The Connect SPI instantiates connectors through `ServiceLoader` without configuration, so a connector finds its stores through the engine that runs the command: `Context.getProcessEngineConfiguration()` is caught for `IllegalStateException` (Operaton 2.2 throws outside a command, 2.0 and 2.1 return `null`; both end in the same "must run inside a process engine command" error), then the registered `AzureBlobConnectorPlugin` is looked up, also inside Spring Boot's composite plugin. There is no static state; two engines in one JVM have independent stores.
- Names: `container` for `bucket`, `azure-blob-sas` for `s3-presign`; `key` stays the name of the blob so processes can be moved between the connectors.
- Delete of a missing blob succeeds (`deleted=false`), as `s3-delete` does; a blob is deleted together with its snapshots.
- A user delegation key is requested for every SAS created with an Azure identity (no cache): one more request per call, no shared mutable state, and the key never outlives the SAS.
- Copy uses the asynchronous Copy Blob operation (polled until it completed, bounded by `copy-timeout`), which the service authorizes with the credentials of the request. A store that authenticates with a SAS token uses the synchronous copy-from-URL operation with that token appended to the source URL, because a SAS-authorized request does not authorize the source blob.
- Versions (`versionId`, `sourceVersionId`) need blob versioning on the storage account. Azurite does not implement versioning, so the version parameters are only verified to reach the service, not against a versioned container.
- Connectors read file variables as streams, which loses file name and content type; delegates can read the typed variable (`contentVariable`).
- The SDK clients hold no connection that has to be closed; `AzureBlobConnectorPlugin.close()` only makes later use of the registry fail. The starter calls it through the Spring bean lifecycle.
- What was verified, and what was not. Verified against Azurite 3.38 on Operaton 2.0.0, 2.1.6 and 2.2.2 (connector and starter): all operations, account key, connection string and SAS token authentication, account-key SAS URLs, copy and move. **Not verified against the real Azure service: Microsoft Entra authentication (client secret, managed identity, `DefaultAzureCredential`) and user delegation SAS.** Azurite serves user delegation keys only over HTTPS with OAuth; the credential selection and the signing of a user delegation SAS with an injected key are tested offline, but no real token or real user delegation key was used. **The mapping of a missing copy source to `AzureBlobNotFoundException` was verified on Azurite only**; the connector also maps `CannotVerifyCopySource` (404), which the real service may return, but that is not confirmed. Blob versions are not verified either (see above). The example was run once, on Operaton 2.2.2.
- Known limits: no streaming or block-wise transfer, no per-call credentials, no tier, lease, encryption-scope or conditional-header parameters, no batch delete, no container management.

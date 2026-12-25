# WebDAV Connector

Uploads, downloads, lists, moves, copies and deletes files on WebDAV servers from BPMN processes and starts processes from files that arrive in a folder.

## When to use

- A process must store, fetch, list, move, copy or delete a file on a WebDAV server (Nextcloud, ownCloud, Apache `mod_dav`, nginx `dav`, SharePoint document libraries, many NAS boxes): `webdav-put`, `webdav-get`, `webdav-list`, `webdav-mkcol`, `webdav-move`, `webdav-copy`, `webdav-delete`, as Connect SPI connectors or as `JavaDelegate`s.
- A file dropped in a folder should start a process or continue one: the inbound poller (stability check, at-least-once).
- Servers are named and configured once; the credentials come from the engine or application configuration and never travel in process variables.

Semantics you rely on:

- **No transaction across the engine and the server.** A WebDAV request is not part of the engine's transaction. If the transaction rolls back after a request succeeded, the job is retried and the request is repeated. `PUT`, `MKCOL`, `COPY` and `MOVE` with `overwrite` are repeatable in effect (the same file results); `MOVE` and `DELETE` without `ignoreMissing` fail the second time because the source is gone, `PUT` with `overwrite=false` fails the second time because the target exists. Put a service task that must not be repeated in its own transaction (`asyncAfter`) or make the following steps idempotent.
- **The inbound poller is at-least-once.** A file is moved, deleted or marked only after the engine call returned, so a crash in between starts a second process for the same file after the restart. The business key and the variables `webdavPath`, `webdavSize`, `webdavModifiedTime` and `webdavETag` let the process detect it.
- **Files are held in memory.** A download is read completely, capped (default 10 MiB, `max-download-bytes`), and becomes a file variable in the engine database; an upload takes at most `max-upload-bytes` (default 10 MiB). Larger files do not belong in a process: keep them on the server and pass the path.

`glob` and `regex` patterns are written by the modeller and trusted: a pathological regular expression applied to a long hostile name can keep a poller or job thread busy (patterns are capped at 512 characters). Do not map them from untrusted process data.

Not for: FTP/SFTP (see the SFTP connector), object stores (see the S3 connector), WebDAV locking (`LOCK`/`UNLOCK` and the `If:` header are not sent), CalDAV and CardDAV, or push notification (the poller polls).

## Installation

Plain engine or any application that registers engine plugins:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.webdav</groupId>
  <artifactId>webdav-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin; it supplies the named servers to the connectors and delegates:

```java
WebdavServerConfig cloud = new WebdavServerConfig();
cloud.setBaseUrl("https://cloud.example.org/remote.php/dav/files/alice/");
cloud.setUsername("alice");
cloud.setPassword(System.getenv("CLOUD_APP_PASSWORD"));   // an app password, or setBearerToken(...)
WebdavPlugin plugin = new WebdavPlugin();
plugin.setServers(Map.of("cloud", cloud));
configuration.getProcessEnginePlugins().add(plugin);      // plugin.close() after the engine
```

Spring Boot (auto-configuration, delegate beans, inbound pollers):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.webdav</groupId>
  <artifactId>webdav-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      webdav:
        servers:
          cloud:
            base-url: https://cloud.example.org/remote.php/dav/files/alice/
            username: alice
            password: ${CLOUD_APP_PASSWORD}
```

Shared engine / distribution: put `webdav-connector` into the engine's `lib/` (it has no dependency besides the engine, Operaton Connect and SLF4J that a distribution already ships). The plugin's `servers` are objects, and the engine's `bpm-platform.xml` converts plugin properties only to text, `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass of `WebdavPlugin` whose constructor calls `setServers` (with the secret from an environment variable), and name that class in `bpm-platform.xml` with no properties for the secrets; `defaultServer` can stay a plugin property.

```java
public class CloudWebdavPlugin extends WebdavPlugin {
  public CloudWebdavPlugin() {
    WebdavServerConfig cloud = new WebdavServerConfig();
    cloud.setBaseUrl("https://cloud.example.org/remote.php/dav/files/alice/");
    cloud.setUsername("alice");
    cloud.setPassword(System.getenv("CLOUD_APP_PASSWORD"));
    setServers(Map.of("cloud", cloud));
  }
}
```

```xml
<plugin>
  <class>com.example.CloudWebdavPlugin</class>
</plugin>
```

## Usage

### Connectors

Every connector takes a `server` (optional with one server or a default) and its own parameters as input parameters. Connection settings and secrets (`baseUrl`, `url`, `uri`, `endpoint`, `host`, `port`, `username`, `user`, `password`, `token`, `bearerToken`, `secret`, `authorization`, `allowInsecureHttp`, in any case) are refused on a call. A call also fails on a parameter name the operation does not accept (a typo such as `overwite` does not silently fall back to the default); the error lists the known names.

All paths are relative to the server's `base-url`, start with `/` (added when missing) and are percent-encoded by the connector, so names with spaces, umlauts or `%` work. A path with `..` or `.` segments, an empty segment (`//`), a backslash, a control character or more than 2048 characters is refused.

| Connector | Input parameters | Response parameters |
|---|---|---|
| `webdav-put` | `path`, `content` (file variable, `byte[]`, `String`, `InputStream`; a `java.io.File` or `java.nio.file.Path` is refused, it would read the engine host's disk), `createParents` (false), `overwrite` (true) | `path`, `size`, `created`, `etag` |
| `webdav-get` | `path`, `maxSize` (bytes, can only lower the server limit), `deleteAfter` (false) | `download`, `path`, `fileName`, `size`, `modifiedTime`, `etag`, `deleted` |
| `webdav-list` | `path`, `glob`, `regex`, `depth` (1), `types` (`file`; also `directory`), `maxEntries` | `entries`, `entriesJson` (name, path, relativePath, type, size, modifiedTime, etag, contentType), `names`, `namesJson`, `paths`, `pathsJson`, `count`, `truncated`, `skipped` |
| `webdav-mkcol` | `path`, `parents` (true) | `path`, `created` |
| `webdav-move` | `source`, `target`, `createParents` (false), `overwrite` (false) | `source`, `target`, `created`, `etag` |
| `webdav-copy` | `source`, `target`, `createParents` (false), `overwrite` (false) | `source`, `target`, `created`, `etag` |
| `webdav-delete` | `path`, `recursive` (false), `ignoreMissing` (false) | `path`, `deleted` |

A response parameter without a value (the `etag` of a server that does not send one, `created` of an unusual status) is part of the response with the value `null`, and a delegate writes the variable as `null` too, so a variable of an earlier call is overwritten and never keeps a stale value. Every documented response parameter is therefore set on every call.

```xml
<bpmn:serviceTask id="storeContract" name="Store contract">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="server">cloud</operaton:inputParameter>
        <operaton:inputParameter name="path">/contracts/${customer}/${fileName}</operaton:inputParameter>
        <operaton:inputParameter name="content">${execution.getVariableTyped('scan')}</operaton:inputParameter>
        <operaton:inputParameter name="createParents">true</operaton:inputParameter>
        <operaton:outputParameter name="storedPath">${path}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>webdav-put</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

`webdav-get` returns the content as `download`; pick the representation in the output mapping: `${download.fileValue}` (file variable with name and content type), `${download.text}` (UTF-8 text), `${download.bytes}`.

Behaviour worth knowing:

- **`overwrite=false` on `webdav-put`** checks that the target does not exist and sends `If-None-Match: *`. A server that ignores the header leaves a window between the check and the write in which a concurrent writer can be overwritten; use unique names where that matters.
- **`createParents`** creates the missing parent collections one `MKCOL` at a time before the request, because servers answer a `MOVE` into a missing parent differently (Apache `mod_dav` with 500, RFC 4918 asks for 409).
- **`webdav-delete`** of a collection needs `recursive=true` (it refuses otherwise, with the file left alone) and never deletes the base collection itself. `webdav-get` with `deleteAfter` deletes only after the whole file was read and only if the file is unchanged: with a strong entity tag the `DELETE` carries `If-Match`; without one (none, or a weak tag such as Apache sends) the connector asks the server for the size and modification time again right before the `DELETE` and refuses to delete a file that differs from what was read (a small window remains between that check and the `DELETE`; a file the server describes with neither size nor modification time cannot be compared and is not deleted; a server that sends neither modification time nor entity tag leaves only the size to compare, and the poller's stability check then compares the size alone). If the delete fails the call fails.
- **`webdav-list`** walks the collections with `PROPFIND` and `Depth: 1` per level (never `Depth: infinity`), at most `depth` levels (`max-list-depth` of the server), and stops at `maxEntries` or `max-list-entries` (every entry the walk returns or descends into counts, so a collection the listing descends into uses one of the entries, even when `types` does not include directories); `truncated` says whether it stopped early. A file given where a collection is expected fails the call. Entries whose names no operation of this connector can address (a control character, a backslash, an encoded slash `%2F`, a name that is not valid UTF-8 such as a Latin-1 `%E4`, or an href with an unencoded space, backslash or control character) are left out and counted in `skipped` with one WARN per listing (a file whose `PROPFIND` answer has no `getcontentlength` is listed with `size` `null`, never with a guessed `0`; a directory has `0`), so a hostile or odd name never loops an error; entries outside the base URL, on another host or with `.`/`..` segments fail the call. The answer to the `PROPFIND` of one collection must fit `max-response-bytes` (default 8 MiB, about 20,000 entries at roughly 400 bytes each): a collection with more entries fails the listing with a `WebdavFileTooLargeException` and `max-list-entries` cannot help, because the cap is applied after the answer was read. Raise `max-response-bytes` for such a collection or keep it small (see the poller).
- **A confirmed write whose answer cannot be read** (an entity tag that is longer than 128 characters or not printable ASCII, or a success status other than 201, 200 or 204 that does not say whether the target was created) completes: the server did what was asked, and failing would make the retry repeat it. The call logs a WARN without the value and sets the response parameters `etag` and `created` to null. A multi-status answer (207) to a `DELETE`, `MOVE` or `COPY` is a failure, because some of the resources were not handled.
- **Failures** (missing file, 401, 403, 409, 412, 423, 5xx, transport) throw `WebdavConnectorException` with the operation, the server name and the numeric status; the service task fails and, in an async task, creates an incident after the retries. The connector never throws a `BpmnError`: map a failure you want to handle in the model with an error boundary event on a delegate of your own, or with a retry cycle (`operaton:failedJobRetryTimeCycle`). The text of an answer, a URL, a header or a path is never part of an exception message. The original exception of a transport or XML failure is chained as a cause that keeps its class and stack trace, and those of its own causes, and drops their messages (it can quote the URL or the answer), so a TLS or connection failure is diagnosable from the stack.
- **Redirects** are followed up to `max-redirects` (default 3) only when the target has the same scheme, host and port as the `base-url` (the path may leave the base path), with the same method and the same credentials; a redirect elsewhere fails the call and the credentials are not sent there.
- **Timeouts** are explicit on every request: `connect-timeout`, `request-timeout` (until the whole answer was read, not only the first byte) and `max-call-duration` for all requests of one call together.

### Delegates

`WebdavPutDelegate`, `WebdavGetDelegate`, `WebdavListDelegate`, `WebdavMkcolDelegate`, `WebdavMoveDelegate`, `WebdavCopyDelegate`, `WebdavDeleteDelegate` (`operaton:class`, or the Spring beans `${webdavPutDelegate}` ...) take the same parameters as local variables (input parameters of the service task) and write response parameters as variables `<resultPrefix><Name>` (default prefix `webdav`: `webdavPath`, `webdavSize`; lists and maps as `...Json`). A delegate reads only the parameters of its operation and leaves every other local variable of the task alone, apart from refusing a local variable of the task scope that is named like a credential or an endpoint (the same rule as the SFTP connector; keep such names out of the scope of a WebDAV task). Delegate-only parameters: `contentVariable` (put: the variable to upload, a file variable keeps its name), `resultPrefix` and `targetVariable` (get: the file variable that receives the file, default `<prefix>Content`).

#### Long texts and the string variable limit

The engine stores a string variable in `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle, 4000 on the other databases. A longer string fails the task when the transaction ends, and a job retry repeats the WebDAV call.

- **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it the call fails with an explanation. A call that changes the server (`webdav-put`, `-mkcol`, `-move`, `-copy`, `-delete`, and `webdav-get` with `deleteAfter`) whose result might exceed the limit is refused **before** the call when the engine has no JSON serializer, because a failure to store the result after the server changed something would make every retry repeat the change. The bound counts the normalized path (the given one plus a leading `/`), the longer of `source` and `target` for `-move`/`-copy`, and 128 characters for an entity tag; a path is at most 2048 characters, so a limit of 2048 or more is never refused for a path. A read (`webdav-list`, `webdav-get` without `deleteAfter`) is never refused: it runs, and only storing a too long result fails, loudly.
- **Inbound pollers** never refuse a file because of its length: the variables `webdavServer`, `webdavFileName`, `webdavPath`, `webdavDirectory` and `webdavModifiedTime` become JSON object values when a text is over the limit; without Spin JSON such a file fails loudly like any failed handling.
- **Connectors** cannot do this conversion: an output mapping such as `${entriesJson}` unwraps the value to a plain `String`. Map long results through Spin (`${S(entriesJson)}`) or narrow the listing (`glob`, `regex`, `maxEntries`).

### Inbound poller: a file starts or continues a process

`WebdavInboundPoller` watches a collection and, for each new matching file, starts a process or correlates a message; then moves, deletes or marks the file.

- **Stability check**: a file is picked up when its size, modification time and entity tag were identical in `stable-polls` (default 2) consecutive polls, and is re-checked right before it is read. Entity tags are compared weakly: a server that sends `W/"x"` for a file written a moment ago and `"x"` later (Apache does) does not make the file look replaced. Temporary names (`*.part`, `ignore-suffixes`) and files with the mark or failed suffix are ignored. A writer that pauses longer than the poll interval defeats the check: have such writers upload under a temporary name and rename.
- **Listing cap**: `max-list-entries` of the server counts the files the poller can handle (after `glob`, `regex`, `ignore-suffixes`, mark and failed suffixes, and the processed and failed directories), so processed or marked files do not use up the cap; the directories the listing descends into (`depth` above 1) do count, one entry each. The cap does not shrink the `PROPFIND` answer, though: the whole collection is listed by the server, and an answer above `max-response-bytes` (about 20,000 entries with the default 8 MiB) fails every poll with an ERROR until the collection is smaller or the limit is raised. With `completion: mark` the marked files stay in the watched collection for ever, so prefer `move` or `delete`, or size `max-response-bytes` for the number of files you keep. If more files than the cap match, the rest is seen on later polls and a WARN is logged.
- **One node only.** There is no claim protocol: two nodes that poll the same folder each start a process for the same file. Run the poller on one node (the Spring property `enabled=false` on the others), or let the process detect the duplicate by its business key (the same file name gives the same business key).
- **Mapping**: the business key is group 1 of `business-key-pattern` applied to the file name (without a pattern: the file name). Variables (prefix `webdav`): `webdavServer`, `webdavFileName`, `webdavPath`, `webdavDirectory`, `webdavSize` (`null` when the server reports no size), `webdavModifiedTime`, `webdavETag` (when the server sent a valid entity tag of RFC 7232 of at most 128 characters; otherwise `null`, like `webdavModifiedTime` when there is none, so a correlated instance never keeps the values of an earlier file) and, with `content: file`, the file variable `webdavFile`. With `content: metadata` the file is not downloaded.
- **Engine call**: only `process-definition-key`: start an instance. Only `message-name`: correlate the message by business key to a waiting instance; a file for which no instance waits is not a failure (see Failures) and never starts a process through a message start event of the same name; the instance is looked up before the file is downloaded. Both: a file whose business key belongs to a running instance of that process continues it, any other file starts one.
- **Completion** only after the engine call returned and only for the file that was handled: right before it, the poller asks the server for the file again and, if its size, modification time or entity tag differ (another writer replaced it meanwhile), leaves the new file alone (WARN) and handles it as a new file on a later poll; `delete` also sends `If-Match` for a strong entity tag. A small window remains between that check and the `MOVE`/`DELETE`/rename. `move` to `processed-directory` (created; a taken name gets a timestamp, nothing is overwritten), `delete`, or `mark` (rename with `mark-suffix`).
- **Failures**: a file whose download or engine call fails stays and is retried each poll; after `max-attempts` (3) it is quarantined (`failed-directory`, or renamed with `failed-suffix`) and logged at ERROR. A file whose engine call succeeded but whose completion failed is not started again while the poller runs; only the completion is retried. A file for which **no process instance waits yet** (message-only mode) is not a failure: it stays, one WARN is logged, it is not downloaded and not counted: each poll checks only whether an instance waits now, and until one does the file does not use up the `batch-size`, so newer files are handled. It never counts towards `max-attempts`, so it is never quarantined for that reason and waits until an instance with its business key waits (remove it by hand if none will). A failure of the server or the network while a file is handled (no answer, a timeout, a transport error, or an HTTP status of 500 or more) is not counted as the file's failure at first: a WARN is logged and the file is tried again on the next poll. If the server fails on the stat of the file (the server itself is down), the poll ends. If the stat worked and only the download failed, the poll goes on with the next file, so one file that hangs the server does not block its folder. If two files in a row fail this way in one poll, the server is in trouble, not the files: the counts of that poll are taken back, a WARN is logged and the poll ends, so a partial outage quarantines nothing. A transient failure of a download is blamed on the file only with evidence: the same file must fail this way on `max-attempts` polls in a row (the count restarts when the file changes or its download succeeds), and in each of those polls a download of another file must have been answered (before or after the failure). Then it is logged at ERROR, counted as failed and quarantined; a quarantine move that fails is tried again on the next poll. Without such evidence (a lone file, a batch size of 1, or no other file was downloaded in that poll) the failure is taken back and counted nowhere; once the same file has failed so on `max-attempts` polls in a row, an ERROR is logged on every further poll (`failed with a server error or timeout on N polls in a row and no other download succeeded; it is not quarantined because the server may be at fault`, with the path, never the content), and the file stays until the server answers. An exception of the engine call (start or correlate), including a `WebdavConnectorException` with a 5xx status thrown by a delegate or listener of the process, is always the file's failed attempt. An unreachable server fails the poll, logged at ERROR, and polling continues. A `StackOverflowError` from the `business-key-pattern` counts as a failed attempt of its file; one from `regex` or `glob` (applied while the directory is listed) fails every poll at ERROR without quarantining anything, until the setting is fixed.

Plain Java:

```java
WebdavInboundSettings settings = WebdavInboundSettings.builder("contracts")
    .directory("/inbox").glob("contract-*.pdf")
    .businessKeyPattern("(contract-.*)\\.pdf")
    .completion(Completion.MOVE).processedDirectory("/processed")
    .processDefinitionKey("contract-intake").build();
WebdavInboundPoller poller = new WebdavInboundPoller(
    plugin.getRegistry(), "cloud", settings, engine.getRuntimeService());
poller.start();   // poller.close() on shutdown
```

## Configuration

### Server (plugin `servers` / Spring `operaton.extensions.connector.webdav.servers.<name>.*`)

| Property | Default | Meaning |
|---|---|---|
| `base-url` | | Required. `https://host/path/`; no user info, query or fragment. Plain `http` is refused except for a loopback IP literal (`127.x.y.z`, `[::1]`) or with `allow-insecure-http=true` |
| `username`, `password` | | HTTP Basic (use an app password where the server offers one) |
| `bearer-token` | | `Authorization: Bearer`; mutually exclusive with `username`/`password`; one of the two is required |
| `allow-insecure-http` | `false` | Allow credentials over plain `http` to a host that is not loopback. Anyone on the path can read them; a WARN is logged at startup |
| `connect-timeout` | `PT10S` | TCP connect |
| `request-timeout` | `PT60S` | One request, until the complete answer was read |
| `max-call-duration` | `PT5M` | All requests of one call together (at least `request-timeout`) |
| `max-download-bytes` | `10485760` | Largest file `webdav-get` and the poller load; 1 to 2147483631 (`Integer.MAX_VALUE - 16`) |
| `max-upload-bytes` | `10485760` | Largest file `webdav-put` sends; 1 to 2147483631 |
| `max-response-bytes` | `8388608` | Largest answer other than a file (a listing, an error); at least 1024 |
| `max-list-entries` | `10000` | Cap of one listing |
| `max-list-depth` | `5` | Deepest `depth` a listing may ask for, 1 to 32 |
| `max-xml-depth` | `32` | Deepest element nesting accepted in a `PROPFIND` answer, 8 to 256 |
| `max-redirects` | `3` | Same-origin redirects followed per request, 0 to 10 |

Spring only: `default-server`, `enabled` (default `true`). Plugin: `defaultServer`. `string-variable-limit` (Spring `operaton.extensions.connector.webdav.string-variable-limit`, plugin setter `setStringVariableLimit`; default `2000`): see [Long texts](#long-texts-and-the-string-variable-limit). All settings are validated at startup and the engine or application refuses to start on invalid values; the messages name the property, never its value. The settings, secrets included, are read once, through the getters, when the engine or application starts, so a later change of a configuration object has no effect and a subclass of `WebdavServerConfig` may override `getPassword()` (a vault lookup, say); to rotate a secret restart the engine or application. `WebdavServer.config()` returns a copy without `password` and `bearer-token`. Secrets are never logged and never part of an exception message or `toString()`.

### Inbound poller (`operaton.extensions.connector.webdav.inbound.<name>.*`, or `WebdavInboundSettings`)

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switch one poller off |
| `server` | default server | Server to watch |
| `directory` | | Required |
| `glob`, `regex` | | Filter on the file name (a glob with `/` matches the relative path); both given: both must match |
| `depth` | `1` | Collection levels to read, 1 to 32 and at most the server's `max-list-depth` |
| `stable-polls` | `2` | Consecutive polls with unchanged size, time and entity tag (1 disables the check) |
| `poll-interval` | `PT30S` | |
| `batch-size` | `50` | Files per poll |
| `completion` | `move` | `move`, `delete`, `mark` |
| `processed-directory` | | Required for `move`; not the watched `directory` or a directory above it |
| `failed-directory` | | Quarantine directory (not the watched `directory` or above it); without it the file is renamed with `failed-suffix` |
| `mark-suffix`, `failed-suffix` | `.processed`, `.failed` | |
| `ignore-suffixes` | `.part` | Never picked up; a blank entry is refused |
| `max-attempts` | `3` | Failed handlings before quarantine |
| `content` | `file` | `file` or `metadata` |
| `max-file-size` | server limit | Lower limit for the file variable |
| `variable-prefix` | `webdav` | |
| `process-definition-key`, `message-name`, `business-key-pattern` | | See above; one of the first two is required |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Apache httpd 2.4.62 with `mod_dav` (`httpd:2.4.62`).

## Example

[`example/`](example/): a contract scan intake. A scan dropped in `/inbox` of a WebDAV server starts a process that registers the contract in PostgreSQL, creates the customer folder with `webdav-mkcol` and stores the scan with `webdav-put`; the poller moves the dropped file to `/processed`. From `connectors/webdav`: `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (Docker needed).

## Development

```bash
cd connectors/webdav   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl webdav-connector,webdav-connector-spring-boot-starter -am verify -Doperaton.version=<x.y.z>   # one Operaton version
```

Tested against: Apache httpd 2.4.62 with `mod_dav` and `mod_dav_fs` (`httpd:2.4.62`) via Testcontainers, no mocks of the HTTP client; Docker is required. The hostile cases a real server does not give on request (redirects to another host, oversized or stalled bodies, XML with a DOCTYPE, hostile text in answers, an unreadable entity tag) run against a local stub server of the real protocol (the JDK's HTTP server). On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The throwaway credentials of the test and example server are `demo`/`demo` and the bearer token `throwaway-token`. Not tested against: Nextcloud, ownCloud, SharePoint, nginx `dav` or any other server. Their dialects differ in detail (entity tags, the status of a `MOVE` into a missing parent, locking), so try your server with the example's operations before you rely on it, and report differences; the connector keeps to RFC 4918 and treats every answer it does not understand as a failure.

Design notes and best-guess decisions:

- **No library.** The JDK `java.net.http.HttpClient` (HTTP/1.1, redirects off) with the custom methods `PROPFIND`, `MKCOL`, `COPY` and `MOVE`, and a StAX parser for the multi-status answer. A WebDAV client library (Sardine, Jackrabbit) would add a transitive dependency tree and its own XML handling for seven requests; the parser here has the DOCTYPE and external entities off, refuses a `DOCTYPE` and entity references before parsing, and has its own depth limit.
- **A connection is created per server, a session per call**; the client has no state besides the connection pool of the JDK, so the connectors are safe under the job executor.
- **Only `PROPFIND` with `Depth: 0` and `Depth: 1` is sent**, never `Depth: infinity` (many servers refuse it and it is unbounded).
- **Names are passed through as they are.** Besides control characters and backslashes (which are refused or left out), a name can hold bidirectional or other format characters (for example U+202E, right-to-left override) that make it look different from what it is. The connector does not filter them: a process that shows file names to people should not trust how a name looks (show the path in a way that escapes such characters, or check names with a pattern).
- **Size and bounds**: every list, size and depth is bounded and configurable, and each bound has a test at the limit and one over it.
- **The poller has no multi-node claim.** WebDAV has no atomic rename that fails when the source is gone on every server, so a claim protocol would be a guess. The mitigation is documented above: one node, or a business-key check.
- **Failures are exceptions or incidents, no `BpmnError`**: whether a 404 or a 412 is a business outcome depends on the process, so the connector leaves the decision to the model.
- **The `etag` and `created` results are set to null when the server's answer cannot be read** (see the behaviour list); the task completes, because failing a task after the server did the work would repeat the work. They are set to null rather than left absent, so an output mapping such as `${etag}` does not fail and a variable from an earlier call is not kept.
- **Long results:** the delegates' and the inbound poller's text values pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, `connectors/ai-llm`, which ported it from CIB seven, Apache-2.0; the file header and `NOTICE` name the same source); it is the only ported code.
- **Engine internals:** the plugin extends `AbstractProcessEnginePlugin` and the delegates read `Context.getProcessEngineConfiguration()` to find the servers of the engine that runs the task (the same approach as the SFTP connector); the inbound poller uses only the public `RuntimeService` API.
- Plain `http` to a non-loopback host needs an explicit opt-in because Basic credentials and bearer tokens would travel in the clear.
- Library choice, API and defaults are best guesses; see the design notes above.

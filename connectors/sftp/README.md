# SFTP Connector

Transfers, lists, moves and deletes files on SFTP servers from BPMN processes and starts or correlates processes from files that arrive on a server.

## When to use

- A process must hand a file to a partner or fetch one: `sftp-put`, `sftp-get`, `sftp-list`, `sftp-move`, `sftp-delete`, `sftp-mkdir`, as Connect SPI connectors or as `JavaDelegate`s.
- A file dropped on an SFTP server should start a process or continue one: the inbound poller (stability check, at-least-once).
- Servers are named and configured once, with host key verification on by default; secrets never travel in process variables.

Not for: files larger than the engine database should hold (downloads become file variables and are capped, default 10 MiB; stream such files outside the engine), FTP/FTPS, SCP, or push-style notification (the poller polls).

## Installation

Plain engine or any application that registers engine plugins:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.sftp</groupId>
  <artifactId>sftp-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

Register the plugin (it supplies the named servers to the connectors and delegates):

```java
SftpServerConfig partner = new SftpServerConfig();
partner.setHost("sftp.partner.example");
partner.setUsername("orders");
partner.setPassword(System.getenv("PARTNER_SFTP_PASSWORD"));
partner.setHostKeyFingerprint("SHA256:...");   // ssh-keygen -lf <host key>
SftpConnectorPlugin plugin = new SftpConnectorPlugin();
plugin.setServers(Map.of("partner", partner));
configuration.getProcessEnginePlugins().add(plugin);   // plugin.close() after the engine
```

Spring Boot (auto-configuration, delegate beans, inbound pollers):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.sftp</groupId>
  <artifactId>sftp-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

Shared engine / distribution: put `sftp-connector` with its dependencies (`sshd-sftp`, `sshd-core`, `sshd-common`, `bcprov-jdk18on`, `bcpkix-jdk18on`) into the engine's `lib/`. The plugin's `servers` are objects, and the engine's `bpm-platform.xml` converts plugin properties only to text, `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass of `SftpConnectorPlugin` whose constructor calls `setServers` (with secrets from environment variables, for example), and name that class in `bpm-platform.xml`; `defaultServer` can stay a plugin property there.

```java
public class PartnerSftpPlugin extends SftpConnectorPlugin {
  public PartnerSftpPlugin() {
    SftpServerConfig partner = new SftpServerConfig();
    partner.setHost("sftp.partner.example");
    partner.setUsername("orders");
    partner.setPassword(System.getenv("PARTNER_SFTP_PASSWORD"));
    partner.setHostKeyFingerprint("SHA256:...");
    setServers(Map.of("partner", partner));
  }
}
```

```xml
<plugin>
  <class>com.example.PartnerSftpPlugin</class>
  <properties>
    <property name="defaultServer">partner</property>
  </properties>
</plugin>
```

## Usage

### Connectors

Every connector takes a `server` (optional with one server or a default) and its own parameters as input parameters. Connection settings and secrets (`host`, `port`, `username`, `password`, `privateKey`, `privateKeyPassphrase`, `knownHosts`, `hostKeyFingerprint`, `strictHostKeyChecking`) are refused on a call.

A call fails on a parameter name the operation does not accept (a typo such as `overwite` does not silently fall back to the default); the error lists the known names. Credential and endpoint names (`token`, `secret`, `url`, `password`, `host`, `privateKey`, ... in any case) are refused on connectors and delegates alike. A delegate reads only the parameters of its operation from its local variables and leaves every other local variable alone, apart from refusing those credential and endpoint names.

| Connector | Input parameters | Response parameters |
|---|---|---|
| `sftp-put` | `path`, `content` (file variable, `byte[]`, `String`, `InputStream`; a `java.io.File` or `java.nio.file.Path` is refused, it would read the engine host's disk), `createParents` (false), `atomic` (true), `overwrite` (true), `permissions` (octal, e.g. `640`) | `path`, `size`, `atomic` |
| `sftp-get` | `path`, `maxSize` (bytes, can only lower the server limit), `deleteAfter` (false) | `download`, `path`, `fileName`, `size`, `modifiedTime`, `deleted` |
| `sftp-list` | `path`, `glob`, `regex`, `depth` (1), `types` (`file`; also `directory`, `symlink`, `other`), `maxEntries` | `entries`, `entriesJson` (name, path, relativePath, type, size, modifiedTime, permissions), `names`, `namesJson`, `paths`, `pathsJson`, `count`, `truncated` |
| `sftp-move` | `source`, `target`, `createParents` (false), `overwrite` (false) | `source`, `target` |
| `sftp-delete` | `path`, `recursive` (false), `ignoreMissing` (false) | `path`, `deleted` |
| `sftp-mkdir` | `path`, `parents` (true), `permissions` | `path`, `created` |

```xml
<bpmn:serviceTask id="uploadReport" name="Upload report">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="server">partner</operaton:inputParameter>
        <operaton:inputParameter name="path">/reports/${fileName}.txt</operaton:inputParameter>
        <operaton:inputParameter name="content">${report}</operaton:inputParameter>
        <operaton:inputParameter name="createParents">true</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>sftp-put</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

`sftp-get` returns the content as `download`; pick the representation in the output mapping:
`${download.fileValue}` (file variable with name and content type), `${download.text}` (UTF-8 text), `${download.bytes}`.

Behaviour worth knowing:

- **Atomic upload** (default): the file is written as `<name>.<random>.part` next to the target, permissions are applied, then it is renamed. A reader never sees a partial file under the final name. Replacing an existing file uses the OpenSSH `posix-rename` extension (or SFTP v5 overwrite); a server with neither gets the target removed first, which leaves a short gap. A failed upload removes its temporary file.
- **Download limit**: a file above the limit fails the call with `SftpFileTooLargeException` before any byte is read (and again while reading, if it grew). Nothing is truncated.
- **`deleteAfter`** deletes only after the whole file was read; if the delete fails the call fails.
- **Failures** (missing file, permission denied, auth, host key) throw `SftpConnectorException`; the service task fails and, in async tasks, creates an incident.
- A connection is opened per call, so calls are independent and safe under the job executor.

### Delegates

`SftpPutDelegate`, `SftpGetDelegate`, `SftpListDelegate`, `SftpMoveDelegate`, `SftpDeleteDelegate`, `SftpMkdirDelegate` (`operaton:class`, or the Spring beans `${sftpPutDelegate}` ...) take the same parameters as input parameters and write response parameters as variables `<resultPrefix><Name>` (default prefix `sftp`: `sftpPath`, `sftpSize`; lists and maps as `...Json`). Delegate-only parameters: `contentVariable` (put: variable to upload, a file variable keeps its name) and `targetVariable` (get: file variable receiving the file, default `<prefix>Content`).

#### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry repeats the SFTP call. `entriesJson`, `namesJson` and `pathsJson` of a listing can easily be longer.

- **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it the call fails with an explanation instead of the database error. A call that changes the server (`sftp-put`, `sftp-move`, `sftp-delete`, `sftp-mkdir`, and `sftp-get` with `deleteAfter`) whose result might exceed the limit is refused **before** the call when the engine has no JSON serializer, because a failure to store the result after the server changed something would make every retry repeat the change. The bound counts only what the call returns: `sftp-mkdir` and `sftp-delete` their `path`, `sftp-move` the longer of `source` and `target`, `sftp-put` its `path` (plus the file name of a file variable when the path ends in `/`), `sftp-get` with `deleteAfter` its `path` plus about 30 characters for the modification time; so a result that fits the limit is never refused. The message names the limit that would suffice (at most 4000). A read (`sftp-list`, `sftp-get` without `deleteAfter`) is never refused: it runs, and only storing a too long result fails, loudly. On a database other than Oracle you may raise the limit up to 4000.
- **Inbound pollers** never refuse a file because of its length: the variables `<prefix>Server`, `<prefix>FileName`, `<prefix>Path`, `<prefix>Directory` and `<prefix>ModifiedTime` become JSON object values when a text is over the limit. Without Spin JSON such a file fails loudly like any failed handling (`ERROR` log, retried, quarantined after `max-attempts`).
- **Connectors** cannot do this conversion: an output mapping such as `${entriesJson}` unwraps the value to a plain `String`, and there is no `resultVariable` parameter. Map long results through Spin instead, `<operaton:outputParameter name="entries">${S(entriesJson)}</operaton:outputParameter>` (a JSON variable without a length limit; `S(namesJson)` and `S(pathsJson)` likewise), or narrow the listing (`glob`, `regex`, `maxEntries`) so that it stays below the limit of your database.
- **Your own input parameters** are variables as well: a service task input parameter with a string value of more than 4000 characters (a very long `path`) is itself stored as a local variable and fails the same way. Pass such a value as a typed variable, for example `${execution.getVariableTyped('longPath')}`.

### Inbound poller: a file starts or continues a process

`SftpInboundPoller` watches a directory and, for each new matching file, starts a process or correlates a message; then moves, deletes or marks the file.

- **Stability check**: a file is picked up when size and modification time were identical in `stable-polls` (default 2) consecutive polls, and is re-checked right before it is read. Temporary names (`*.part`, `ignore-suffixes`) and files with the mark/failed suffix are ignored. A writer that pauses longer than the poll interval defeats the check: have such writers upload under a temporary name and rename.
- **Listing cap**: `max-list-entries` of the server counts only the files the poller can handle (after `glob`, `regex`, `ignore-suffixes`, mark and failed suffixes, the processed and failed directories and claim names), so a directory full of marked or processed files cannot starve new ones. If more files than the cap match, the rest is seen on later polls and a WARN is logged.
- **Several nodes**: nodes that poll the same directory dispatch a file once as long as one dispatch plus completion stays under `claim-timeout`; delivery remains at-least-once. Before it dispatches, a poller claims the file by renaming it atomically to `<name>.claim-<id>-<epochMillis>` (the id is unique per poller instance); the node whose rename succeeds dispatches it, the others skip it. This needs a server whose rename is atomic and fails when the source is gone (OpenSSH on a POSIX file system); a gateway onto an object store that implements rename as copy and delete can let two nodes claim the same file. With a single node nothing of this matters. The claim time comes from the polling node's clock and is compared on the other nodes, so the clocks of the nodes must agree to well within `claim-timeout` (NTP). A failed download or engine call gives the file its name back. The poller renews the claim before the engine call and before every attempt to complete. A claim older than `claim-timeout` belongs to a poller that crashed (this one after a restart included): any poller whose `glob`/`regex` matches the original name renames it back and the file is dispatched again; if the original name is taken again, the file is released as `<name>.<epochMillis>`. A live poller whose dispatch plus completion outlasts `claim-timeout` loses the claim; it drops its completion with a WARN and the file is processed twice, so set `claim-timeout` above the longest download plus engine call. Names of the form `<name>.claim-<8 hex digits>-<digits>` are reserved for claims.
- **Mapping**: the business key is group 1 of `business-key-pattern` applied to the file name (without a pattern: the file name). Variables (prefix `sftp`): `sftpServer`, `sftpFileName`, `sftpPath`, `sftpDirectory`, `sftpSize`, `sftpModifiedTime` and, with `content: file`, the file variable `sftpFile`. With `content: metadata` the file is not downloaded.
- **Engine call**: only `process-definition-key`: start an instance. Only `message-name`: correlate the message by business key to a waiting instance; a file for which no instance waits fails (see the failure handling) and never starts a process through a message start event of the same name (use `process-definition-key` to start). The poller refuses to start on an engine whose correlation builder is not the Operaton implementation class that supports this (`MessageCorrelationBuilderImpl#executionsOnly()`, present in 2.0, 2.1 and 2.2). Both: a file whose business key belongs to a running instance of that process continues it, any other file starts one.
- **Completion** only after the engine call returned: `move` to `processed-directory` (created; a taken name gets a timestamp, nothing is overwritten), `delete`, or `mark` (rename with `mark-suffix`).
- **At-least-once.** If the application stops between the engine call and the completion, the file is processed again after the restart. While the poller runs it remembers files whose engine call succeeded and retries only their completion. Make the process idempotent (business key, `sftpPath`/`sftpSize`/`sftpModifiedTime`).
- **Failures**: a file whose download or engine call fails stays and is retried each poll; after `max-attempts` (3) it is quarantined (`failed-directory`, or renamed with `failed-suffix`) and logged at ERROR. An unreachable server is logged at ERROR and polling continues.

Plain Java:

```java
SftpInboundSettings settings = SftpInboundSettings.builder("orders")
    .directory("/inbox").glob("orders-*.csv")
    .businessKeyPattern("(orders-.*)\\.csv")
    .completion(Completion.MOVE).processedDirectory("/archive")
    .processDefinitionKey("order-file-import").build();
SftpInboundPoller poller =
    new SftpInboundPoller(plugin.getRegistry().server("partner"), settings, engine.getRuntimeService(),
        plugin.getRegistry().stringVariableLimit());
poller.start();   // poller.close() on shutdown
```

## Configuration

### Server (plugin `servers` / Spring `operaton.extensions.connector.sftp.servers.<name>.*`)

| Property | Default | Meaning |
|---|---|---|
| `host`, `port` | `22` | Server |
| `username` | | Required |
| `password` | | Password authentication |
| `private-key` | | Key as PEM text (a `-----BEGIN` block) or path of a key file, optionally prefixed `file:` (OpenSSH, PKCS#8, ed25519, RSA, ECDSA; PuTTY `.ppk` is not supported); combinable with `password` (key first). A value that is neither PEM nor a readable file stops the startup without being echoed |
| `private-key-passphrase` | | For an encrypted key |
| `known-hosts` | | OpenSSH `known_hosts` file (plain or hashed). A changed key is always refused; an unknown host is refused while strict. With `strict-host-key-checking=false` an unknown host's key is accepted and appended to this file (Apache MINA's `KnownHostsServerKeyVerifier` does that), so the file must be writable by the engine's user for the entry to be kept |
| `host-key-fingerprint` | | Pinned key: `SHA256:<base64>` (`ssh-keygen -lf`) or legacy `MD5:aa:bb:...`. Mutually exclusive with `known-hosts`; a different key is always refused |
| `strict-host-key-checking` | `true` | `false` accepts unknown host keys (still refuses a changed key in `known-hosts` and a fingerprint mismatch). Without `known-hosts` and `host-key-fingerprint` the server is refused at startup unless this is `false` (tests only) |
| `connect-timeout` | `PT10S` | TCP and SSH transport |
| `auth-timeout` | `PT15S` | Authentication |
| `operation-timeout` | `PT60S` | A connection without traffic for this long is closed |
| `max-download-bytes` | `10485760` | Largest file `sftp-get` and the poller load; between 1 and 2147483631 (`Integer.MAX_VALUE - 16`, downloads are held in memory) |
| `max-list-entries` | `10000` | Cap of one listing |

Spring only: `default-server`, `enabled` (default `true`). Plugin: `defaultServer`. `string-variable-limit` (Spring `operaton.extensions.connector.sftp.string-variable-limit`, plugin setter `setStringVariableLimit`, registry constructor argument; default `2000`): the longest text a delegate or an inbound poller stores as a string variable, 1 to 4000 (2000 is the width on Oracle, 4000 on the other databases, where you may raise it); longer text becomes a JSON object value, see [Long texts](#long-texts-and-the-string-variable-limit); anything else stops the start. All settings are validated at startup and the engine or application refuses to start on invalid values. The settings, secrets included, are read once, through the getters, when the engine or application starts (or when the server is registered), so changing a configuration object afterwards has no effect, and a subclass of `SftpServerConfig` may override `getPassword()` or `getPrivateKey()` (a vault lookup, say) but the value is not looked up again: to rotate a secret restart the engine or application, or register the server again, and `SftpServer.config()` returns a copy without `password`, `private-key` and `private-key-passphrase`. The host key is verified before any credential is sent. Nothing of the operating-system user's SSH setup is used: `~/.ssh/config` (`HostName`, `Port`, `User`, `IdentityFile`, `ProxyJump`), the default keys in `~/.ssh` and an SSH agent are ignored, only the configured host, port, user and credentials count; secrets are never logged and never in exception messages or `toString()`.

### Inbound poller (`operaton.extensions.connector.sftp.inbound.<name>.*`, or `SftpInboundSettings`)

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switch one poller off |
| `server` | default server | Server to watch |
| `directory` | | Required |
| `glob`, `regex` | | Filter on the file name (a glob with `/` matches the relative path); both given: both must match |
| `depth` | `1` | Directory levels to read |
| `stable-polls` | `2` | Consecutive polls with unchanged size and time (1 disables the check) |
| `poll-interval` | `PT30S` | |
| `claim-timeout` | `PT10M` | How long a claimed file may stay claimed before another poller takes the claim over (see Several nodes) |
| `batch-size` | `50` | Files per poll |
| `completion` | `move` | `move`, `delete`, `mark` |
| `processed-directory` | | Required for `move` |
| `failed-directory` | | Quarantine directory; without it the file is renamed with `failed-suffix` |
| `mark-suffix`, `failed-suffix` | `.processed`, `.failed` | |
| `ignore-suffixes` | `.part` | Never picked up |
| `max-attempts` | `3` | Failed handlings before quarantine |
| `content` | `file` | `file` or `metadata` |
| `max-file-size` | server limit | Lower limit for the file variable |
| `variable-prefix` | `sftp` | |
| `process-definition-key`, `message-name`, `business-key-pattern` | | See above; one of the first two is required |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a nightly order file import. A CSV dropped in `/inbox` of an SFTP server starts a process that imports the rows into PostgreSQL; the poller archives the file to `/archive` and the process uploads a result report to `/reports`. From `connectors/sftp`: `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (Docker needed).

## Development

```bash
cd connectors/sftp   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl sftp-connector -am verify -Doperaton.version=<x.y.z>   # one Operaton version
```

Docker is required for the tests: a real OpenSSH server (`atmoz/sftp:debian`, OpenSSH 10.0, pinned by digest) via Testcontainers, no mocks. The image is amd64 only and runs emulated on Apple silicon; the floating `:alpine` tag is not used because its OpenSSH 10.6 aborts every login when emulated (the pre-auth seccomp sandbox is fatal since OpenSSH 10.4). On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The tests generate ed25519 keys (plain and passphrase-protected) with the server's own `ssh-keygen` and read its real host key and fingerprint. `SftpUserSshConfigTest` points MINA's home folder at a temporary `~/.ssh/config` and runs in its own surefire execution, because MINA reads that path once per JVM.

Design decisions and guesses:

- **Long results:** the delegates' and the inbound poller's text values pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`); it is the only ported code.
- **Library: Apache MINA SSHD (`sshd-sftp` 2.20) rather than mwiede/jsch.** Both are maintained and run on Java 17+. MINA is an Apache-2.0 project with active releases, has a typed SFTP client API (stat, readDir, streams, the `posix-rename` extension), pluggable `ServerKeyVerifier`s (known_hosts, pinned keys) and pluggable host configuration and identity sources; its client default reads `~/.ssh/config` and the identity files it names on every connect, so the connector replaces that resolver with an empty one and sets no key provider or agent besides the configured key. That suited the "host key verification on, secrets only from configuration" requirement; jsch's configuration is global-string based. Licenses: MINA SSHD Apache-2.0, Bouncy Castle MIT.
- **Bouncy Castle is a dependency** because MINA 2.x only supports ed25519 (OpenSSH's default host and user key) and encrypted OpenSSH private keys through it; without it an ed25519-only server cannot be reached. MINA registers the provider with the JVM when it finds it.
- A connection is opened per call (no pooling): simple, thread-safe, and a stale connection can never fail a job; the cost is one handshake per call.
- Symbolic links are listed as `symlink` and never followed; `sftp-delete` removes the link itself.
- The call parameter `maxSize` can only lower the server's `max-download-bytes`, never raise it (the server limit protects the engine database).
- Failed files are quarantined after `max-attempts`; the retry counters and the stability observations live in memory and restart with the application.
- Limits: files are held in memory on both directions; SFTP v3 has one-second timestamp granularity, so the stability check relies mainly on the size; a writer that pauses longer than the poll interval defeats it; the compose example commits a throwaway host key (`example/sftp/`), never use it elsewhere.
- Library choice, API and defaults are best guesses; see the design notes above.

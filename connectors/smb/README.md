# SMB Connector

Read, write, list, move and delete files on SMB network shares from BPMN processes and start processes from files that arrive on a share.

## When to use

- A process must hand a file to a partner system or fetch one on a Windows or Samba file share: `smb-put`, `smb-get`, `smb-list`, `smb-move`, `smb-delete`, `smb-mkdir`, as Connect SPI connectors or as `JavaDelegate`s. Typical case: a payroll process drops its export on a share and later reads the acknowledgement file that the bank system writes back.
- A file dropped on a share should start a process or continue a waiting one: the inbound poller (stability check, at-least-once).
- Servers and shares are named and configured once, with SMB 3 and signed messages by default; secrets never travel in process variables, and every path stays inside the configured share.

Semantics worth knowing before you build on it:

- **No transaction with the engine.** A file written, moved or deleted on the share stays so when the engine transaction rolls back. A job retry repeats the call: `smb-put` with the default `overwrite=true` is idempotent, `smb-move` and `smb-delete` are not (a second `smb-delete` fails unless `ignoreMissing` is set). Make steps that change the share idempotent, or put them in their own asynchronous step.
- **Files are held in memory.** Downloads become file variables and are capped (default 10 MiB, hard maximum about 2 GiB); uploads come from a variable. Stream larger files outside the engine.
- **A session per call.** No session pooling; the cost is one SMB authentication per call.
- **Replacing a file is atomic on the server** (rename with replace). A Windows server refuses to replace a file that another client has open (sharing violation); the call then fails and the job retries.

Not for: SMB 1 / CIFS-only servers (the connector speaks SMB 2.0.2 and newer, SMB 3.0 and newer by default), Kerberos or single sign-on (NTLM with a configured user only), guest or anonymous access, DFS referrals (not followed), changing permissions or ACLs, push-style notification (the poller polls), FTP, SFTP (see `connectors/sftp`) or object stores (see `connectors/s3`).

## Installation

Plain engine or any application that registers engine plugins:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.smb</groupId>
  <artifactId>smb-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin (it supplies the named servers to the connectors and delegates):

```java
SmbServerConfig bank = new SmbServerConfig();
bank.setHost("files.bank.example");
bank.setShare("exchange");
bank.setDomain("CORP");
bank.setUsername("payroll");
bank.setPassword(System.getenv("BANK_SMB_PASSWORD"));
SmbConnectorPlugin plugin = new SmbConnectorPlugin();
plugin.setServers(Map.of("bank", bank));
configuration.getProcessEnginePlugins().add(plugin);
ProcessEngine engine = configuration.buildProcessEngine();
// on shutdown: engine.close(); then plugin.close()   (the plugin owns the SMB clients; the engine does not close it)
```

Spring Boot (auto-configuration, delegate beans, inbound pollers):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.smb</groupId>
  <artifactId>smb-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Shared engine / distribution: put `smb-connector` with its dependencies (`smbj`, `bcprov-jdk18on`, `mbassador`, `asn-one`) into the engine's `lib/`. The plugin's `servers` are objects, and the engine's `bpm-platform.xml` converts plugin properties only to text, `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass of `SmbConnectorPlugin` whose constructor calls `setServers` (with secrets from environment variables, for example), and name that class in `bpm-platform.xml`; `defaultServer` can stay a plugin property there.

```java
public class BankSmbPlugin extends SmbConnectorPlugin {
  public BankSmbPlugin() {
    SmbServerConfig bank = new SmbServerConfig();
    bank.setHost("files.bank.example");
    bank.setShare("exchange");
    bank.setUsername("payroll");
    bank.setPassword(System.getenv("BANK_SMB_PASSWORD"));
    setServers(Map.of("bank", bank));
  }
}
```

```xml
<plugin>
  <class>com.example.BankSmbPlugin</class>
  <properties>
    <property name="defaultServer">bank</property>
  </properties>
</plugin>
```

## Usage

### Paths

Every path is relative to the root of the configured share, with `/` or `\` as separator; a leading slash is allowed and means the root (`/` is the share's root). Results and process variables carry the normalised form without a leading slash (`outbox/payroll-2026-12.csv`). A path that could leave the share is refused with an `SmbConnectorException` before any connection is made: a `..` segment (also `...` or `.. `, which Windows treats alike), a UNC prefix (`//server/share`), a drive letter or alternate data stream (`:`), wildcards (`* ? < > " |`) and control characters. Symbolic links are listed as `symlink` and never followed by the connector; `smb-delete` removes the link itself.

### Connectors

Every connector takes a `server` (optional with one server or a default) and its own parameters as input parameters. Connection settings and secrets (`host`, `port`, `share`, `domain`, `username`, `user`, `password`, `secret`, `token`, `url`, `minDialect`, `allowSmb2`, `signingRequired`, `encryptData`, compared case-insensitively) are refused on a call; so is a local variable of that name for a delegate. A connector also refuses every input parameter it does not know (`overwite` instead of `overwrite` fails the call instead of leaving the default in force); a delegate reads only the parameters of its operation from its local variables and leaves other locals alone.

| Connector | Input parameters | Response parameters |
|---|---|---|
| `smb-put` | `path`, `content` (file variable, `byte[]`, `String`, `InputStream`; a `java.io.File` or `java.nio.file.Path` is refused, it would read the engine host's disk), `createParents` (false), `atomic` (true), `overwrite` (true) | `path`, `size`, `atomic` |
| `smb-get` | `path`, `maxSize` (bytes, can only lower the server limit), `deleteAfter` (false) | `download`, `path`, `fileName`, `size`, `modifiedTime`, `deleted` |
| `smb-list` | `path`, `glob`, `regex`, `depth` (1), `types` (`file`; also `directory`, `symlink`, `other`), `maxEntries` | `entries`, `entriesJson` (name, path, relativePath, type, size, modifiedTime, attributes), `names`, `namesJson`, `paths`, `pathsJson`, `count`, `truncated`, `path` |
| `smb-move` | `source`, `target`, `createParents` (false), `overwrite` (false) | `source`, `target` |
| `smb-delete` | `path`, `recursive` (false), `ignoreMissing` (false) | `path`, `deleted` |
| `smb-mkdir` | `path`, `parents` (true) | `path`, `created` |

```xml
<bpmn:serviceTask id="uploadExport" name="Upload payroll export">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="server">bank</operaton:inputParameter>
        <operaton:inputParameter name="path">/outbox/payroll-${period}.csv</operaton:inputParameter>
        <operaton:inputParameter name="content">${execution.getVariableTyped('export')}</operaton:inputParameter>
        <operaton:inputParameter name="createParents">true</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>smb-put</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

`smb-get` returns the content as `download`; pick the representation in the output mapping: `${download.fileValue}` (file variable with name and content type), `${download.text}` (UTF-8 text), `${download.bytes}`.

Behaviour worth knowing:

- **Atomic upload** (default): the file is written as `<name>.<random>.part` next to the target and renamed when complete, so a reader never sees a partial file under the final name. With `overwrite=true` the rename replaces an existing file in one step; with `overwrite=false` an existing target fails the call. A failed upload removes its temporary file; when the connection is lost the removal fails as well, the `<name>.<random>.part` file stays on the share (a WARN names it, the inbound poller ignores `.part`) and an operator can delete it. `atomic=false` writes in place. A path ending in `/` or `\` takes the file name of a file variable, but only the delegates (`contentVariable`) see that name; a connector is always given the complete path.
- **Download limit**: a file above the limit fails the call with `SmbFileTooLargeException` before any byte is read (and again while reading, if it grew). Nothing is truncated. Only regular files can be read; a directory or a symbolic link fails the call.
- **`deleteAfter`** deletes only after the whole file was read; if the delete fails the call fails.
- **Time limit**: a call that takes longer than `operation-timeout` (a stalled transfer, a huge directory) fails; a listing looks at no more than 200000 directory entries, matching or not, and fails beyond that.
- **Failures** (missing file, access denied, sharing violation, authentication, missing share) throw `SmbConnectorException`; the service task fails and, in async tasks, creates an incident. Establishing the connection is retried up to three times for transport failures, never for a refusal by the server.

### Delegates

`SmbPutDelegate`, `SmbGetDelegate`, `SmbListDelegate`, `SmbMoveDelegate`, `SmbDeleteDelegate`, `SmbMkdirDelegate` (`operaton:class`, or the Spring beans `${smbPutDelegate}` ...) take the same parameters as input parameters and write response parameters as variables `<resultPrefix><Name>` (default prefix `smb`: `smbPath`, `smbSize`; lists and maps as `...Json`). Delegate-only parameters: `contentVariable` (put: variable to upload, a file variable keeps its name) and `targetVariable` (get: file variable receiving the file, default `<prefix>Content`).

#### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the task when the transaction ends, and a job retry repeats the SMB call. `entriesJson`, `namesJson` and `pathsJson` of a listing can easily be longer.

- **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it the call fails with an explanation instead of the database error. A call that changes the share (`smb-put`, `smb-move`, `smb-delete`, `smb-mkdir`, and `smb-get` with `deleteAfter`) whose result might exceed the limit is refused **before** the call when the engine has no JSON serializer, because a failure to store the result after the share changed would make every retry repeat the change. The bound counts only what the call returns: `smb-mkdir` and `smb-delete` their `path`, `smb-move` the longer of `source` and `target`, `smb-put` its `path` (plus the file name of a file variable when the path ends in `/`), `smb-get` with `deleteAfter` its `path` plus about 30 characters for the modification time; so a result that fits the limit is never refused. A read (`smb-list`, `smb-get` without `deleteAfter`) is never refused: it runs, and only storing a too long result fails, loudly. On a database other than Oracle you may raise the limit up to 4000.
- **Inbound pollers** never refuse a file because of its length: the variables `<prefix>Server`, `<prefix>FileName`, `<prefix>Path`, `<prefix>Directory` and `<prefix>ModifiedTime` become JSON object values when a text is over the limit. Without Spin JSON such a file fails loudly like any failed handling (`ERROR` log, retried, quarantined after `max-attempts`).
- **Connectors** cannot do this conversion: an output mapping such as `${entriesJson}` unwraps the value to a plain `String`, and there is no `resultVariable` parameter. Map long results through Spin instead, `<operaton:outputParameter name="entries">${S(entriesJson)}</operaton:outputParameter>` (a JSON variable without a length limit; `S(namesJson)` and `S(pathsJson)` likewise), or narrow the listing (`glob`, `regex`, `maxEntries`) so that it stays below the limit of your database.
- **Your own input parameters** are variables as well: a service task input parameter with a string value of more than 4000 characters (a very long `path`) is itself stored as a local variable and fails the same way. Pass such a value as a typed variable, for example `${execution.getVariableTyped('longPath')}`.

### Inbound poller: a file starts or continues a process

`SmbInboundPoller` watches a directory of the share and, for each new matching file, starts a process or correlates a message; then moves, deletes or marks the file.

- **Stability check**: a file is picked up when size and modification time were identical in `stable-polls` (default 2) consecutive polls, and is re-checked right before it is read. Temporary names (`*.part`, `ignore-suffixes`) and files with the mark/failed suffix are ignored. A writer that pauses longer than the poll interval defeats the check: have such writers upload under a temporary name and rename (`smb-put` does).
- **Mapping**: the business key is group 1 of `business-key-pattern` applied to the file name (without a pattern: the file name). Variables (prefix `smb`): `smbServer`, `smbFileName`, `smbPath`, `smbDirectory`, `smbSize`, `smbModifiedTime` and, with `content: file`, the file variable `smbFile`. With `content: metadata` the file is not downloaded.
- **Engine call**: only `process-definition-key`: start an instance. Only `message-name`: correlate the message by business key to a waiting instance; a file for which no instance waits fails (see the failure handling) and never starts a process through a message start event of the same name (use `process-definition-key` to start). The poller refuses to start on an engine whose correlation builder is not the Operaton implementation class that supports this (`MessageCorrelationBuilderImpl#executionsOnly()`, present in 2.0, 2.1 and 2.2). Both: a file whose business key belongs to a running instance of that process continues it, any other file starts one.
- **Completion** only after the engine call returned: `move` to `processed-directory` (created; a taken name gets a timestamp, nothing is overwritten), `delete`, or `mark` (rename with `mark-suffix`).
- **At-least-once.** If the application stops between the engine call and the completion, the file is processed again after the restart. While the poller runs it remembers files whose engine call succeeded and retries only their completion. Make the process idempotent (business key, `smbPath`/`smbSize`/`smbModifiedTime`).
- **Several nodes.** Every application node that has the starter and the `inbound.*` properties runs its own poller. Before a file is dispatched the node creates `<file>.claim` on the share (an atomic create); a node that finds the claim of another skips the file, so a file starts one process. The claim is removed after completion, after a failed dispatch and after quarantine; if a node dies, its claim expires after `claim-timeout` (default `PT10M`) and another node takes the file over (a restart of the same node waits that long as well). Delivery stays at-least-once: a takeover, or a crash between the engine call and the completion, can still start a second process. A node renews its claims once per poll while it retries a completion, so `claim-timeout` must be at least twice `poll-interval` (the startup refuses less) and longer than one engine call; a node that is still slower loses the file to another node, then drops it with a WARN (no endless ERROR) and the file can be processed twice. A takeover only concerns files that match the glob/regex and lie outside the processed and failed directories, like any file. Requirements: the share must support an atomic create of a new file (every SMB server does) and rename/delete; the claim age compares the engine host's clock with the server's modification time, so the clocks of the nodes and the file server must agree to well within `claim-timeout`. A node renews its claims once per poll while it retries a completion, so `claim-timeout` must be at least twice `poll-interval` (the startup refuses less) and longer than one engine call; a node that is still slower loses the file to another node, then drops it with a WARN (no endless ERROR) and the file can be processed twice. A takeover only concerns files that match the glob/regex and lie outside the processed and failed directories, like any file. Requirements: the share must support an atomic create of a new file (every SMB server does) and rename/delete; the claim age compares the engine host's clock with the server's modification time, so the clocks of the nodes and the file server must agree to well within `claim-timeout`. A file whose completion fails keeps its claim until the node completes it. Claim files are ignored by every poller; put them in no glob. You can also enable a watch on one node only (`inbound.<name>.enabled=false` elsewhere).
- **Failures**: a file whose download or engine call fails stays and is retried each poll; after `max-attempts` (3) it is quarantined (`failed-directory`, or renamed with `failed-suffix`) and logged at ERROR. An unreachable server is logged at ERROR and polling continues. When a message may arrive before its process waits for it (a partner that answers within seconds), raise `max-attempts` so that the retries outlast the wait.

Plain Java:

```java
SmbInboundSettings settings = SmbInboundSettings.builder("acknowledgements")
    .directory("/acknowledgements").glob("payroll-*.ack")
    .businessKeyPattern("payroll-(.*)\\.ack")
    .completion(Completion.MOVE).processedDirectory("/acknowledgements/processed")
    .messageName("bank-acknowledgement").build();
SmbInboundPoller poller =
    new SmbInboundPoller(plugin.getRegistry().server("bank"), settings, engine.getRuntimeService(),
        plugin.getRegistry().stringVariableLimit());
poller.start();   // poller.close() on shutdown
```

## Configuration

### Server (plugin `servers` / Spring `operaton.extensions.connector.smb.servers.<name>.*`)

| Property | Default | Meaning |
|---|---|---|
| `host`, `port` | `445` | Server; required `host` |
| `share` | | Required. The share name (`\\host\share`); every path is relative to its root |
| `domain` | | Authentication domain or workgroup; empty for a local account of the server |
| `username` | | Required |
| `password` | | Required (NTLM); never defaulted, logged or echoed |
| `min-dialect` | `3.0` | Oldest dialect the connection may negotiate: `3.0`, `3.0.2` or `3.1.1`. The client offers the minimum and every newer one; a server that cannot meet it is refused |
| `allow-smb2` | `false` | Opt-in that allows `min-dialect` `2.1` or `2.0.2` (no encryption, weaker signing); without it these values stop the startup |
| `signing-required` | `true` | Messages must be signed, so a man in the middle cannot alter them; `false` signs only when the server insists and logs a warning at startup |
| `encrypt-data` | `false` | Encrypt all traffic (SMB 3 AES); needs `min-dialect` 3.0 or newer. A server that cannot encrypt makes the connection fail (checked after the connect, before any file operation); the connector never falls back to plain text |
| `connect-timeout` | `PT10S` | TCP connect, per attempt: opening a connection is tried up to three times for transport failures, with pauses of 0.5 s and 1 s, so it can take three timeouts plus 1.5 s before `operation-timeout` starts for the operation |
| `operation-timeout` | `PT60S` | Response of one request, and the whole of a download, upload or listing |
| `max-download-bytes` | `10485760` | Largest file `smb-get` and the poller load; between 1 and 2147483631 (`Integer.MAX_VALUE - 16`, downloads are held in memory) |
| `max-list-entries` | `10000` | Cap of one listing |

Spring only: `default-server`, `enabled` (default `true`). Plugin: `defaultServer`. `string-variable-limit` (Spring `operaton.extensions.connector.smb.string-variable-limit`, plugin setter `setStringVariableLimit`, registry constructor argument; default `2000`): the longest text a delegate or an inbound poller stores as a string variable, 1 to 4000 (2000 is the width on Oracle, 4000 on the other databases, where you may raise it); longer text becomes a JSON object value, see [Long texts](#long-texts-and-the-string-variable-limit); anything else stops the start. All settings are validated at startup and the engine or application refuses to start on invalid values, naming the property. The settings, the password included, are read once, through the getters, when the engine or application starts (or when the server is registered), so changing a configuration object afterwards has no effect, and a subclass of `SmbServerConfig` may override `getPassword()` (a vault lookup, say) but the value is not looked up again: to rotate a secret restart the engine or application, or register the server again, and `SmbServer.config()` returns a copy without the `password`.

Security properties of the connection, all fixed: only the configured host, port, share, domain, user and password are used; authentication is NTLM only, so no Kerberos configuration (`krb5.conf`, a ticket cache) of the operating system is read; a guest or anonymous session is never accepted, also with `signing-required=false` (the connection fails when the server maps the user or password to a guest, as Samba does with `map to guest = bad user`); DFS referrals are not followed, so a share cannot send the connector to another host; the JVM's proxy settings are not used. The password is never logged, never part of an exception message and never in `toString()`.

What a process author can reach: only the named servers of the configuration and, on each, the one share configured for it, below the paths the author gives. A call cannot name a host, a share or credentials. Links that the server itself resolves (a symbolic link inside the share that points elsewhere on a Samba server with `wide links`) are the server's decision: configure the share accordingly.

### Inbound poller (`operaton.extensions.connector.smb.inbound.<name>.*`, or `SmbInboundSettings`)

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switch one poller off |
| `server` | default server | Server to watch |
| `directory` | | Required; inside the share (`/` is its root) |
| `glob`, `regex` | | Filter on the file name (a glob with `/` matches the relative path); both given: both must match |
| `depth` | `1` | Directory levels to read |
| `stable-polls` | `2` | Consecutive polls with unchanged size and time (1 disables the check) |
| `poll-interval` | `PT30S` | |
| `batch-size` | `50` | Files per poll |
| `completion` | `move` | `move`, `delete`, `mark` |
| `processed-directory` | | Required for `move`; not the root |
| `failed-directory` | | Quarantine directory; without it the file is renamed with `failed-suffix` |
| `mark-suffix`, `failed-suffix` | `.processed`, `.failed` | |
| `ignore-suffixes` | `.part` | Never picked up |
| `max-attempts` | `3` | Failed handlings before quarantine |
| `claim-timeout` | `PT10M` | Age at which another node treats a `<file>.claim` as left by a dead node |
| `content` | `file` | `file` or `metadata` |
| `max-file-size` | server limit | Lower limit for the file variable |
| `variable-prefix` | `smb` | |
| `process-definition-key`, `message-name`, `business-key-pattern` | | See above; one of the first two is required |

A directory setting that could leave the share (`..`, a UNC prefix, a drive letter) stops the startup.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Samba 4.23 (SMB 3.1.1, signed and encrypted sessions) and a Samba 4.23 restricted to SMB 2.1. A Windows file server is not part of the tests.

## Example

[`example/`](example/): a payroll payment. The process exports the month's payroll from PostgreSQL, uploads it to the bank's share (`/outbox`), waits for the acknowledgement file the bank writes to `/acknowledgements` (the inbound poller correlates it), then archives the export when the bank accepted the total or withdraws it when not. From `connectors/smb`: `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (Docker needed).

## Development

```bash
cd connectors/smb   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl smb-connector -am verify -Doperaton.version=<x.y.z>   # one Operaton version
```

Docker is required for the tests: a real Samba server (`crazymax/samba:4.23.8`, MIT-licensed image; Samba itself is GPL and only runs in the container, it is not a dependency) via Testcontainers, no mocks. On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The image's `/data` is a Docker volume, so a configuration file copied there before the start is hidden by it: the tests pass the Samba configuration in an environment variable and an entrypoint wrapper writes it. The share and `/data` are tmpfs, so no Docker volume is left behind. A second Samba container that only speaks SMB 2.1 backs the minimum dialect tests and starts on first use. `SmbSecurityTest` covers dialect, signing, encryption and authentication failures, `SmbPathsTest` and `SmbSessionTest` the refusal of every path that leaves the share.

Design decisions and guesses:

- **Shape.** The extension copies the layout, the server registry, the delegates, the inbound poller and the starter of `connectors/sftp`, so a user who knows one knows the other. The transport classes (`SmbServer`, `SmbSession`, `SmbServerConfig`, `SmbPaths`) are new.
- **Long results:** the delegates' and the inbound poller's text values pass through `internal/LongText.java` (copied from the SFTP connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`); it is the only ported code.
- **Library: smbj 0.15 (hierynomus/smbj, Apache-2.0).** It is the maintained pure-Java SMB 2/3 client with a documented API for dialects, signing, encryption and NTLM; the alternatives are `jcifs-ng` (LGPL, not allowed, `LIC-3`) and the SMB 1 oriented jcifs. Dependencies of smbj: Bouncy Castle (`bcprov-jdk18on`, MIT-style licence, the MD4/key derivation of NTLM), `mbassador` (MIT), `asn-one` (Apache-2.0). Its SLF4J API is the engine's.
- **SMB 3.0 minimum, signing required, NTLM only** are the defaults; weaker settings are opt-ins (`allow-smb2`, `signing-required=false`). NTLM only because the connector is configured per server with a user and password and must not depend on the OS's Kerberos setup; Kerberos is not offered.
- **Paths are share-relative and normalised.** Rather than accept host or share in a path, a path can only name something below the share's root; `SmbPaths.normalize` is the single chokepoint of every operation, of the poller settings and of the delegates. Results carry the normalised form without a leading slash.
- **No permission parameters.** SMB has no POSIX permission bits; `smb-list` reports the DOS attributes (`readonly`, `hidden`, `system`, `archive`) instead of `permissions`.
- **Symbolic links** are opened with the reparse-point option, so a delete removes the link and a listing reports `symlink`. Samba presents links inside the share as ordinary entries (it resolves them itself, per its `follow symlinks` and `wide links` settings), so the Samba tests check that a delete leaves the link's target alone; only a Windows server reports reparse points. That path is covered by the option, not by a test.
- Each call opens its own authenticated session and share connection (no pooling of sessions); smbj shares the TCP connection to a host between concurrent sessions, so one dropped connection fails the calls that use it at that moment. Simple and thread-safe: simple, thread-safe, and a stale connection can never fail a job; the cost is one handshake per call. `operation-timeout` is smbj's request timeout and, additionally, a deadline for the whole of one download, upload, listing or recursive delete.
- The inbound poller, `max-download-bytes`, `max-list-entries`, the `maxSize` rule (a call can only lower the server's limit) and the quarantine behaviour are the same as in the SFTP connector; the retry counters and the stability observations live in memory and restart with the application.
- Limits: files are held in memory in both directions; a listing reads at most 200000 directory entries; a writer that pauses longer than the poll interval defeats the stability check; the example commits a throwaway account (`payroll`/`payroll`), never use it elsewhere.
- Library choice, API and defaults are best guesses; see the design notes above.

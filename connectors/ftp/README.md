# FTP Connector

Transfers, lists, renames and deletes files on FTP and FTPS servers from BPMN processes and starts or correlates processes from files that arrive on a server.

## When to use

- A process must hand a file to a partner or fetch one from a server that only offers FTP or FTPS: `ftp-put`, `ftp-get`, `ftp-list`, `ftp-move`, `ftp-delete`, `ftp-mkdir`, as Connect SPI connectors or as `JavaDelegate`s.
- A file dropped on an FTP server should start a process or continue one: the inbound poller (stability check, at-least-once, done and error folders).
- Servers are named and configured once. **TLS (FTPS) with certificate and host name verification is the default**; clear-text FTP needs an explicit opt-in per server. Secrets never travel in process variables.

Not for: files larger than the engine database should hold (downloads become file variables and are capped, default 10 MiB; stream such files outside the engine), SFTP (use the [SFTP connector](../sftp/)), SCP, FTPS with client certificates, or push-style notification (the poller polls).

## Installation

Plain engine or any application that registers engine plugins:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.ftp</groupId>
  <artifactId>ftp-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin (it supplies the named servers to the connectors and delegates):

```java
FtpServerConfig partner = new FtpServerConfig();
partner.setHost("ftp.partner.example");
partner.setUsername("orders");
partner.setPassword(System.getenv("PARTNER_FTP_PASSWORD"));
partner.setTrustStore("/etc/operaton/partner-trust.p12");   // omit to trust what the JVM trusts
partner.setTrustStorePassword(System.getenv("PARTNER_TRUST_PASSWORD"));
FtpConnectorPlugin plugin = new FtpConnectorPlugin();
plugin.setServers(Map.of("partner", partner));
configuration.getProcessEnginePlugins().add(plugin);   // plugin.close() after the engine
```

Spring Boot (auto-configuration, delegate beans, inbound pollers):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.ftp</groupId>
  <artifactId>ftp-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton.extensions.connector.ftp:
  default-server: partner
  servers:
    partner:
      host: ftp.partner.example
      username: orders
      password: ${PARTNER_FTP_PASSWORD}
      trust-store: /etc/operaton/partner-trust.p12
      trust-store-password: ${PARTNER_TRUST_PASSWORD}
```

Shared engine / distribution: put `ftp-connector` and its dependency `commons-net` into the engine's `lib/`. The plugin's `servers` are objects, and the engine's `bpm-platform.xml` converts plugin properties only to text, `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass of `FtpConnectorPlugin` whose constructor calls `setServers` (with secrets from environment variables, for example), and name that class in `bpm-platform.xml`; `defaultServer` can stay a plugin property there. The subclass is registered by class name with no properties in `FtpSharedEnginePluginTest`.

```java
public class PartnerFtpPlugin extends FtpConnectorPlugin {
  public PartnerFtpPlugin() {
    FtpServerConfig partner = new FtpServerConfig();
    partner.setHost("ftp.partner.example");
    partner.setUsername("orders");
    partner.setPassword(System.getenv("PARTNER_FTP_PASSWORD"));
    partner.setTrustStore("/etc/operaton/partner-trust.p12");
    partner.setTrustStorePassword(System.getenv("PARTNER_TRUST_PASSWORD"));
    setServers(Map.of("partner", partner));
  }
}
```

```xml
<plugin>
  <class>com.example.PartnerFtpPlugin</class>
  <properties>
    <property name="defaultServer">partner</property>
  </properties>
</plugin>
```

## Usage

### Connectors

Every connector takes a `server` (optional with one server or a default) and its own parameters as input parameters. Connection settings and secrets (`host`, `port`, `username`, `password`, `trustStore`, `trustStorePassword`, `security`, `allowPlainFtp`, `verifyHostname`, `passiveMode`, ...) are refused on a call.

A call fails on a parameter name the operation does not accept (a typo such as `overwite` does not silently fall back to the default); the error lists the known names. Credential and endpoint names (`token`, `secret`, `url`, `password`, `host`, ... in any case) are refused on connectors and delegates alike. A delegate reads only the parameters of its operation from its local variables and leaves every other local variable alone, apart from refusing those credential and endpoint names.

| Connector | Input parameters | Response parameters |
|---|---|---|
| `ftp-put` | `path`, `content` (file variable, `byte[]`, `String`, `InputStream`; a `java.io.File` or `java.nio.file.Path` is refused, it would read the engine host's disk), `createParents` (false), `atomic` (true), `overwrite` (true) | `path`, `size`, `atomic` |
| `ftp-get` | `path`, `maxSize` (bytes, can only lower the server limit), `deleteAfter` (false) | `download`, `path`, `fileName`, `size`, `modifiedTime`, `deleted` |
| `ftp-list` | `path`, `glob`, `regex`, `depth` (1), `types` (`file`; also `directory`, `symlink`, `other`), `maxEntries` | `entries`, `entriesJson` (name, path, relativePath, type, size, modifiedTime), `names`, `namesJson`, `paths`, `pathsJson`, `count`, `truncated` |
| `ftp-move` | `source`, `target`, `createParents` (false), `overwrite` (false) | `source`, `target` |
| `ftp-delete` | `path`, `recursive` (false), `ignoreMissing` (false) | `path`, `deleted` |
| `ftp-mkdir` | `path`, `parents` (true) | `path`, `created` |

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
      <operaton:connectorId>ftp-put</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

`ftp-get` returns the content as `download`; pick the representation in the output mapping:
`${download.fileValue}` (file variable with name and content type), `${download.text}` (UTF-8 text), `${download.bytes}`.

Behaviour worth knowing:

- **Atomic upload** (default): the file is written as `<name>.<random>.part` next to the target, then renamed. A reader never sees a partial file under the final name. FTP has no "rename over an existing file", so replacing a file (an upload with `overwrite`, a move with `overwrite`) follows the **backup-rename protocol**: the existing target is renamed to `<name>.<random>.bak`, the new file is renamed onto the target name, then the backup is deleted. There is a short gap in which the target name does not exist, but **the old content is never deleted before the new content has the final name**. If the second rename fails, the backup is renamed back and the call fails. A failed upload removes its temporary file. A target that is a directory is never replaced (the call fails). Without `atomic` an upload writes in place: a failed or interrupted upload can leave a partial file under the final name, and so does a connection that drops in the middle of the transfer.
- **Recovery**: only if the engine host or the server dies in the short gap, or the connection drops so that even the restoring rename fails (the call then fails with a message that says so, without the file names), a file `<name>.<random>.bak` (the previous content) and `<name>.<random>.part` (the new content) can stay next to the target. Rename the `.bak` back to `<name>` to restore the old content, or the `.part` to `<name>` to complete the new one, then delete the other. `ftp-list` and the poller treat those names like any other file (the poller ignores `.part` by default): add `.bak` to `ignore-suffixes` of a poller that watches such a directory.
- **Retries and idempotency**: nothing retries a failed call by itself except the connect (three attempts on transport failures; see below). When a process retries a task (an incident that is resolved, a job retry) the call runs again: an `ftp-put` with `overwrite` writes the same content again (idempotent), an `ftp-move` with `overwrite=false` fails on the retry if the first attempt moved the file but the answer was lost (the source is gone, or the target exists), an `ftp-delete` with `ignoreMissing=false` fails on the retry if the first attempt deleted the file, and an `ftp-put` with `overwrite=false` fails because the file is already there. Set `ignoreMissing`/`overwrite` so that the retry is harmless, or make the process check with `ftp-list` first.
- **A session that failed in the middle of a transfer is unusable**: after a timeout, a dropped connection, a stalled data connection or a missing completion reply the session refuses further commands (a late reply of the old command would otherwise be read as the answer to the next one) and the caller opens a new one. Every connector and delegate opens one session per call; the inbound poller replaces its session by itself and the next call works over a new connection.
- **Download limit**: a file above the limit fails the call with `FtpFileTooLargeException` before any byte is read (and again while reading, if it grew). Nothing is truncated.
- **`deleteAfter`** deletes only after the whole file was read; if the delete fails the call fails (nothing was lost: the file is still on the server).
- **Missing and forbidden**: FTP answers `550` both for "does not exist" and "not allowed". `ftp-delete` with `ignoreMissing` and a listing of a missing directory read it as missing; every other operation fails with the reply code.
- **Failures** (missing file, permission denied, login, TLS) throw `FtpConnectorException` (`FtpTlsException` for a failed TLS handshake); the service task fails and, in async tasks, creates an incident. The message names the server, the operation, the path and the reply code, **never the text of the server's reply** (it is logged at DEBUG only: it can hold anything and would land in the process history). The same holds for the cause chain of the exception: the exceptions of the FTP library carry the server's reply text as their message, so the connector keeps only the kind (class name) and the stack trace, and the reply code in the message.
- **After the server confirmed a change, nothing fails the call (upload, move, delete, mkdir).** The response parameters (`path`, `size`, `atomic`, `source`, `target`, `deleted`, `created`) come from the call's own parameters and from the server's confirmation already received. The only step that runs afterwards is ending the connection (`QUIT`), and a server that drops the connection instead of answering it gives a `WARN` log (`FTP server '<name>' did not acknowledge the end of the session ...; the operation itself completed`) and no failure and no unset variable. In `ftp-get` and in listings the `modifiedTime` of an entry the server does not report is unset (`null`), the call does not fail.
- A connection is opened per call, so calls are independent and safe under the job executor.

### Delegates

`FtpPutDelegate`, `FtpGetDelegate`, `FtpListDelegate`, `FtpMoveDelegate`, `FtpDeleteDelegate`, `FtpMkdirDelegate` (`operaton:class`, or the Spring beans `${ftpPutDelegate}` ...) take the same parameters as input parameters and write response parameters as variables `<resultPrefix><Name>` (default prefix `ftp`: `ftpPath`, `ftpSize`; lists and maps as `...Json`). Delegate-only parameters: `contentVariable` (put: variable to upload, a file variable keeps its name) and `targetVariable` (get: file variable receiving the file, default `<prefix>Content`).

#### Long texts and the string variable limit

The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases. A longer string fails the task when the transaction ends, and a job retry repeats the FTP call. `entriesJson`, `namesJson` and `pathsJson` of a listing can easily be longer.

- **Delegates** store every text longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start) as an object value in the JSON data format, which reads back as the same `String`. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it the call fails with an explanation instead of the database error. A call that changes the server (`ftp-put`, `ftp-move`, `ftp-delete`, `ftp-mkdir`, and `ftp-get` with `deleteAfter`) whose result might exceed the limit is refused **before** the call when the engine has no JSON serializer, because a failure to store the result after the server changed something would make every retry repeat the change. A read (`ftp-list`, `ftp-get` without `deleteAfter`) is never refused: it runs, and only storing a too long result fails, loudly. On a database other than Oracle you may raise the limit up to 4000.
- **Inbound pollers** never refuse a file because of its length: the variables `<prefix>Server`, `<prefix>FileName`, `<prefix>Path`, `<prefix>Directory` and `<prefix>ModifiedTime` become JSON object values when a text is over the limit. Without Spin JSON such a file fails loudly like any failed handling (`ERROR` log, retried, quarantined after `max-attempts`).
- **Connectors** cannot do this conversion: an output mapping such as `${entriesJson}` unwraps the value to a plain `String`, and there is no `resultVariable` parameter. Map long results through Spin instead, `<operaton:outputParameter name="entries">${S(entriesJson)}</operaton:outputParameter>`, or narrow the listing (`glob`, `regex`, `maxEntries`) so that it stays below the limit of your database.
- **Your own input parameters** are variables as well: a service task input parameter with a string value of more than 4000 characters is itself stored as a local variable and fails the same way. Pass such a value as a typed variable.

### Inbound poller: a file starts or continues a process

`FtpInboundPoller` watches a directory and, for each new matching file, starts a process or correlates a message; then moves, deletes or marks the file.

- **Stability check**: a file is picked up when size and modification time were identical in `stable-polls` (default 2) consecutive polls, and is re-checked right before it is read. Temporary names (`*.part`, `ignore-suffixes`) and files with the mark/failed suffix are ignored. A writer that pauses longer than the poll interval defeats the check: have such writers upload under a temporary name and rename.
- **Listing cap**: `max-list-entries` of the server counts only the files the poller can handle (after `glob`, `regex`, `ignore-suffixes`, mark and failed suffixes, the processed and failed directories and claim names), so a directory full of marked or processed files cannot starve new ones. A directory with more than `max-directory-entries` entries is refused (see the server settings).
- **Several nodes**: nodes that poll the same directory dispatch a file once as long as one dispatch plus completion stays under `claim-timeout`; delivery remains at-least-once. Before it dispatches, a poller claims the file by renaming it to `<name>.claim-<id>-<epochMillis>`; the node whose `RNFR`/`RNTO` succeeds dispatches it, the others skip it. FTP has no atomic rename guarantee in the protocol: with a single node nothing of this matters, and with several nodes use a server whose rename of a missing source fails (most do). The claim time comes from the polling node's clock and is compared on the other nodes, so the clocks must agree to well within `claim-timeout` (NTP). A failed download or engine call gives the file its name back. A claim older than `claim-timeout` belongs to a poller that crashed: any poller whose `glob`/`regex` matches the original name renames it back and the file is dispatched again. A live poller whose dispatch plus completion outlasts `claim-timeout` loses the claim; it drops its completion with a WARN and the file is processed twice, so set `claim-timeout` above the longest download plus engine call. Names of the form `<name>.claim-<8 hex digits>-<digits>` are reserved for claims; a claim whose time has more than 18 digits (it cannot be a time) counts as an expired claim.
- **Mapping**: the business key is group 1 of `business-key-pattern` applied to the file name (without a pattern: the file name). Variables (prefix `ftp`): `ftpServer`, `ftpFileName`, `ftpPath`, `ftpDirectory`, `ftpSize`, `ftpModifiedTime` and, with `content: file`, the file variable `ftpFile`. With `content: metadata` the file is not downloaded.
- **Engine call**: only `process-definition-key`: start an instance. Only `message-name`: correlate the message by business key to a waiting instance; a file for which no instance waits fails (see the failure handling). The poller refuses to start on an engine whose correlation builder is not the Operaton implementation class that supports this (`MessageCorrelationBuilderImpl#executionsOnly()`, present in 2.0, 2.1 and 2.2). Both: a file whose business key belongs to a running instance **of that process definition** continues it (the message is correlated to that instance only, never to an instance of another process that waits for the same message and has the same business key), any other file starts a new instance; more than one running instance of the definition with that business key fails the file (see the failure handling). With only `message-name` the message is correlated by business key across all process definitions: name the definition (`process-definition-key` as well) when several processes wait for the same message. Whoever writes the files chooses the file name and with it the business key: only let writers you trust drop files in the directory.
- **Completion** only after the engine call returned: `move` to `processed-directory` (created; a taken name gets a timestamp, nothing is overwritten), `delete`, or `mark` (rename with `mark-suffix`).
- **At-least-once.** If the application stops between the engine call and the completion, the file is processed again after the restart. While the poller runs it remembers files whose engine call succeeded and retries only their completion. Make the process idempotent (business key, `ftpPath`/`ftpSize`/`ftpModifiedTime`).
- **Slow servers**: a whole poll is bounded by `call-timeout` of the server. When it passes, the connections are closed, the remaining files wait for the next poll, a file that was cut off is not counted as a failed attempt, and a claim that could not be released is taken over after `claim-timeout`.
- **Failures**: a file whose download or engine call fails stays and is retried each poll; after `max-attempts` (3) it is quarantined (`failed-directory`, or renamed with `failed-suffix`) and logged at ERROR. An unreachable server is logged at ERROR and polling continues.

Plain Java:

```java
FtpInboundSettings settings = FtpInboundSettings.builder("orders")
    .directory("/inbox").glob("orders-*.csv")
    .businessKeyPattern("(orders-.*)\\.csv")
    .completion(Completion.MOVE).processedDirectory("/archive")
    .processDefinitionKey("order-file-import").build();
FtpInboundPoller poller =
    new FtpInboundPoller(plugin.getRegistry().server("partner"), settings, engine.getRuntimeService(),
        plugin.getRegistry().stringVariableLimit());
poller.start();   // poller.close() on shutdown
```

## Configuration

### Server (plugin `servers` / Spring `operaton.extensions.connector.ftp.servers.<name>.*`)

| Property | Default | Meaning |
|---|---|---|
| `host`, `port` | `21` (`990` with `implicit-tls`) | Server |
| `username`, `password` | | Required (anonymous login is not supported) |
| `security` | `explicit-tls` | `explicit-tls` (`AUTH TLS` on the normal port, before the user name), `implicit-tls` (TLS from the first byte, usually port 990), `none` (clear text, needs `allow-plain-ftp`). The control and the data connections are protected (`PBSZ 0`, `PROT P`) |
| `allow-plain-ftp` | `false` | Must be `true` for `security: none`. Setting it with a TLS mode stops the start (it would be a leftover that makes a later downgrade look intended) |
| `trust-store`, `trust-store-password`, `trust-store-type` | JVM trust store, , `PKCS12` | Trust store (`PKCS12` or `JKS`) with the server's certificate or its CA. Without it the JVM's own trust store decides; a self-signed certificate is then refused. Not allowed with `security: none` |
| `tls-protocols` | `TLSv1.3,TLSv1.2` | TLS versions offered, a comma-separated list of `TLSv1.3` and `TLSv1.2`. See "TLS session reuse" below. No effect with `security: none` |
| `verify-hostname` | `true` | Check the certificate against `host`. `false` still validates the chain and the validity dates, but then any certificate the trust store accepts is accepted for any host (a man in the middle with such a certificate is not detected); the connector logs a WARN at startup. Not allowed with `security: none` |
| `passive-mode` | `true` | Passive transfers. The address in the server's `PASV` reply is **ignored**: the data connection always goes to `host` (a server cannot redirect the engine to another host). `false` selects active mode (the server connects back; usually blocked by firewalls and NAT) |
| `mlsd` | `true` | Use `MLSD`/`MLST` when the server advertises them (exact times, types, sizes); `false` or a server without them uses `LIST` |
| `system-key` | auto-detect | Layout of `LIST` output (`UNIX`, `NT`, `VMS`, ...), used when `MLSD` is not used. Set it when the server's `SYST` answer is wrong |
| `server-time-zone` | `UTC` | Time zone of the `LIST` timestamps, which carry none and have minute resolution (`MLSD` times are UTC) |
| `control-encoding` | `UTF-8` | Charset of paths and listings |
| `connect-timeout` | `PT10S` | TCP connect and TLS handshake |
| `operation-timeout` | `PT60S` | A connection without traffic for this long fails the call |
| `call-timeout` | `PT10M` | The longest a whole call may take: all connection attempts (retries included), the login and the transfer. At least `operation-timeout`, at most `PT24H`. Unlike `operation-timeout` it does not restart with every byte: a server that trickles data, or stops reading an upload, is cut off at this deadline. At the deadline the raw TCP connections of the call (control and data, also while a connection is being made, whatever `connect-timeout` is, and during a TLS handshake; in active mode (`passive-mode: false`) also the listening socket the server is to connect back to, so a server that never connects back cannot hold the call past the deadline) are closed and the call fails with a message that names the server and the limit; no `QUIT` is sent. The inbound poller has one deadline per poll (see the poller section). Resolving the host name is not interruptible and is not under the deadline (it is bounded by the resolver). The watchdog is one shared daemon thread and one scheduled task per call, cancelled when the call ends. |
| `max-download-bytes` | `10485760` | Largest file `ftp-get` and the poller load; between 1 and 2147483631 (`Integer.MAX_VALUE - 16`, downloads are held in memory) |
| `max-list-entries` | `10000` | Cap of one listing result |
| `max-directory-entries` | `100000` | A directory with more entries fails the listing (and makes the session unusable, as after any aborted transfer) instead of filling the engine's memory; lines longer than 8192 characters are refused |

Spring only: `default-server`, `enabled` (default `true`). Plugin: `defaultServer`. `string-variable-limit` (Spring `operaton.extensions.connector.ftp.string-variable-limit`, plugin setter `setStringVariableLimit`, registry constructor argument; default `2000`): the longest text a delegate or an inbound poller stores as a string variable, 1 to 4000; longer text becomes a JSON object value, see [Long texts](#long-texts-and-the-string-variable-limit); anything else stops the start. All settings are validated at startup and the engine or application refuses to start on invalid values (an unreadable trust store, a wrong trust-store password, an unknown time zone). The settings, secrets included, are read once, through the getters, when the engine or application starts (or when the server is registered), so changing a configuration object afterwards has no effect, and a subclass of `FtpServerConfig` may override `getPassword()` (a vault lookup, say) but the value is not looked up again: to rotate a secret restart the engine or application, or register the server again, and `FtpServer.config()` returns a copy without `password` and `trust-store-password`. The TLS handshake and the certificate check happen **before** the user name and password are sent: a server with an untrusted or mismatching certificate never sees a credential. Secrets are never logged and never in exception messages or `toString()`. The control connection (plain and TLS) requires CR LF line ends, as the protocol says: a bare LF or CR does not end a line and counts toward the line limit. Time is bounded twice: `operation-timeout` is an idle limit, and `call-timeout` is the deadline of the whole call, so a server that keeps sending slowly cannot hold an engine thread longer than that. The control connection is bounded: a reply line of more than 8192 characters, or a reply of more than 1000 lines without its last line (the welcome message and the answer to `AUTH TLS` included), fails the call with a message that names the server and the limit but not the server's text, and the session is unusable. A server entry that sends the password in clear text (`security: none` with `allow-plain-ftp`) or that switches `verify-hostname` off is logged at WARN when it is registered (never with a secret). A path that contains a control character (the C0 characters including line break, NUL and TAB, DEL, or a C1 character) is refused before any command is sent (FTP commands are lines: it would be command injection), and a listing entry whose name contains `/` or a control character is skipped with a WARN. **There is no base directory limit**: a call may name any path the FTP account can reach, and the permissions of the FTP account (a chroot on the server, read-only folders) are the boundary, exactly as in the SFTP connector; give each server entry an account that can reach only what processes need.

### Inbound poller (`operaton.extensions.connector.ftp.inbound.<name>.*`, or `FtpInboundSettings`)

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
| `variable-prefix` | `ftp` | |
| `process-definition-key`, `message-name`, `business-key-pattern` | | See above; one of the first two is required |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against vsftpd 3.0.5 (the image `garethflowers/ftp-server:0.10.0`, plain and explicit FTPS) and Apache MINA FtpServer 1.2.1 (plain, explicit and implicit TLS, `MLSD`); ProFTPD, Pure-FTPd, FileZilla Server and IIS are not part of the tests.

## Example

[`example/`](example/): a nightly order file import. A CSV dropped in `/inbox` of an FTPS server (explicit TLS, certificate verified against a trust store) starts a process that imports the rows into PostgreSQL; the poller archives the file to `/archive` and the process uploads a result report to `/reports`. The partner's server is the vsftpd image of the tests (explicit FTPS required). From `connectors/ftp`: `./mvnw install -Dmaven.test.skip`, `java -cp example/target/classes io.github.kthoms.operaton.connector.ftp.example.DemoSetup` (writes a throwaway certificate and the vsftpd configuration), `docker compose -f example/compose.yaml up -d --wait` (PostgreSQL and the FTPS server), `./mvnw -pl example spring-boot:run`, `./mvnw verify` (Docker needed for PostgreSQL and the FTPS server).

## Development

```bash
cd connectors/ftp   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl ftp-connector -am verify -Doperaton.version=<x.y.z>   # one Operaton version
```

The passwords in the tests (`demo-secret-9f3`, the trust store password `changeit`) and the certificates the tests generate are throwaway test values: nothing in them protects anything.

**Tested against** real FTP and FTPS servers, not a mock. **vsftpd 3.0.5** (the image `garethflowers/ftp-server:0.10.0`, started by Testcontainers, so the `*IT` tests need Docker) runs plain and with explicit FTPS (a self-signed certificate that the tests generate with the JDK's `keytool`, trusted through the connector's trust store, `force_local_data_ssl` and `require_ssl_reuse`) and is driven by the whole operation suite (login, put atomic and overwriting, get, list, move, delete, mkdir, concurrent calls, large files), in `VsftpdPlainIT` and `VsftpdTlsIT`. vsftpd has no `MLSD`/`MLST`, so these runs list with `LIST` (the Unix layout). **Apache MINA FtpServer 1.2.1** (Apache-2.0, test scope) runs embedded in the unit tests, plain, with explicit TLS and with implicit TLS, for `MLSD` and for fault injection (a refused or dropped command, a dropped connection in the middle of an upload or download); the tests that only need MINA do not need Docker. MINA is lenient where other servers are not (it lets the user write everywhere below its root and does not enforce an order of commands), and a few of its answers are its own (`MLST` of a missing path gives `501`, a missing directory gives `450` for `LIST` and an empty `MLSD` listing, an upload into a missing directory fails with `551` after `150`); the connector reads those as "missing", but ProFTPD, Pure-FTPd, FileZilla Server and IIS have not been run against it: run the operations you use against a staging account of such a server first; an unknown reply fails loudly with its reply code and never counts as success. Hostile or broken servers (a reply text that must not appear in messages, a malformed reply, a `PASV` reply pointing at another host, a listing with symbolic links and control characters, a missing `226`, a stalled data connection) are played by a scripted socket server in the tests. Engine behaviour is tested in an embedded Operaton engine of each declared minor (2.0.0, 2.1.6, 2.2.3), the inbound poller against the embedded FTP server and the example against PostgreSQL and the vsftpd image in Testcontainers containers (Colima: set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`).

Design decisions and guesses:

- **Long results:** the delegates' and the inbound poller's text values pass through `internal/LongText.java` (copied from the AI LLM connector of this repository, which ported it from CIB seven, Apache-2.0, see `NOTICE`); it is the only ported code.
- **Library: Apache Commons Net 3.13 (Apache-2.0)**, the standard Java FTP/FTPS client, as required. Its defaults are not safe enough for this connector, so they are overridden: the default FTPS trust manager only checks validity dates (a trust manager from the configured trust store, or the JVM's, is always set), host name checking is switched on, the address of the `PASV` reply is ignored (also when the JVM property `org.apache.commons.net.ftp.ipAddressFromPasvResponse` is set), the data connection is protected with `PROT P`, and the error text of the server is not echoed into messages.
- **Clear-text FTP is refused unless `allow-plain-ftp: true`** (and then it is the only thing TLS settings may not be combined with). There is no "try TLS, fall back to plain": that is a downgrade attack.
- **No atomic create-if-absent and no atomic rename-over in FTP.** An upload without `overwrite` and a move without `overwrite` check first (a race with another writer remains), and an overwriting move or upload removes the target first, which leaves a short gap without the file.
- **No `permissions` parameter** (unlike the SFTP connector): FTP has no standard way to set them (`SITE CHMOD` is an extension of some servers).
- **TLS session reuse:** servers such as vsftpd (`require_ssl_reuse=YES`) refuse a data connection whose TLS session is not the one of the control connection (`522 SSL connection failed: session reuse required`). The connector makes every data connection resume the control connection's session (the JDK looks the session up by the host name and the port of the control connection; see `TlsSessionReuse` and `ResumingSslSocket`, public JDK API only). Tested against vsftpd 3.0.5 with `require_ssl_reuse=YES`, with two conditions that come from the JDK and vsftpd 3.0.5, not from the connector: (1) vsftpd sends TLS 1.2 session tickets with a lifetime the JDK discards and then issues no session id, so start the JVM with `-Djdk.tls.client.enableSessionTicketExtension=false` (the JDK then uses session ids); without it the transfers of such a server are refused, and (2) with TLS 1.3 the JDK uses each session ticket once and a server that sends one or two tickets runs out after a few data connections, so set `tls-protocols: TLSv1.2` for such a server. A server without `require_ssl_reuse` needs neither. If the server still refuses, the call fails with the reply code `522`/`425` and the connector's message.
- **Limitations:** FTPS with a client certificate is not supported (use the [SFTP connector](../sftp/) or a gateway that terminates FTPS); files are held in memory in both directions; `LIST` timestamps have minute resolution, so the stability check relies mainly on the size there.
- A connection is opened per call (no pooling): simple, thread-safe, and a stale connection can never fail a job; the cost is one handshake per call. Transport failures while connecting are retried three times, a refused login, an untrusted certificate, a refused TLS setup or an unsuccessful reply (`421` included) never.
- **Without `MLST`** (`mlsd: false`, or a server that does not advertise it, vsftpd for one) every existence check and every lookup of a single path (`ftp-delete`, `ftp-move` with `overwrite=false`, the poller's moves, `ftp-put` with `overwrite=false` or `createParents`) lists the parent directory, which is bounded by `max-directory-entries`; a directory with very many entries makes each of these calls as slow as one listing of it. Keep the directories a process works in small (a processed folder that grows forever is the usual cause), or use a server with `MLST`.
- Symbolic links are listed as `symlink` and never followed; `ftp-delete` removes the link itself. This includes the links that `MLSD` reports as `OS.unix=slink` (and other link types), which Commons Net cannot parse and the connector reads as a link. A recursive `ftp-delete` goes at most 64 directory levels deep and fails with an error above that, and never enters a link or any entry that is not a plain directory.
- The call parameter `maxSize` can only lower the server's `max-download-bytes`, never raise it (the server limit protects the engine database).
- Failed files are quarantined after `max-attempts`; the retry counters and the stability observations live in memory and restart with the application.
- No internal engine API is used beyond what the SFTP connector already uses for the poller (`MessageCorrelationBuilderImpl#executionsOnly()` and `ServiceImpl`, see Inbound poller).
- Library choice, API and defaults are best guesses; the extension is incubating and may change incompatibly.

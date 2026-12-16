# SSH Connector

Runs commands on remote hosts over SSH from BPMN service tasks and returns the exit code, stdout and stderr as process variables.

## When to use

- A process must run something on a server: a deployment script, a maintenance job, a health check, a cache flush, a backup, a report generator. `ssh-exec` as a Connect SPI connector, or `SshExecDelegate` as a `JavaDelegate`.
- The outcome must steer the process: the exit code decides between success, an incident, a BPMN error for an error boundary event, or a gateway in the model.
- Servers are named and configured once, with mandatory host key verification (a `known_hosts` file or a pinned fingerprint); passwords and keys never travel in process variables.

Not for: interactive sessions or anything that needs a terminal (no PTY is allocated), long-running jobs that should outlive the call (the command is bounded by a timeout; start a background job remotely and poll it instead), file transfer (use the [SFTP connector](../sftp/README.md)), Windows hosts whose OpenSSH runs `cmd.exe` or PowerShell (argument quoting assumes a POSIX shell), or output that is larger than the engine should hold (stdout and stderr are capped at `max-output-bytes`: 64 KiB each by default, at most 1 MiB; more fails the call).

## Installation

Plain engine or any application that registers engine plugins:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.ssh</groupId>
  <artifactId>ssh-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the Connect plugin (`operaton-engine-plugin-connect`) and the SSH plugin, which supplies the named servers to the connector and the delegate:

```java
SshServerConfig web = new SshServerConfig();
web.setHost("web-01.example");
web.setUsername("deployer");
web.setPrivateKey("/etc/operaton/ssh/deployer_ed25519");
web.setKnownHosts("/etc/operaton/ssh/known_hosts");
SshConnectorPlugin plugin = new SshConnectorPlugin();
plugin.setServers(Map.of("web-01", web));
configuration.getProcessEnginePlugins().add(plugin);   // plugin.close() after the engine
```

Spring Boot (auto-configuration and the delegate bean `sshExecDelegate`). The connector `ssh-exec` also needs the Connect plugin `org.operaton.bpm:operaton-engine-plugin-connect` on the classpath, which the starter does not bring (the Operaton Spring Boot starter registers it when it is present); the delegate works without it:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.ssh</groupId>
  <artifactId>ssh-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

```yaml
operaton.extensions.connector.ssh:
  default-server: web-01
  servers:
    web-01:
      host: web-01.example
      username: deployer
      private-key: /etc/operaton/ssh/deployer_ed25519
      known-hosts: /etc/operaton/ssh/known_hosts
```

Shared engine / distribution: put `ssh-connector` with its dependencies (`sshd-core`, `sshd-common`, `bcprov-jdk18on`, `bcpkix-jdk18on`) into the engine's `lib/`, next to the Connect plugin. The plugin's `servers` are objects, and the engine's `bpm-platform.xml` converts plugin properties only to `int`, `long`, `float` and `boolean`, so they cannot be set there: add a small subclass of `SshConnectorPlugin` whose constructor calls `setServers` (and `setDefaultServer`), for example from environment variables or a file outside the engine, and name that class in `bpm-platform.xml`. The connector finds its servers through the plugin of the engine that runs the task, so several engines in one JVM work.

## Usage

### Connector `ssh-exec`

| Input parameter | Default | Meaning |
|---|---|---|
| `server` | the default server | Name of a configured server |
| `command` | | Required. The command line, run by the remote user's login shell |
| `arguments` | | A list (`operaton:list`, a `Collection` or an array) or a single value. Each element is single-quoted for a POSIX shell and appended to `command` as one word, whatever it contains |
| `stdin` | | Text (UTF-8) or `byte[]` written to the command's standard input. Without it the command gets end-of-file at once |
| `timeout` | server `command-timeout` | ISO-8601 duration (`PT30S`) or seconds; can only shorten the server's limit |
| `maxOutputBytes` | server `max-output-bytes` | Cap of stdout and of stderr, each; can only lower the server's limit. On the connector a value above `string-variable-limit` is refused before the command runs (use the delegate for more output) |
| `successExitCodes` | `0` | Exit codes that count as success, as a list or comma separated (`0,1`) |
| `onExitFailure` | `fail` | What another exit code does: `fail` (the task fails; a job retries and ends in an incident), `bpmn-error` (throws a BPMN error with `errorCode`), `return` (the result is returned as for a success) |
| `errorCode` | `SSH_COMMAND_FAILED` | BPMN error code; only with `onExitFailure=bpmn-error` |

| Response parameter | Type | Meaning |
|---|---|---|
| `exitCode` | Integer | The exit code |
| `success` | Boolean | `exitCode` is one of `successExitCodes` |
| `stdout`, `stderr` | String | The output, decoded as UTF-8 (malformed bytes become U+FFFD). Through the delegate, output longer than `string-variable-limit` is stored as a JSON object value, see [Long output and the string-variable-limit](#long-output-and-the-string-variable-limit) |
| `durationMillis` | Long | From opening the channel until the server closed it |
| `server` | String | The server the command ran on |

Connection settings and secrets (`host`, `port`, `username`, `password`, `privateKey`, `privateKeyPassphrase`, `knownHosts`, `hostKeyFingerprint`, `strictHostKeyChecking`, plus `token`, `secret` and `url`, in any case) are refused on a call, and so is every parameter the connector does not know (a misspelt `onExitFailure` fails instead of being ignored).

```xml
<bpmn:serviceTask id="flushCache" name="Flush cache">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="server">web-01</operaton:inputParameter>
        <operaton:inputParameter name="command">sudo /usr/local/bin/flush-cache</operaton:inputParameter>
        <operaton:inputParameter name="arguments">
          <operaton:list><operaton:value>${tenant}</operaton:value></operaton:list>
        </operaton:inputParameter>
        <operaton:inputParameter name="timeout">PT2M</operaton:inputParameter>
        <operaton:outputParameter name="flushOutput">${stdout}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>ssh-exec</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

### Delegate `SshExecDelegate`

`operaton:class="io.github.kthoms.operaton.connector.ssh.delegate.SshExecDelegate"`, or the Spring bean `${sshExecDelegate}`, takes the same input parameters (`operaton:inputOutput` of the service task) and writes the response parameters as variables `<resultPrefix><Name>`: with the default prefix `ssh` these are `sshExitCode`, `sshSuccess`, `sshStdout`, `sshStderr`, `sshDurationMillis`, `sshServer`. The delegate-only parameter `resultPrefix` changes the prefix. With `onExitFailure=bpmn-error` the variables are written before the BPMN error is thrown, so the error path can read the exit code and stderr. The delegate does not refuse unknown parameters, because a task's local variables can hold others (for example the multi-instance loop variables).

### Long output and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on other databases. The delegate stores each text it writes (`stdout`, `stderr`; the server name is stored as it is, never converted) up to `string-variable-limit` (default 2000, 1 to 4000) characters as a `String` variable, and a longer text as an object value in the JSON data format, which reads back as the same string in expressions and delegates. That needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine.

A command must not fail while its output is stored, because the job would run again and repeat the command. Without a JSON serializer in the engine the delegate therefore refuses, before the command runs, every call whose output cap exceeds `string-variable-limit` (a text of at most that many bytes has at most that many characters, so a call that fits is never refused). With the default `max-output-bytes` of 65536 and the default limit of 2000 that is every call, so an engine without Spin sets `max-output-bytes` (or a call's `maxOutputBytes`) to at most the limit. The refusal names the cap, the limit and the dependencies to add.

The connector maps its response through your output parameters, which cannot convert a long text, so the connector lowers the server's cap (the default `max-output-bytes` of 65536 or the value you configured for that server: both are lowered when they exceed the limit) to `string-variable-limit` for each call that does not set `maxOutputBytes` itself: output above the limit fails the call with `SshOutputTooLargeException`, as before, and the message says that the connector caps at the limit and the delegate stores more. A call that sets `maxOutputBytes` itself to more than the limit is refused before the command runs (`SshConnectorException` naming `maxOutputBytes`, the limit and the delegate), never lowered silently. Use the delegate for output between the limit and `max-output-bytes`.

**Changed in this release (contract of the released versions):** output longer than the `string-variable-limit` is now stored by the delegate as a JSON object value instead of failing the call; `max-output-bytes` is no longer bounded by the `string-variable-limit` (the default is now 65536 instead of the limit, the maximum 1048576 instead of the limit); and, without Spin JSON, the delegate refuses the call before the command runs when `max-output-bytes` exceeds the limit. Engines without Spin that relied on the old default must set `max-output-bytes` to at most the limit.

### Exit codes, timeouts and output

- **Exit code outside `successExitCodes`**: `fail` throws `SshCommandFailedException` (message: exit code and the last 1000 characters of stderr); `bpmn-error` throws a `BpmnError` with that message, available through `operaton:errorMessageVariable`; `return` hands the decision to the model (`${success}`, `${exitCode}`).
- **No exit code** (the command was killed by a signal): always `SshCommandFailedException`, whatever `onExitFailure` says.
- **Timeout**: a command that has not finished within its timeout fails the call with `SshCommandTimeoutException`; the channel and the connection are closed. The remote process gets end-of-file and a hang-up and may keep running if it ignores both: wrap such commands in `timeout` on the remote side.
- **Network partition**: a silent partition, where the connection never closes and nothing arrives, would otherwise end only at the command timeout. The connector sends a keepalive request every `heartbeat-interval` (default 15 s) that asks for a reply; after `heartbeat-max-missed` (default 3) unanswered ones it closes the connection and the call fails with `SshCommandFailedException` (no exit code, message "the connection ... was lost before the command ended"), after about 60 s with the defaults. The job retries as for any other failure, so the command may run again: the remote process of a lost connection may still be running (it gets a hang-up only when the server notices the broken connection), make commands idempotent or guard them on the remote side. A closed connection (reset, server restart) fails at once without waiting for the heartbeat. A server that never answers keepalive requests (OpenSSH always does, with a failure reply, which counts) is cut after the same time: set `PT0S` for it. `PT0S` switches the heartbeat off, then only the command timeout ends a partition.
- **Output cap**: when stdout or stderr exceeds the cap (`max-output-bytes`, default 65536 bytes, at most 1048576; a call's `maxOutputBytes` can only lower it), the channel is closed at once and the call fails with `SshOutputTooLargeException`. Nothing is truncated. The cap is a size cap of its own and is independent of the `string-variable-limit`; how output longer than that limit is stored is described under [Long output and the string-variable-limit](#long-output-and-the-string-variable-limit). For more output than the cap, write it to a file on the host and fetch it with the [SFTP connector](../sftp/README.md).
- **Retries**: the connection is retried up to three times on a transport failure; a rejected host key or credential is not retried, and the command itself is never retried by the connector. A failed job retries the whole task, so a command that is not idempotent should be guarded on the remote side.
- **Security**: values from process variables belong in `arguments`, never spliced into `command` with an expression, or a variable such as `1.0; rm -rf ~` is run as shell code. Quoting makes an argument one word, but a word that starts with `-` is still an option to the command: end the options with `--` in `command` before variable arguments of a command that parses options (`rm --`, `grep -e PATTERN --`). Neither the command line nor stdin is logged.

## Configuration

### Server (plugin `servers` / Spring `operaton.extensions.connector.ssh.servers.<name>.*`)

| Property | Default | Meaning |
|---|---|---|
| `host`, `port` | `22` | Server |
| `username` | | Required |
| `password` | | Password authentication |
| `private-key` | | Key as PEM text (starting with `-----BEGIN`) or path of a key file, optionally with the prefix `file:` (OpenSSH, PKCS#8; ed25519, ECDSA, RSA); combinable with `password` (key first). A value that is neither is refused without being shown |
| `private-key-passphrase` | | For an encrypted key |
| `known-hosts` | | OpenSSH `known_hosts` file (plain or hashed entries). A changed key and a host without an entry are refused |
| `host-key-fingerprint` | | Pinned key: `SHA256:<base64>` (`ssh-keygen -lf <host key>`) or legacy `MD5:aa:bb:...`. Mutually exclusive with `known-hosts`; a different key is refused. With several host keys on the server, pin the one the client negotiates (ECDSA before ed25519 before RSA); the error message names the key the server presented |
| `connect-timeout` | `PT10S` | TCP and SSH transport |
| `auth-timeout` | `PT15S` | Authentication |
| `command-timeout` | `PT5M` | Longest run time of a command; a call's `timeout` can only shorten it |
| `heartbeat-interval` | `PT15S` | Interval of SSH keepalive requests (`keepalive@openssh.com`, with a reply requested) while a command runs; `PT0S` switches the heartbeat off. See "Network partition" under [Exit codes, timeouts and output](#exit-codes-timeouts-and-output) |
| `heartbeat-max-missed` | `3` | Unanswered keepalive requests after which the connection is closed and the call fails; the partition is found after about `heartbeat-interval * (heartbeat-max-missed + 1)` (60 s by default). At least 1 |
| `max-output-bytes` | `65536` | Cap of stdout and of stderr, each, in bytes, between 1 and 1048576, independent of `string-variable-limit`; more fails the call. A call's `maxOutputBytes` can only lower it |

Connector-wide: `string-variable-limit` (plugin `stringVariableLimit`, an `int`, so `bpm-platform.xml` can set it), default `2000`, between 1 and 4000: the longest text the delegate stores as a `String` variable, 2000 characters on Oracle and 4000 on the other databases (non-Oracle engines may raise it to 4000); longer output is stored as a JSON object value ([Long output and the string-variable-limit](#long-output-and-the-string-variable-limit)). Any other value stops the engine. Spring only: `default-server`, `enabled` (default `true`). Plugin: `defaultServer`. Every server needs `known-hosts` or `host-key-fingerprint`: there is no setting that accepts any host key. All settings are validated at startup and the engine or application refuses to start on invalid values. The host key is verified before any credential is sent. Nothing of the engine's OS user is used: not `~/.ssh/config` (its `HostName`, `Port`, `User`, `IdentityFile` or `ProxyJump` do not apply), not the default keys `~/.ssh/id_*` and not an SSH agent (`SSH_AUTH_SOCK`). The client offers no CBC ciphers and no SHA-1 signatures (`ssh-rsa`, `ssh-dss`): RSA keys sign with `rsa-sha2-256` or `rsa-sha2-512`, so a server that supports only the legacy algorithms is refused. Secrets are never logged and never in exception messages or `toString()`; every setting of a server, the secrets included, is read once through the getters of `SshServerConfig` when the server is created (a subclass that overrides a getter, for example to read the password from a vault, is honoured; later changes have no effect), and `SshServer.settings()` shows them without the secrets.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a release deployment with approval. The process checks the free disk space on the target host over SSH, asks the operations group to approve, runs the deployment script with the release as a quoted argument, and routes a refused release to an investigation task with the script's exit code and stderr. From `connectors/ssh`: `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (Docker needed).

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the notion connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/ssh   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl ssh-connector -am verify -Doperaton.version=<x.y.z>   # one Operaton version
```

Docker is required for the tests: a real OpenSSH server (`lscr.io/linuxserver/openssh-server`, with a login shell) via Testcontainers on a random port, no mocks. On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The tests give the server one generated ECDSA host key (cross-checked against the server's `ssh-keygen -lf`), create client keys with the server's own `ssh-keygen` (ed25519 plain and passphrase-protected, RSA and ECDSA in the OpenSSH format, RSA and ECDSA in PKCS#8) and a hashed known_hosts entry with `ssh-keygen -H`. The connection retries are counted against a local socket, the isolation from `~/.ssh` is tested in a separate JVM with a prepared `user.home`, and the refused legacy algorithms against an in-process MINA server.

Design decisions and guesses (fresh implementation; the only ported code is `internal/LongText.java`, see above):

- **Library: Apache MINA SSHD (`sshd-core` 2.20.1, Apache-2.0)**, as in the SFTP connector: pluggable `ServerKeyVerifier`s (known_hosts, pinned keys) and an exec channel with separate stdout, stderr, stdin and exit status. MINA's client reads `~/.ssh/config` and `~/.ssh/id_*` by default; both are switched off, so only the configuration is used. **Bouncy Castle** (MIT) is a dependency because MINA 2.x supports ed25519 keys and encrypted OpenSSH private keys only through it.
- **Shape consistent with the SFTP connector**: named servers configured per engine (plugin or Spring Boot properties), the server chosen per call with `server`, connection settings and secrets refused on a call, one connection per call (no pooling: thread-safe, no stale connections; one handshake per command).
- **Host key verification is mandatory**: unlike the SFTP connector there is no `strict-host-key-checking=false`. A server without `known-hosts` or `host-key-fingerprint` stops the engine at startup; an unknown host in `known-hosts` is refused, never added.
- **Exit codes**: `fail` is the default so that a broken command is never silent; `bpmn-error` and `return` are opt-in per call. `successExitCodes` covers commands such as `grep` whose 1 is not an error. A command killed by a signal is always a failure.
- **Arguments are quoted, the command is not**: `command` is the modeller's shell code; `arguments` carries data from variables safely. Quoting assumes a POSIX shell on the remote side.
- **Timeouts and output are bounded**: `command-timeout` (default 5 minutes) and `max-output-bytes` (default 65536 bytes per stream, at most 1048576, independent of the `string-variable-limit`) are server limits a call can only lower; exceeding either fails the call instead of hanging or truncating. The SSH transport's idle and read timeouts are set to the command timeout plus one minute so a silent command is ended by the command timeout, not by the transport; the heartbeat (`heartbeat-interval`) ends a silent network partition earlier.
- **No PTY, no environment variables, no agent forwarding**: OpenSSH refuses most environment variables by default (`AcceptEnv`), and a PTY merges stderr into stdout.
- Limits: the remote process may outlive a timeout if it ignores hang-up; output is held in memory up to the cap; the compose example commits a throwaway host key (`example/ssh/`), never use it elsewhere.

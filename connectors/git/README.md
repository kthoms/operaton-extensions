# Git Connector

Clones, pulls, reads, writes, commits, tags and pushes Git repositories from BPMN processes, with named repositories, bounded workspaces and mandatory SSH host key verification.

## When to use

- A process must change something that lives in a Git repository: bump an image tag in a deployment repository (GitOps), publish a rendered document, tag a release, read a configuration file, list the commits since a tag. One connector per operation (`git-clone`, `git-pull`, `git-read-file`, `git-write-file`, `git-commit`, `git-tag`, `git-push`, `git-log`, `git-cleanup`), or one `GitDelegate` for all of them.
- The outcome must steer the process: a rejected push (somebody else pushed first) becomes the BPMN error `GIT_PUSH_REJECTED`, a missing file the BPMN error `GIT_FILE_NOT_FOUND`, anything else an incident.
- Remotes are named and configured once, per engine: the URL, the token or SSH key, the author identity and every limit are configuration. A process only names a repository; a URL, a credential or an identity in process data is refused.

Semantics worth knowing before you model:

- **No transaction across steps.** A workspace is a local clone; every step is a separate call. A step that fails leaves the earlier steps' local effects in the workspace and nothing on the remote. Only `git-push` changes the remote, and it is atomic per ref on the server.
- **At-least-once.** A failed job retries the whole task, so a task runs again after any failure. The operations are written for that: `git-write-file` with the same content commits nothing, `git-commit` with nothing to commit returns `committed=false`, `git-tag` on the same commit is a no-op (a tag is never moved: a different commit fails), `git-push` of what the remote already has returns `upToDate=true` (with `branch` and `tag` together the branch goes first and the tag only after the remote accepted it, so a rejected branch leaves no tag behind, and a retry finds the branch up to date and pushes the tag), `git-cleanup` of a missing workspace returns `deleted=false`. `git-clone` is not idempotent: every call makes a new workspace (a retry after a failure leaves the first one to the age sweep, see `workspace-max-age`). Put `asyncBefore` on the push task, so that a failure of an earlier step does not repeat the clone and a failure of the push retries only the push.
- **Size semantics.** Every size is bounded and configurable: clone depth, repository bytes, files, bytes per file, log entries, message length, workspaces. A value over a bound fails the call; nothing is truncated silently (`git-log` reports `truncated`). Text longer than the engine's `string-variable-limit` (default 2000) can only be stored by the delegate (JSON object value, Spin JSON needed); the connector fails instead.
- **Never a force push**, never a hook, never a command from a repository's own configuration, see [Security](#security).

Not for: repositories that are too large to clone within `max-clone-bytes` (raise it, up to 16 GiB, or use a sparse or shallow remote), merge or rebase workflows (a diverged branch fails: pull is fast-forward only, a push is never forced), submodules or Git LFS (neither is initialised or fetched), signing commits (commits and tags are unsigned) and binary files (`git-read-file` and `git-write-file` handle UTF-8 text).

## Installation

Plain engine or any application that registers engine plugins:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.git</groupId>
  <artifactId>git-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the Connect plugin (`operaton-engine-plugin-connect`) and the Git plugin, which supplies the named repositories to the connector and the delegate:

```java
GitRepositoryConfig releases = new GitRepositoryConfig();
releases.setUrl("https://git.example/ops/releases.git");
releases.setUsername("ci-bot");
releases.setToken(System.getenv("RELEASES_GIT_TOKEN"));
releases.setAuthorName("Release Bot");
releases.setAuthorEmail("release-bot@example.com");
GitConnectorPlugin plugin = new GitConnectorPlugin();
plugin.setRepositories(Map.of("releases", releases));
configuration.getProcessEnginePlugins().add(plugin);   // plugin.close() after the engine
```

Spring Boot (auto-configuration, the `GitRepositories` bean and the delegate bean `gitDelegate`). The connectors also need the Connect plugin `org.operaton.bpm:operaton-engine-plugin-connect`, which the starter does not bring; the delegate works without it:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.git</groupId>
  <artifactId>git-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

```yaml
operaton.extensions.connector.git:
  default-repository: releases
  repositories:
    releases:
      url: https://git.example/ops/releases.git
      username: ci-bot
      token: ${RELEASES_GIT_TOKEN}
      author-name: Release Bot
      author-email: release-bot@example.com
```

Shared engine / distribution: put `git-connector` with its dependencies (`org.eclipse.jgit`, `org.eclipse.jgit.ssh.apache`, `sshd-osgi`, `sshd-sftp`, `bcprov-jdk18on`, `bcpkix-jdk18on`, `bcutil-jdk18on`, `JavaEWAH`, `commons-codec`, `jcl-over-slf4j`, `slf4j-api`) into the engine's `lib/`, next to the Connect plugin. The plugin's `repositories` are objects, and `bpm-platform.xml` can set only text, number and boolean plugin properties, so they cannot be set there: add a small subclass of `GitConnectorPlugin` whose constructor calls `setRepositories` (and `setDefaultRepository`), with the secrets from the environment or a file outside the engine, and name that class in `bpm-platform.xml`; `defaultRepository`, `workspaceDirectory`, `maxWorkspaces`, `workspaceMaxAge` (ISO-8601 text) and `stringVariableLimit` can stay plugin properties there:

```java
public class ReleasesGitPlugin extends GitConnectorPlugin {
    public ReleasesGitPlugin() {
        GitRepositoryConfig releases = new GitRepositoryConfig();
        releases.setUrl("https://git.example/ops/releases.git");
        releases.setToken(System.getenv("RELEASES_GIT_TOKEN"));
        releases.setAuthorName("Release Bot");
        releases.setAuthorEmail("release-bot@example.com");
        setRepositories(Map.of("releases", releases));
    }
}
```

```xml
<plugin>
  <class>com.example.ReleasesGitPlugin</class>
  <properties>
    <property name="workspaceDirectory">/var/lib/operaton/git-workspaces</property>
  </properties>
</plugin>
```

Registering such a subclass with no other properties is tested (`GitSharedEnginePluginTest`).

## Usage

### Connectors

Every connector id is `git-<operation>`. Parameters not listed for an operation are refused (a misspelt `onRejected` fails instead of being ignored), and so are credentials and configuration on a call (`token`, `password`, `secret`, `url`, `username`, `privateKey`, `passphrase`, `authorName`, ... in any case).

| Connector | Input parameters | Response parameters |
|---|---|---|
| `git-clone` | `repository` (default repository), `branch` (the remote's default branch), `depth` (`clone-depth`, at most `max-clone-depth`) | `workspace`, `repository`, `branch`, `commitId` |
| `git-pull` | `workspace` | `updated`, `branch`, `commitId` (fast-forward only) |
| `git-read-file` | `workspace`, `path`, `onMissing` (`fail`, `bpmn-error`, `return`), `errorCode` (default `GIT_FILE_NOT_FOUND`, only with `bpmn-error`) | `exists`, `content`, `size` (bytes); without the file and `onMissing=return`: only `exists=false` |
| `git-write-file` | `workspace`, `path`, `content`, `commitMessage` (commits that path alone) | `bytesWritten`; with `commitMessage` also `committed`, `commitId` |
| `git-commit` | `workspace`, `message`, `paths` (a list or comma separated text; all changes by default, deletions included) | `committed`, `commitId` |
| `git-tag` | `workspace`, `name`, `ref` (default `HEAD`), `message` (annotated tag; lightweight without) | `tag`, `commitId`, `created` |
| `git-push` | `workspace`, `branch` (the current branch unless only `tag` is set), `tag`, `onRejected` (`fail`, `bpmn-error`), `errorCode` (default `GIT_PUSH_REJECTED`) | `branch`, `tag`, `commitId`, `upToDate` |
| `git-log` | `workspace`, `since` (a tag, branch or commit: only newer commits), `maxCount` (at most `max-log-entries`, which is the default) | `commits` (a JSON array of `id`, `author`, `time`, `subject`), `commitCount`, `truncated` |
| `git-cleanup` | `workspace` | `deleted` |

`workspace` is the opaque id that `git-clone` returns (`ws-` and 32 hex digits). A workspace is a directory under `workspace-directory`; ids are checked, never used as paths.

```xml
<bpmn:serviceTask id="pushRelease" name="Push the release" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="workspace">${workspace}</operaton:inputParameter>
        <operaton:inputParameter name="branch">main</operaton:inputParameter>
        <operaton:inputParameter name="tag">v${imageTag}</operaton:inputParameter>
        <operaton:inputParameter name="onRejected">bpmn-error</operaton:inputParameter>
        <operaton:outputParameter name="pushedCommit">${commitId}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>git-push</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:boundaryEvent id="pushRejected" attachedToRef="pushRelease">
  <bpmn:errorEventDefinition errorRef="pushRejectedError" operaton:errorMessageVariable="failureMessage"/>
</bpmn:boundaryEvent>
```

with `<bpmn:error id="pushRejectedError" errorCode="GIT_PUSH_REJECTED"/>`.

### Delegate `GitDelegate`

`operaton:class="io.github.kthoms.operaton.connector.git.delegate.GitDelegate"`, or the Spring bean `${gitDelegate}`, runs one operation chosen by the input parameter `operation` (`clone`, `pull`, `read-file`, `write-file`, `commit`, `tag`, `push`, `log`, `cleanup`) with the same input parameters, and writes the response parameters as variables `<resultPrefix><Name>`: with the default prefix `git` these are `gitWorkspace`, `gitCommitId`, `gitUpToDate`, ... The delegate-only parameter `resultPrefix` (a letter, then up to 31 letters, digits or underscores) changes the prefix. The delegate reads only the declared parameters of the operation and ignores other local variables, except that a local variable named like a credential or an endpoint (made of words that include `token`, `password`, `secret` or `passphrase`, as in `apiToken` or `client_secret`, or equal to `url`, `username`, `privateKey`, ...; `secretary` is fine) stops the task: nobody should believe a token in a process variable is used.

### Long text and the string-variable-limit

`content` of `git-read-file` and `commits` of `git-log` can be longer than a string variable can hold (2000 characters on Oracle, 4000 on other databases). The delegate stores such a text up to `string-variable-limit` (default 2000, 1 to 4000) as a `String` and a longer one as an object value in the JSON data format, which reads back as the same string; that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine. The connector's output mappings cannot convert, so the connector fails with a message that names the delegate when a text exceeds the limit. Nothing that changes the remote returns text: no step with a side effect can fail on the conversion.

### Failures, retries and error codes

- **Incident (default).** Every failure throws `GitConnectorException` (`GitLimitExceededException` for a bound); a job retries and ends in an incident. Messages start with the operation id and, once the repository is known, its configured name (`git-tag on repository 'deployments': ...`; one place in `GitActions.execute` adds the lead to every failure), then the cause class and a generic reason (authentication failed, host key not accepted, remote not found, remote not reachable, branch missing, ...). They never contain a URL, a credential, a path, a parameter value or text from the remote. The cause is chained as a sanitised copy: the class name and the stack trace of the library's or I/O exception and of each nested cause (to a depth of 8), never their messages, because the engine stores the cause chain with the incident and a message can carry a path, a revision (a parameter value), a URL or text from the remote; causes whose messages quote the configured value (an invalid URL, SSH key or `known_hosts` content at startup) are not chained at all. At debug level the class and message chain of the library's exception is logged with the remote URL replaced by `<remote>`, and may hold other text from the remote, so keep debug logging of `io.github.kthoms.operaton.connector.git.internal` off outside troubleshooting.
- **BPMN errors.** `GIT_PUSH_REJECTED` (`git-push` with `onRejected=bpmn-error`: the remote refused the update, normally because it moved; the error message names the status, for example `REJECTED_NONFASTFORWARD`) and `GIT_FILE_NOT_FOUND` (`git-read-file` with `onMissing=bpmn-error`). `errorCode` overrides the code. With `branch` and `tag` together the branch is pushed first; if the branch is accepted and only the tag is rejected (the remote has a tag of that name on another commit), the error message says "the branch was pushed, the tag was rejected": the branch is published, a retry finds it up to date and tries the tag again, and an error boundary event must not assume that nothing was pushed.
- **A push the server accepted whose result cannot be read.** After the remote confirmed the push the task still completes: reading the result (`branch`, `tag`, `commitId`, `upToDate`) failing is logged as a WARN without values, and the response parameters `branch`, `tag`, `commitId` and `upToDate` are all returned as `null` (with the delegate prefix the variables `gitBranch`, `gitTag`, `gitCommitId`, `gitUpToDate` are set to `null`), because failing then would retry a push that already happened. The variables exist, so an output mapping such as `${commitId}` does not fail. Model a push whose result you need with a gateway on `${pushedCommit != null}`, or read the commit again with `git-log`.
- **Timeouts.** `timeout` (default 30 s) bounds every network exchange (and never exceeds what is left of the operation timeout, in whole seconds rounded down; with less than a second left the call fails with the deadline); `operation-timeout` (default 5 min) bounds a whole call, including the wait for the workspace's lock and, for `git-push` with `branch` and `tag`, both pushes together (one deadline, counted from the start of the call), including a clone that a slow server feeds one byte at a time. A call that exceeds either fails; a `git-clone` removes its half-made workspace, a pull or push leaves its workspace (and what it already fetched) in place for the next try. `max-clone-bytes` is checked between objects, so one very large object can overshoot it by its own size before the clone is cancelled; `operation-timeout` bounds that further.

### Security

- **Credentials** exist only in the repository configuration (`token`, `ssh-private-key`, `ssh-private-key-passphrase`), are never logged, never in a message, a `toString()` or an incident, and are not looked up again after startup. A call, a process variable or a BPMN file cannot name one. Without a `token` the connector offers no credentials at all: JGit's JVM-wide default credentials provider, which another component of the engine may have set, is never consulted. Over HTTP the connector sends the token as the Basic password to the user `username` (default `git`; GitHub accepts any user name, GitLab `oauth2` or the token's user, Gitea and Bitbucket the account name).
- **Remote URLs** are checked at startup: `https://` always; `http://` only to a loopback IP literal (`127.0.0.1`, `[::1]`); `ssh://user@host/path` with a user name and no password. `file://`, local paths and `ext::` transports are refused, `file://` and local paths unless `allow-local-remote=true` (for tests and air-gapped file servers); `ext::` never. A URL with credentials, a query or a fragment is refused. Redirects are not followed.
- **SSH host keys are always verified**: set exactly one of `known-hosts` (an OpenSSH `known_hosts` file, `@revoked` honoured) or `host-key-fingerprint` (up to eight `SHA256:` fingerprints, comma separated; pin the key the server negotiates). Nothing is learned or written. The operating-system user's SSH setup (`~/.ssh/config`, default keys, an agent, `core.sshCommand`) is ignored.
- **The engine user's Git configuration applies only where it is neutralised or checked.** The operating-system user's `~/.gitconfig` and the system configuration are the base of every repository's configuration, and JGit offers no way to isolate one repository from them. Overridden in the workspace: `http.sslVerify`, `http.followRedirects`, `http.extraHeader` (an inherited header, such as an `Authorization` for another server, is never sent), `http.cookieFile` and `http.saveCookies` (no cookie jar is read or written), all also in every `http.<url>` section; `fsck.skipList`, `fsck.<message id>` (every severity is `error`), `fsck.allowLeadingZeroFileMode` and `fsck.allowInvalidPersonIdent`; `remote.origin.uploadpack`, `receivepack`, hooks, content filters, `core.autocrlf` and signing. Checked before each call: the remote `origin` must resolve to exactly the configured URL for fetching and pushing, so an inherited `url.<base>.insteadOf` or `pushInsteadOf`, `remote.origin.url` or `remote.origin.pushurl` stops the call with a message that names the setting and the repository, never its value. **Not neutralised**: `http.userAgent`, `http.postBuffer`, `core.attributesFile` and other settings that cannot redirect or weaken a call. **Proxies** are not a Git setting for JGit: the JVM's `ProxySelector` (`https.proxyHost`, `http.proxyHost`, `java.net.useSystemProxies`) applies, as for every HTTP client in the engine. **Residual risk**: JGit re-reads a changed user configuration, so someone who can write the engine user's `~/.gitconfig` while a call runs can change it between the checks and the transport; that needs write access to the engine user's home. Run the engine with a `HOME` that has no Git configuration.
- **Never executed**: Git hooks (`core.hooksPath` points to a directory that does not exist, in every workspace, every time it is opened), `core.fsmonitor`, `core.sshCommand`, content filters (`filter.*.clean/smudge/process`: each driver is replaced by a copy in the JVM) and submodule commands. Every workspace is a fresh `git init` with a fetched history, never a copy of a local repository.
- **Working tree**: paths are relative, `/`-separated, without `..`, `.git` or empty segments and are refused when any existing part is a symbolic link; reads and writes do not follow links, and a link in the remote's content is checked out as a link and never followed.
- **Bounds**: clone bytes, depth, files, bytes per file, log entries, message length and the number and age of workspaces; the objects fetched are verified (`fetch.fsckObjects`).
- **Workspace permissions**: the workspace directory and every workspace are restricted to the engine's operating-system user (`rwx------`); a file system without POSIX permissions (a Windows engine) is detected once at startup, logged as one WARN, and then the directories are not restricted, so put `workspace-directory` where only the engine's user can read it. A failure to restrict a directory on a POSIX file system stops the engine at startup (`IllegalArgumentException` naming `workspace-directory`) or fails the `git-clone`. A workspace past `workspace-max-age` that cannot be removed fails the next `git-clone` and also stops the engine at startup (the message names `workspace-max-age`) instead of being skipped; a workspace whose removal was interrupted (no `repository` marker is left: it is removed last) counts as expired and can be removed with `git-cleanup`.
- **Cleanup**: `git-cleanup` removes a workspace; a workspace unused for `workspace-max-age` (default 24 h) is removed when the next one is created; without `workspace-directory` the workspaces live in a private temporary directory that is deleted on shutdown.

## Configuration

### Repository (plugin `repositories` / Spring `operaton.extensions.connector.git.repositories.<name>.*`)

The name is 1 to 64 letters, digits, `.`, `_`, `-`, not starting with `-` or `.`.

| Property | Default | Meaning |
|---|---|---|
| `url` | | Required. `https://`, loopback `http://`, `ssh://user@host/path`, see [Security](#security) |
| `username` | `git` | User name sent with the token over HTTP |
| `token` | | Password or access token for HTTP(S); printable ASCII without spaces |
| `ssh-private-key` | | Key as PEM text (starting with `-----BEGIN`) or a path of a key file (`file:` prefix allowed); required for `ssh://` |
| `ssh-private-key-passphrase` | | For an encrypted key |
| `known-hosts` | | OpenSSH `known_hosts` file; mutually exclusive with `host-key-fingerprint`, one of them is required for `ssh://` |
| `host-key-fingerprint` | | `SHA256:<base64>`, several separated by commas (at most 8) |
| `author-name`, `author-email` | | Author and committer of the commits and tags; both or none; without them the operations that create commits and tags fail |
| `allow-local-remote` | `false` | Allow `file://` and absolute local paths |
| `timeout` | `PT30S` | Each network exchange, 1 s to 10 min |
| `operation-timeout` | `PT5M` | A whole call; at least `timeout`, at most 1 h |
| `clone-depth` | `50` | Default depth of a clone, 1 to `max-clone-depth` |
| `max-clone-depth` | `1000` | Largest depth a call may ask, at most 100000 |
| `max-clone-bytes` | `268435456` | Size of a workspace's repository, 1 MiB to 16 GiB; more cancels the clone and removes the workspace |
| `max-files` | `10000` | Files in a checkout, 1 to 1000000; also bounds the new files a write adds |
| `max-file-bytes` | `1048576` | One file read or written, 1 to 16777216 |
| `max-log-entries` | `100` | `git-log` entries, 1 to 1000 |
| `max-message-length` | `4096` | Commit and tag message characters, 1 to 65536 |

Connector-wide: `default-repository` (optional with exactly one repository), `workspace-directory` (absolute directory; default a private temporary directory), `max-workspaces` (default 20, 1 to 1000; more fails the clone), `workspace-max-age` (ISO-8601, default `PT24H`, at least `PT1M`) and `string-variable-limit` (default 2000, 1 to 4000, see above). Spring only: `enabled` (default `true`). Plugin setters: `setDefaultRepository`, `setWorkspaceDirectory`, `setMaxWorkspaces`, `setWorkspaceMaxAge` (text), `setStringVariableLimit`. Everything is validated at startup: the engine or application refuses to start on an invalid value, with a message that names the repository and the property and never the value. The settings, secrets included, are read once, through the getters, when the engine starts, so a subclass of `GitRepositoryConfig` may override `getToken()` (a vault lookup, say), and a later change of the object has no effect; to rotate a secret restart the engine.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Gitea 28.5.0 (`gitea/gitea:28.5.0-rootless`) and local bare repositories, with Eclipse JGit 7.8.1 (`7.8.1.202611041320-r`). Java 17 or newer.

## Example

[`example/`](example/): a GitOps release with approval. A release manager enters an image tag; the process clones the deployment repository, writes the tag into `deploy/values.yaml` and commits, tags the release, pushes both (a push that the remote rejects goes to a "Resolve push conflict" task), removes the workspace and asks the operations group to approve the rollout. From `connectors/git`: `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (Docker needed).

## Development

Ported code: `internal/LongText.java` is ported from CIB seven (Apache-2.0) via the SSH connector of this repository, see `NOTICE` and `origin.yml`.

```bash
cd connectors/git   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl git-connector,git-connector-spring-boot-starter -am verify -Doperaton.version=<x.y.z>   # one Operaton version
```

Tested against: a real Git server, Gitea (`gitea/gitea:28.5.0-rootless`, a pinned image) in a Testcontainers container, over HTTP with a token and over SSH with a generated RSA key, with the host key pinned by fingerprint and through a `known_hosts` file; and local bare repositories (`file://` with `allow-local-remote`) for every operation and limit. Engine tests run in an embedded H2 engine of the Operaton version under test (connector and delegate chains, BPMN error boundaries, incidents, the long-text rules, a shared-engine plugin subclass); the starter test binds the repository and limit properties in an `ApplicationContextRunner` and runs a clone in an embedded engine; the example's integration test runs PostgreSQL and the same Gitea as `example/compose.yaml`. No mocks of the Git library. On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The hostile-values test walks the whole cause chain of every failure and asserts that no URL, path, credential or parameter value appears; the hook and filter tests plant executable hooks and filter, fsmonitor and sshCommand settings and assert that nothing ran.

Design decisions and guesses (fresh implementation; the only ported code is `internal/LongText.java`):

- **Library: Eclipse JGit 7.8 (EDL-1.0, BSD-3-Clause) with `org.eclipse.jgit.ssh.apache`**, a pure-Java implementation: no `git` binary on the engine host and no shell, so there is no command line to inject into. The Apache MINA SSHD that JGit brings (Apache-2.0) does the SSH. Java 17.
- **Named repositories, the process names one.** Consistent with the SSH, SFTP and S3 connectors; a URL or credential in process data is refused. The alternative (the URL as a parameter, with an allow-list) was rejected because a process variable could then choose where a token is sent.
- **Workspaces are ids, not paths**: `git-clone` returns `ws-<32 hex>`, which the later steps pass back. Each workspace has one lock, so two tasks on the same workspace run one after the other (up to the repository's `operation-timeout`, `git-cleanup` included; a workspace that a cleanup removed while a task waited fails that task with "the workspace does not exist"). The locks are per engine node: a `workspace-directory` shared by several nodes is not coordinated, and each node's age sweep removes workspaces of the others by their age, so give every node its own directory. Workspaces live on the engine node's disk: a process that continues on another node cannot find its workspace and fails with "does not exist" (clone again there). The age sweep and `max-workspaces` bound the disk.
- **One `GitDelegate` with an `operation` parameter, not one delegate class per operation** (as `mongodb`, `s3` and `sftp` have): the nine operations share the same repository registry, workspace lifecycle and error mapping, and a Spring or shared-engine application then registers one bean; the connector ids stay one per operation, so Connect users pick the operation by id, and the delegate rejects an unknown `operation` at the call.
- **A clone is `git init` plus a fetch**, not a copy, so that no configuration of a pre-existing repository applies; the configuration is hardened again every time a workspace is opened (hooks path, redirects, filters, push URL rewriting). A shallow fetch of `clone-depth` commits is the default because deployment repositories are read for their latest state.
- **Pull is fast-forward only and a push is never forced**: a diverged branch fails (or raises `GIT_PUSH_REJECTED`), which the process models. Merge conflicts are a human task.
- **Commits and tags are unsigned and use the configured identity**; the operating-system user's `user.name`, `commit.gpgsign` and `core.editor` are never read.
- **`git-write-file` with `commitMessage` commits only that path**, so unrelated changes in the workspace are never swept into a release commit; `git-commit` without `paths` commits everything (deletions included).
- **`token` is used as the HTTP Basic password** for any user name, as Git over HTTP does for access tokens (the user name that your host expects goes into `username`); a clone of a public repository sends no credential (JGit authenticates only when the server asks).
- **At-least-once over exactly-once**: operations are idempotent where the repository allows it, and the README states where not (`git-clone`).
- Limits: the Git library reads whole objects into memory up to the limits above (a large `max-clone-bytes` needs heap); symbolic links in a checkout are kept as links (the connector never follows them); the age sweep runs when a workspace is created, not on a timer, so an idle engine keeps its last workspaces until the next clone or shutdown (the mitigation is `git-cleanup` at the end of the process and the `max-workspaces` cap); the SSH key formats RSA, ECDSA and ed25519 (OpenSSH format, plain or passphrase-protected, PEM text or a file) are tested with keys from `ssh-keygen`, which needs the Bouncy Castle (MIT) dependency for ed25519 and encrypted keys, so a shared engine's `lib/` must carry `bcprov-jdk18on`, `bcpkix-jdk18on` and `bcutil-jdk18on` too; no signed commits or tags, no submodules, no LFS.

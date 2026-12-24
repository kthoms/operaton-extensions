# Bash External Task Client

An external task client for Operaton in Bash: a library you `source`, which long-polls the engine's
REST API for the tasks of your topics and runs a handler per task. A handler is an executable file or
a Bash function, and its exit status decides the outcome: complete, failure with retries, BPMN error
or unlock. Requires Bash 4.3+ (macOS ships 3.2: `brew install bash`), `curl`, `jq` 1.7 or newer
(checked at start: jq 1.6 loses digits of large `Long` values) and `pgrep` (procps; used to stop the
whole process tree of a handler at shutdown).

## When to use

Use it for operations and glue workers, for running an existing shell script as a BPMN service task
(`operaton:type="external"`), and in containers that have no language runtime but already have
`curl` and `jq` (1.7 or newer).

Not for:

- high throughput: every task runs in its own process (a Bash subshell, plus the processes your
  handler starts); use one of the other clients for thousands of tasks per second;
- `Object` and `File` variables: they are read as text and never written (see
  [Limitations](#limitations)).

The client covers the `/external-task` endpoints (fetch-and-lock, complete, failure, BPMN error,
extend lock, unlock). Use `curl` or `etc_http` for any other engine API.

## Installation

There is no registry: the file `operaton-etc.sh` is fetched from the release tag
`clients/bash/v<version>`; replace `<version>` with a version from the
[GitHub releases](https://github.com/kthoms/operaton-extensions/releases) page.

```bash
curl -fsSLO https://raw.githubusercontent.com/kthoms/operaton-extensions/clients/bash/v<version>/clients/bash/operaton-etc.sh
```

```bash
source ./operaton-etc.sh
echo "$ETC_VERSION"      # the version of the file you fetched
```

Sourcing only defines functions and variables; it starts nothing. With a Bash older than 4.3 it
prints an error and returns 1.

## Usage

A worker script subscribes handlers to topics and calls `etc_run`, which blocks until the worker gets
`TERM` or `INT` (Ctrl-C):

```bash
#!/usr/bin/env bash
set -euo pipefail
source ./operaton-etc.sh

export ETC_BASE_URL=http://localhost:8080/engine-rest

# an executable handler
etc_subscribe credit-check ./handlers/credit-check.sh --vars customerId,amount --retries 3

# a function handler
notify() {
  echo "notifying $(etc_var recipient)"
  etc_set sent true Boolean
}
etc_subscribe notify-customer notify --vars recipient

etc_run
```

An executable handler (`./handlers/credit-check.sh`) gets the locked task as JSON on stdin and in the
file `$ETC_TASK_FILE`, and finds the library at `$ETC_LIB`:

```bash
#!/usr/bin/env bash
set -euo pipefail
source "$ETC_LIB"

amount="$(etc_var amount)"
if [ "$amount" -lt 0 ]; then
  etc_bpmn_error INVALID_AMOUNT "negative amount"
fi
etc_set approved "$([ "$amount" -lt 10000 ] && echo true || echo false)" Boolean
```

A function handler runs in a subshell of the worker: it sees the functions and variables of the
worker script but cannot change them. Handlers run with the `set -e` (errexit) setting of the worker
script that calls `etc_run`: with `set -euo pipefail` in the worker script, a failing command ends
the handler.

Handlers run again when their outcome could not be reported (see [Handler outcomes](#handler-outcomes)):
write them to be idempotent.

### Handler outcomes

| The handler ends with | The client sends |
|---|---|
| exit status 0 | `complete` with the variables set by `etc_set` and `etc_set_local` |
| `etc_bpmn_error CODE [MESSAGE]` | `bpmnError` with code, message and the variables set so far |
| `etc_fail MESSAGE [DETAILS] [RETRIES] [RETRY_TIMEOUT_MS]` | `failure` with exactly these retries and retry timeout; without `RETRIES` the counter counts down as below; `RETRIES` 0 raises an incident at once |
| `etc_unlock` | `unlock`: the task returns to the engine without being completed |
| any other exit status | `failure` with the message `handler <name> exited with status <n>`, the last `ETC_ERROR_DETAILS_BYTES` bytes of stderr as error details, retries counted down |

Retries count down like this: the number of attempts is `ETC_RETRIES` (or `--retries` of the topic).
The first failure reports `attempts - 1` (the engine's `retries` is `null` until then), every later
failure reports the engine's counter minus 1, never below 0, and at 0 the engine raises an incident.
The retry timeout is `ETC_RETRY_TIMEOUT` (or `--retry-timeout` of the topic). The failure message is
cut to 500 characters; the error details to `ETC_ERROR_DETAILS_BYTES` (the details of `etc_fail` are
cut by characters).

An outcome report (complete, failure, BPMN error, unlock) is tried up to `ETC_REPORT_ATTEMPTS` times
(default 3) with pauses of 1 s, 2 s, ... A task whose outcome still cannot be reported is logged and
not dropped: its lock expires, the engine offers it again and the handler runs again. Delivery is
at-least-once, so handlers should be idempotent.

`etc_bpmn_error`, `etc_fail` and `etc_unlock` record the outcome and then exit the handler (status
0). Inside `$(...)` they only leave the substitution, so call them directly, never in a command
substitution. A task takes one outcome; a second one is refused. A handler that sets an outcome and
then exits non-zero is reported with its outcome, and a warning is logged. An outcome file that a
handler wrote itself (not through these functions) is invalid and leads to a failure report.

Misuse of the handler API fails the task, also when the handler ignores the returned status (no
`set -e`, or a call inside `$(...)`): reading a variable the task does not carry, or an invalid value
for `etc_set`. The failure carries the reason and the stderr tail as details and counts the retries
down. An outcome the handler set explicitly wins over such an error.

Handler output: stdout goes to the worker's stdout. stderr is collected in a file and replayed to the
worker's stderr, every line prefixed `[task <id>]`, when the handler ends (not while it runs).

### Handler API

Call these from inside a handler; outside one they fail with an error.

| Function | Meaning |
|---|---|
| `etc_var NAME` | Prints the value of variable `NAME`. A `Json` or `Object` value prints as its text, null as an empty line. A variable the task does not carry is an error naming the fetched variables |
| `etc_var_type NAME` | Prints the engine type (`String`, `Integer`, `Json`, ...) |
| `etc_var_json NAME` | Prints the typed value as JSON (`{value, type, valueInfo}`) |
| `etc_has_var NAME` | Succeeds when the task carries `NAME` |
| `etc_task FIELD` | Prints a field of the locked task (`id`, `topicName`, `businessKey`, `processInstanceId`, `processDefinitionKey`, `activityId`, `retries`, `priority`, `tenantId`, ...); empty when null |
| `etc_set NAME VALUE [TYPE]` | Sets a process variable for the completion or the BPMN error; the last value of a name wins |
| `etc_set_local NAME VALUE [TYPE]` | Sets a variable local to the task's execution (sent with `complete`) |
| `etc_bpmn_error CODE [MESSAGE]` | Raises a BPMN error and exits the handler |
| `etc_fail MESSAGE [DETAILS] [RETRIES] [RETRY_TIMEOUT_MS]` | Reports a failure and exits the handler |
| `etc_unlock` | Unlocks the task and exits the handler |
| `etc_extend_lock MS` | Extends the lock to `MS` milliseconds from now |
| `etc_log LEVEL MESSAGE...` | Logs one line to stderr when `LEVEL` (`debug`, `info`, `warn`, `error`) is at least `ETC_LOG_LEVEL` |
| `etc_http METHOD PATH [BODY] [TIMEOUT_MS]` | Calls the REST API (path relative to `ETC_BASE_URL`, with the configured authentication) and prints the body. `BODY` is JSON text or `@FILE` (the content of `FILE`); it never goes through a command-line argument of `curl`. A transport error, a status outside 2xx or an answer larger than `ETC_MAX_RESPONSE_BYTES` is logged and returns 1 |

Request bodies and variable values never travel as command-line arguments (bodies are sent from
files): large variables work and payloads do not show in the process list. Task ids from the engine
are percent-encoded in URLs; the ids `.` and `..` are refused. The folder of a task (its variables and
the handler's stderr) is removed when the task's run ends, after its outcome is reported.

The functions for the worker script are `etc_subscribe` and `etc_run`.

### Variable types

`etc_set` takes a type as its third argument. No type is guessed: without one the value is a
`String`, so `007` stays the string `007`.

| Type | Accepts |
|---|---|
| `String` (default) | any text |
| `Boolean` | `true` or `false` |
| `Short`, `Integer`, `Long` | a whole number within the type's range (`-32768..32767`, `-2147483648..2147483647`, `-9223372036854775808..9223372036854775807`); all digits are kept, no floating point on the way |
| `Double` | a JSON number (`3.14`, `-1e10`) |
| `Date` | the engine's format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, for example `2026-12-15T10:00:00.000+0100` |
| `Json` | valid JSON text |
| `Null` | the empty string |

A value that does not fit its type is a handler API error (see above). Fetched values print as text:
`Json` as its text, null as an empty line; `etc_var_type` tells the engine type.

### Subscription options

`etc_subscribe TOPIC HANDLER [OPTIONS]`; a topic can be subscribed once.

| Option | Meaning |
|---|---|
| `--lock-duration MS` | Lock duration of this topic (default `ETC_LOCK_DURATION`) |
| `--vars a,b` | Fetch only these variables (default: all) |
| `--local-vars` | Fetch only variables local to the task's execution |
| `--business-key KEY` | Only tasks of process instances with this business key |
| `--process-definition-id ID`, `--process-definition-ids a,b` | Filter by process definition id |
| `--process-definition-key KEY`, `--process-definition-keys a,b` | Filter by process definition key |
| `--process-definition-version-tag TAG` | Filter by version tag |
| `--tenant-id ID`, `--tenant-ids a,b`, `--without-tenant-id` | Filter by tenant |
| `--process-variable NAME=VALUE` | Only tasks whose process has this string variable value (repeatable) |
| `--deserialize-values` | Fetch serialized object variables deserialized |
| `--include-extension-properties` | Fetch the activity's extension properties |
| `--retries N` | Attempts for this topic (default `ETC_RETRIES`) |
| `--retry-timeout MS` | Delay before a retry (default `ETC_RETRY_TIMEOUT`) |

### Behaviour worth knowing

- **One fetch for all topics**: a single fetch-and-lock request carries all subscriptions, and
  `ETC_MAX_TASKS` is one budget shared by all topics. The request asks only for as many tasks as
  there are free slots, so the worker never locks tasks it cannot start.
- **Long polling**: a fetch waits up to `ETC_ASYNC_RESPONSE_TIMEOUT` for tasks. The engine only wakes
  a long poll for new tasks, so a task whose retry timeout or lock expires is picked up at the next
  poll cycle, up to that timeout later. Lower it when short retry delays matter. `0` or a negative
  value disables long polling; the worker then pauses `ETC_POLL_INTERVAL` after an empty fetch.
- **Lock renewal**: while a handler runs, the lock is extended at half the lock duration
  (`ETC_AUTO_EXTEND_LOCK`, on by default). A failed extension is logged as a warning.
- **Failed fetches** back off exponentially with jitter, from `ETC_BACKOFF_INITIAL` up to
  `ETC_BACKOFF_MAX`; every error is logged with the HTTP status and the engine's message.
- **Graceful shutdown**: on `TERM` or `INT` (Ctrl-C) fetching stops at once: a fetch in flight is
  ended together with its `curl`, and tasks that a fetch had already returned are unlocked. The
  running handlers get `ETC_SHUTDOWN_TIMEOUT` to finish and report. Handlers still running then are
  stopped together with every process they started (found with `pgrep`, from procps), their tasks
  are unlocked, and `etc_run` returns 1. The `TERM` and `INT` traps of the calling script are
  restored when `etc_run` returns.
  A `TERM` sent to the whole process group (systemd `KillMode=control-group`, `kill -- -PGID`) also
  reaches the handlers directly, so they do not drain. For a graceful drain send it to the worker
  process only (for example `KillMode=mixed`).
- **Handler environment**: handlers are separate processes. The library exports the `ETC_*`
  configuration, so a handler that sources `$ETC_LIB` uses the same engine, and it sets
  `ETC_TASK_FILE`, `ETC_TASK_DIR`, `ETC_TASK_ID` and `ETC_TOPIC` for the handler.
- **Credentials stay out of handlers**: `ETC_USERNAME`/`ETC_PASSWORD`, `ETC_BEARER_TOKEN` and
  `ETC_BEARER_TOKEN_CMD` are not exported. An executable handler gets them only with
  `ETC_HANDLER_CREDENTIALS=true`, which it needs when it calls `etc_extend_lock` or `etc_http`.
  Function handlers run in a subshell of the worker and can use the credentials (`etc_http` works),
  but the programs they start do not inherit them. A variable your worker script exported itself
  stays exported.
- **Credentials and `curl`**: they are passed to `curl` through its configuration on stdin; a value
  with a line break is refused; tracing (`set -x`) is switched off while they are expanded.
- **Answer size**: `ETC_MAX_RESPONSE_BYTES` is enforced by `curl --max-filesize` and, for answers of
  unknown length with `curl` before 8.4 (which does not stop them), by a size check after the
  download.
- **Misconfiguration fails loudly**: an invalid `ETC_*` value, a missing `curl`, `jq` or `pgrep`, a
  `jq` older than 1.7, or a handler that is neither a function nor an executable file is an error at
  `etc_run` or `etc_subscribe`, not a default.

### Limitations

- No writing of `Object`, `File` or `Bytes` variables: `etc_set` knows the types above. Reading
  works (as text; `--deserialize-values` for objects).
- One process per task; not meant for high throughput.
- At-least-once: when an outcome cannot be reported (`ETC_REPORT_ATTEMPTS` exhausted), the task is
  offered again after its lock expires and the handler runs again.
- One `ETC_MAX_TASKS` budget shared by all topics (no per-topic concurrency).
- No starting of processes, message correlation or other engine APIs.
- A task that becomes available again after a failure (its retry timeout) does not wake a waiting
  long-polling fetch: the worker sees it when that fetch ends, at the latest after
  `ETC_ASYNC_RESPONSE_TIMEOUT` (observed on Operaton 2.0 to 2.2). Lower it when retries must start promptly.

## Configuration

Read from the environment when `etc_run` starts; an invalid value is an error, not a default.
Durations are milliseconds. Integer settings must be written without leading zeros (`08` is
refused).

| Variable | Default | Meaning |
|---|---|---|
| `ETC_BASE_URL` | `http://localhost:8080/engine-rest` | REST root of the engine, including `/engine-rest` (a trailing `/` is removed) |
| `ETC_WORKER_ID` | `operaton-bash-<host>-<random>` | Worker id used to lock tasks |
| `ETC_MAX_TASKS` | `10` | Tasks requested per fetch and running at once, shared by all topics (at least 1) |
| `ETC_ASYNC_RESPONSE_TIMEOUT` | `30000` | Long-polling timeout; `0` or negative disables long polling (then `ETC_POLL_INTERVAL` pauses after an empty answer) |
| `ETC_POLL_INTERVAL` | `1000` | Pause after an empty fetch when long polling is disabled |
| `ETC_LOCK_DURATION` | `30000` | Lock time of fetched tasks (per topic: `--lock-duration`; at least 1) |
| `ETC_AUTO_EXTEND_LOCK` | `true` | Extend the lock at half the lock duration while a handler runs (`true` or `false`) |
| `ETC_USE_PRIORITY` | `false` | The engine returns tasks by priority (`true` or `false`) |
| `ETC_RETRIES` | `3` | Total attempts per task (at least 1); the first failure reports `ETC_RETRIES - 1`, later ones count down, 0 raises an incident |
| `ETC_RETRY_TIMEOUT` | `0` | Delay before a failed task is available again |
| `ETC_REPORT_ATTEMPTS` | `3` | Attempts to report an outcome (complete, failure, BPMN error, unlock), with pauses of 1 s, 2 s, ...; at least 1. When all fail, the task becomes available again after its lock expires and the handler runs again (at-least-once: make handlers idempotent) |
| `ETC_BACKOFF_INITIAL` | `500` | First pause after a failed fetch; doubles per failure (at least 1) |
| `ETC_BACKOFF_MAX` | `60000` | Upper bound of the pause after failed fetches (with jitter); not below `ETC_BACKOFF_INITIAL` |
| `ETC_REQUEST_TIMEOUT` | `30000` | Deadline of every call except the long poll (which adds `ETC_ASYNC_RESPONSE_TIMEOUT`); at least 1 |
| `ETC_SHUTDOWN_TIMEOUT` | `30000` | How long `etc_run` waits for handlers after `TERM` or `INT` |
| `ETC_MAX_RESPONSE_BYTES` | `16777216` | Largest answer accepted from the engine (curl `--max-filesize`, plus a size check after the download for answers of unknown length on curl before 8.4); a larger one is an error |
| `ETC_ERROR_DETAILS_BYTES` | `4000` | Largest error details sent with a failure (the stderr tail) |
| `ETC_HANDLER_CREDENTIALS` | `false` | `true` exports the credentials below to executable handlers (needed when such a handler calls `etc_extend_lock` or `etc_http`); `true` or `false` |
| `ETC_LOG_LEVEL` | `info` | `debug`, `info`, `warn` or `error`; the worker logs to stderr |
| `ETC_USERNAME`, `ETC_PASSWORD` | unset | HTTP basic authentication; `ETC_PASSWORD` is required with `ETC_USERNAME` |
| `ETC_BEARER_TOKEN` | unset | Bearer authentication with a static token |
| `ETC_BEARER_TOKEN_CMD` | unset | Bearer authentication: a command run with `bash -c` for every request, printing the token |

Basic authentication, `ETC_BEARER_TOKEN` and `ETC_BEARER_TOKEN_CMD` are mutually exclusive; the worker
refuses to start otherwise. Credentials are passed to `curl` through its configuration on stdin
(`-K -`), never as arguments, so they do not show in the process list; a value with a line break is
refused, and tracing (`set -x`) is switched off while they are expanded. They are not exported to
handlers unless `ETC_HANDLER_CREDENTIALS=true`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.2 | `operaton/operaton` latest 2.2.x (2.2.3) |
| 2.1 | `operaton/operaton` latest 2.1.x (2.1.6) |
| 2.0 | `operaton/operaton` 2.0.0 |

Bash: every build runs the unit tests on the runner's Bash (5.x on `ubuntu-latest`) and on Bash 4.3,
the oldest supported version (a pinned `bash:4.3` container); the integration tests run on the runner's Bash.

## Example

[`example/`](example/): a credit-check worker for the topic `credit-check` with the BPMN model,
`compose.yaml`, and `deploy`, `start` and `result` commands. It shows completing with typed
variables, a BPMN error for unknown customers and a retried transient failure.

## Development

Run everything inside `clients/bash`. The stages of `.github/scripts/client-build.sh` take the
extension's path relative to the repository's root and change to the root themselves:

```bash
../../.github/scripts/client-build.sh clients/bash install       # checks bash 4.3+, curl, jq, shellcheck; unpacks bats-core 1.11.1 into .bats/
../../.github/scripts/client-build.sh clients/bash lint          # shellcheck -x on the library, tests and example
../../.github/scripts/client-build.sh clients/bash unit          # bats tests/unit on this Bash, then in a bash:4.3 container (needs Docker); no engine
../../.github/scripts/operaton-engine.sh start 2.2.3             # Operaton 2.2.3 on http://localhost:8080, container operaton-engine
OPERATON_URL=http://localhost:8080/engine-rest \
  ../../.github/scripts/client-build.sh clients/bash integration # bats tests/integration, needs the running engine
../../.github/scripts/operaton-engine.sh stop
```

`OPERATON_URL` defaults to `http://localhost:8080/engine-rest`. To test another version, start
`operaton/operaton:<version>` instead (`operaton-engine.sh start <x.y.z>`). The unit tests fake the
engine; the integration tests run the worker end to end against the real engine, covering typed
variables, retries until an incident, BPMN errors caught by a boundary event, lock extension, unlock,
the business key filter, `ETC_MAX_TASKS`, graceful stop and the [example](example/).

Without a Bash 4.3+ on the machine (macOS), run the stages in a Linux container with the worktree
mounted. The `bats/bats:1.11.1` image carries Bash 5 and bats-core; add the tools the tests need:

```bash
docker run --rm -v "$PWD/../..":/src -w /src/clients/bash --entrypoint sh bats/bats:1.11.1 \
  -c 'apk add --no-cache jq curl procps && bats tests/unit'
```

For the integration tests give the engine and the test container a shared network and pass
`-e OPERATON_URL=http://<engine-container>:8080/engine-rest`.

### Design decisions and best guesses

- Distribution: the coordinate type is `download` (`operaton-etc.sh` in `extension.yml`), fetched from
  the tag `clients/bash/v<version>`; nothing is published to a registry.
- The version is the line `ETC_VERSION="..."` in the library, which the release workflow rewrites.
- One combined fetch-and-lock request for all topics (one `ETC_MAX_TASKS` budget) instead of one
  fetch loop per topic.
- A task runs in a background subshell that starts the handler; the handler's stderr goes to a file
  and is replayed when the handler ends, rather than streamed through a process substitution: its
  last lines could still be unwritten when the error details are read.
- No type inference for `etc_set`: a value is a `String` unless the caller names the type.
- Credentials go to `curl` through its config on stdin and are not exported to handlers by default
  (`ETC_HANDLER_CREDENTIALS`), so neither the process list nor a handler's child processes show them.
- Request bodies are sent from files (`--data-binary @FILE`), never as arguments: no size limit of
  the command line, nothing in the process list.
- jq 1.7 is required: it keeps integer literals as written, jq 1.6 turns large `Long` values into
  doubles.
- Outcome reports are retried (`ETC_REPORT_ATTEMPTS`) before the task is left to its lock expiry;
  the guarantee is at-least-once.
- Shutdown stops the whole process tree of a handler (`pgrep -P`), so no `curl` or child program
  outlives the worker.
- Handler failures use the engine's retry counter, so the counter survives worker restarts.
- `ETC_RETRIES` means total attempts (first failure reports `ETC_RETRIES - 1`), as in the Go client.

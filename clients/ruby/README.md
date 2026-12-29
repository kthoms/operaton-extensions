# Ruby External Task Client

External task client for Operaton in Ruby (gem `operaton-external-task-client`) with long polling, typed variables, retries, BPMN errors, back-off and graceful shutdown, standard library only.

## When to use

Use it for workers written in Ruby (a Rails application's background process, a script, a service) that process Operaton external tasks (`operaton:type="external"` service tasks and events with an external implementation) over the engine's REST API (`/engine-rest/external-task`). It needs nothing but HTTP access to the engine, so a worker can run anywhere and scale independently.

How it runs: one polling thread fetches and locks tasks for all subscribed topics in a single request (long polling), and every task runs its handler in its own thread, at most `max_parallel_executions` at a time. Handlers therefore run concurrently: do not share mutable state between them without a lock, and in Rails wrap work that uses ActiveRecord in `Rails.application.executor.wrap { ... }`.

Not for:

- exactly-once processing: an external task is processed at least once. A handler may run again after a crash, after a lock expired while it was still running (use `extend_lock` for long work) or after `retries`. Make the step idempotent;
- other engine APIs (deploying, starting processes, querying): the client covers the `/external-task` endpoints (fetch-and-lock, complete, failure, BPMN error, extend lock, unlock) and setting variables; use Net::HTTP or a REST API client for the rest;
- Java workers: use the Operaton Spring Boot external task client.

## Installation

The current version is a prerelease (`0.1.0.pre`), and RubyGems and Bundler skip prereleases unless asked: use `--pre`.

```bash
gem install operaton-external-task-client --pre
```

or in your `Gemfile` (name the prerelease version, or a requirement that includes it):

```ruby
gem "operaton-external-task-client", ">= 0.1.0.pre"
```

Once a release without the `.pre` suffix is published, plain `gem install operaton-external-task-client` and `gem "operaton-external-task-client"` are enough.

Ruby 3.2 or newer. There is no runtime dependency: the gem uses `net/http`, `json` and `erb` from the standard library.

## Usage

```ruby
require "operaton/external_task_client"

Oetc = Operaton::ExternalTaskClient # an alias: the constants stay out of Object

client = Oetc::Client.new(
  base_url: "http://localhost:8080/engine-rest",
  auth: Oetc::Auth.basic("demo", ENV.fetch("OPERATON_PASSWORD")) # or Oetc::Auth.bearer("token"), or none
)

client.subscribe("charge-card", variables: %w[amount customer], lock_duration: 60) do |task, service|
  amount = task.variables["amount"]                      # typed values arrive as Ruby values
  raise Oetc::BpmnError.new("CARD_DECLINED", "declined", { reason: "limit" }) if amount > 5_000   # handle_bpmn_error
  service.complete({ charged: true, total: amount * 1.19 })                                      # complete
end

client.run # polls until SIGINT/SIGTERM, then stops fetching and lets running handlers finish
```

The rest of this page writes the class names unqualified (`Client`, `Auth`, `BpmnError`, `Typed`, ...). Qualify them as above, or `include Operaton::ExternalTaskClient` inside your own module (as [`example/worker.rb`](example/worker.rb) does), not at the top level: that would mix `Error`, `Request`, `Client` and the other constants into `Object`.

### The handler

`handler.call(task, service)`: a block or any callable with two parameters (`client.subscribe("topic", handler)`).

- `task` is an immutable `ExternalTask`: `id`, `topic_name`, `worker_id`, `retries` (nil until the first failure), `priority`, `lock_expiration_time`, `activity_id`, `activity_instance_id`, `execution_id`, `process_definition_id`, `process_definition_key`, `process_definition_version_tag`, `process_instance_id`, `tenant_id`, `business_key`, `error_message`, `error_details`, `suspended`, `create_time`, `extension_properties` (with `include_extension_properties: true`) and `variables`.
- `service` ends the task with exactly one of `complete(variables = nil, local_variables = nil)`, `handle_failure(error_message:, error_details: nil, retries: 0, retry_timeout: 0)`, `handle_bpmn_error(code, message = nil, variables = nil)` and `unlock`. `extend_lock(duration)` and `set_variables(variables, local: false)` do not end it. `handle_failure` with `retries: 0` makes the engine open an incident.
- The handler's return value is ignored. Only the calls on `service` (or a raise) end the task; a handler that returns normally has done nothing to the task unless it called one of them (see below).
- Raising ends the task for you. `raise BpmnError.new(code, message, variables)` reports a BPMN error; any other exception, whatever its class (`StandardError`, `ScriptError` such as `NotImplementedError` or `LoadError`, `SystemStackError`, a custom `Exception` subclass), reports a failure (`handle_failure`): the message is the exception's message, the details its class, message and backtrace. The first failure sets the retries to `max_attempts - 1`, each further one decrements the retries of the task, at 0 the engine opens an incident; the task becomes available again after `retry_timeout`.
- A handler that returns without ending the task unlocks it (and a warning is logged): a task is never left locked by accident. `SignalException` (so `Interrupt`), `SystemExit` and `NoMemoryError` are the only ones not rescued: they propagate. A handler that raises after it ended the task is only logged.
- If the engine cannot be reached to report the outcome, the error is logged and the lock expires on its own; the task is then fetched again.

`subscribe(topic, handler = nil, **options, &block)` returns a `Subscription` (`#unsubscribe`). A topic has one handler. Options per subscription:

| Option | Meaning |
|---|---|
| `lock_duration` | seconds; defaults to the client's |
| `variables` | names to fetch; all when omitted, none for `[]` |
| `local_variables` | also fetch local variables of the execution |
| `business_key` | only tasks of this business key |
| `process_definition_id`, `process_definition_ids` | filter by definition id(s) |
| `process_definition_key`, `process_definition_keys` | filter by definition key(s) |
| `process_definition_version_tag` | filter by version tag |
| `process_variables` | only instances having these process variable values (`{ region: "eu" }`; strings, numbers, booleans) |
| `tenant_id`, `tenant_ids`, `without_tenant_id` | tenant filters |
| `include_extension_properties` | fetch `operaton:properties` into `extension_properties`; default `false`, sent explicitly |

Outside a handler, `client.task_service` has the same actions for a task or a task id: `complete(task, variables)`, `handle_failure(task, error_message: ...)`, `handle_bpmn_error(task, code)`, `extend_lock(task, duration)`, `unlock(task)`, `set_variables(task, variables, local: false)`.

### Variables

Plain Ruby values get their natural type; anything else raises `VariableError` instead of guessing:

| Ruby | Engine type |
|---|---|
| `nil` | Null |
| `true`, `false` | Boolean |
| `String` (valid text) | String |
| `Integer` within 32 bit / within 64 bit | Integer / Long (beyond 64 bit: error) |
| `Float` (finite) | Double |
| `Time` | Date (sent as UTC, `yyyy-MM-dd'T'HH:mm:ss.SSS+0000`) |
| `Hash`, `Array` | Json |
| `OperatonFile` | File |

Use `Typed.string / boolean / short / integer / long / double / date / json / xml / bytes / file / null / object(value, type_name, data_format)` to choose the type. `Typed.json` takes a Hash, an Array or a String of JSON text; a binary String that is not valid UTF-8 is refused as String and must be `Typed.bytes`. On the task, `task.variables["name"]` returns the Ruby value (Long as `Integer`, Double as `Float`, Date as `Time` with the engine's offset, Json parsed, Bytes as a binary String, Short as `Integer`; an `Object` variable in a JSON data format is parsed, other formats stay as the serialized String; a type the client does not know is returned as received). `task.variables.typed("name")` returns a `TypedValue` (`type`, `value`, `value_info`), `to_h` and `typed_to_h` return all of them, `key?` tells a missing variable from a null one. Fetched variables are read-only (`VariableError` on `set`); build new ones with `Variables.from(hash)` or pass a Hash to `complete`. `Variables.from(hash).dirty_wire` returns the typed JSON form the REST API expects (`{ "name" => { "type" => ..., "value" => ..., "valueInfo" => ... } }`); use it in a REST call of your own, such as starting a process instance (the client does not start processes; the example does so with Net::HTTP).

Files: `OperatonFile.from_path(path)` and `OperatonFile.from_content(string, filename:, mime_type:, encoding:)` create one; the MIME type travels in the engine's `valueInfo.mimeType`, both ways. A file variable on a task is loaded on demand: `task.variables["doc"].load.content` fetches it through the engine (`/process-instance/{id}/variables/{name}/data`, falling back to the execution's local variable).

### Errors

- `ClientError`: misuse or a failure before the engine answered: an invalid option, an empty task id, a timeout, a connection failure, an answer that is not JSON. `VariableError < ClientError`.
- `EngineError`: the engine answered outside 2xx (redirects are not followed, so a 3xx is one too): `status`, `type`, `code` and `request` of the engine's error, the message names method, URL, status and the engine's message.
- `BpmnError`: raised by a handler to report a BPMN error.

All inherit from `Operaton::ExternalTaskClient::Error`. Nothing is swallowed: errors of a poll are logged and retried with back-off, errors of a handler are reported to the engine, errors that cannot be reported are logged with the task id.

### Lifecycle

`start` begins polling in a background thread, `stop(timeout: nil)` stops fetching, cancels a long poll in progress and waits for the running handlers (with a timeout it raises `ClientError` when some still run; they keep running). A task the engine locked for a poll at the very moment of `stop` is released when its lock expires. `run(signals: %w[INT TERM])` starts, blocks until a signal arrives and stops; it restores the previous signal handlers. `running?` and `active_tasks` tell the state; `auto_start: true` starts in the constructor. After a failed poll the client waits `interval * backoff_factor ** failures` seconds (at most `backoff_max_delay`) and resets this after a successful poll.

### Limitations

- No event emitter (the JS client has one): observe the client through the `logger`.
- Handlers are threads, so a handler that blocks forever holds one of the `max_parallel_executions` slots; use `extend_lock` for long work and timeouts for I/O.
- `stop` cannot interrupt a handler. Wrap long handlers in your own timeout.
- One connection per request (no keep-alive).
- `Object` variables are exchanged in their serialized form; deserialization into Ruby objects is not done.

## Configuration

Durations are seconds (`Integer` or `Float`); the client sends whole milliseconds, rounded up.

| Option of `Client.new` | Default | Meaning |
|---|---|---|
| `base_url` (required) | none | REST root of the engine, e.g. `http://localhost:8080/engine-rest`; no user info, query or fragment |
| `worker_id` | `operaton-ruby-<uuid>` | lock owner; unique per worker process |
| `max_tasks` | `10` | tasks per fetch-and-lock request |
| `max_parallel_executions` | `max_tasks` | handlers running at once; a poll never asks for more than the free slots |
| `async_response_timeout` | `30` | long polling: how long the engine holds a fetch open; `0` switches long polling off |
| `lock_duration` | `50` | default lock duration in seconds (per subscription: `lock_duration:`); a task whose lock expires while its handler runs is fetched again, so use `extend_lock` for long work |
| `interval` | `0.3` | pause between polls (none right after a poll that returned tasks) |
| `backoff_factor` | `2` | growth of the pause per failed poll in a row |
| `backoff_max_delay` | `60` | upper bound of that pause |
| `use_priority` | `true` | fetch by task priority |
| `sorting` | none | `[{ sort_by: "createTime", sort_order: "asc" }]` |
| `auth` | none | `Auth.basic(user, password)` or `Auth.bearer(token)` / `Auth.bearer { current_token }` |
| `interceptors` | `[]` | callables that receive the `Request` (`method`, `url`, `headers`, `body`) of every call, after `auth`; they may change it |
| `logger` | `StderrLogger` (info) | any object with `debug`, `info`, `warn`, `error` (a `::Logger` works); `NullLogger` logs nothing |
| `request_timeout` | `30` | timeout of one request; a long poll gets `async_response_timeout` on top. After a timeout the outcome of a write is unknown |
| `max_attempts` | `3` | attempts per task for a failing handler: the first failure sets `max_attempts - 1` retries (default: 2 retries, so 3 runs in all), each further failure decrements them, and at 0 the engine opens an incident |
| `retry_timeout` | `5` | seconds until a task that failed because of a handler error can be fetched again (default 5 s) |
| `ca_file` | system | CA bundle for an `https` engine |
| `auto_start` | `false` | start polling in the constructor |

A handler failure uses `max_attempts` and `retry_timeout`; an explicit `service.handle_failure` uses the `retries:` and `retry_timeout:` you pass (default `0` for both).

Credentials never appear in `inspect`, in an error message or in a log line: incomplete credentials (a user without a password or with an empty one, an empty token, a token with a line break) are refused when the client is built. Use throwaway values in tests and read real ones from the environment or a secret store. Basic authentication over plain `http` sends the password unencrypted: use `https` outside a development machine.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | `operaton/operaton` latest 2.0.x |
| 2.1 | `operaton/operaton` latest 2.1.x |
| 2.2 | `operaton/operaton` latest 2.2.x |

The integration tests run against these engine images; the unit tests run on Ruby 3.4 and, in a pinned container, on Ruby 3.2, the lowest version the gem declares.

## Example

[`example/`](example/): a support ticket triage worker (topic `classify-ticket`) with its BPMN model (route a ticket to a team with a due date, or discard spam with a BPMN error), a `compose.yaml` starting `operaton/operaton:2.2.3`, and a script that deploys the model and starts three tickets.

## Development

Ruby is not needed on the machine: the commands run in the official image, here with a named volume for the gems (`-v ruby-gems:/gems`):

```bash
cd clients/ruby
RB="docker run --rm --network host -v $PWD:/code -w /code -v ruby-gems:/gems -e BUNDLE_PATH=/gems ruby:3"
$RB bundle install
$RB bundle exec rubocop
$RB bundle exec rake test:unit
docker run -d --name operaton-rb -p 127.0.0.1:8080:8080 operaton/operaton:2.2.3     # wait for /engine-rest/engine
$RB env OPERATON_URL=http://127.0.0.1:8080/engine-rest OPERATON_VERSION=2.2.3 bundle exec rake test:integration
$RB gem build operaton-external-task-client.gemspec --output pkg/operaton-external-task-client.gem
```

CI runs the same stages through `.github/scripts/client-build.sh clients/ruby install|lint|unit|integration|package`, the integration stage once per minor in `extension.yml` against `operaton/operaton:<pin>` (the newest patch of each minor, from `compatibility/`). The `unit` stage also (without the `lint` gem group) runs the unit tests in the pinned `ruby:3.2-slim` container. The unit tests use a local HTTP server (WEBrick, a development dependency) as the engine; the integration tests (`test/integration`) deploy a process per test and check the outcome on the engine: typed variables of every type in both directions, completion, failure with retries and incident, BPMN error routing, lock extension, unlock, filters, graceful stop, cancelling a long poll, and the example end to end (`example_test.rb`). They need `OPERATON_URL` and `OPERATON_VERSION` and can share an engine.

Design notes and best-guess decisions:

- A fresh implementation against the shape of `clients/js` (the same operations; the same retry rule: the first failure sets `max_attempts - 1` retries; a handler that does not end the task unlocks it; a failed poll backs off; `stop` finishes tasks in flight); it is not a port, so there is no `origin.yml`. It is not identical to it: durations are seconds, `max_parallel_executions` is bounded, and the defaults of the clients differ in places (compare the tables of each README, for example the lock duration and `retry_timeout`).
- Durations are seconds, as in the Python client; the wire format stays milliseconds.
- `max_parallel_executions` defaults to `max_tasks` (the JS client has no limit by default), so a slow handler cannot make the number of threads grow without bound.
- Threads, not an event loop: the polling thread is cancelled with `Thread#raise` only while it is inside the fetch-and-lock request (`Thread.handle_interrupt` keeps tasks that already arrived from being lost), which makes `stop` fast with a long poll of 30 s.
- Standard library only. The logger is duck-typed instead of depending on the `logger` gem, which is a bundled gem from Ruby 3.5 on, and base64 uses `pack("m0")` for the same reason (`base64` left the default gems in 3.4).
- The runtime has no dependency; the development dependencies are `minitest`, `rake`, `rubocop` and `webrick`, all permissively licensed, in `Gemfile.lock` for reproducible builds. The gemspec lists files by glob: the release packs from a source archive, not from a git checkout.
- The gem version is `x.y.z.pre` between releases (the RubyGems form of a prerelease, also written into the gem's own entry in the two `Gemfile.lock` files by the release); the release drops the suffix.
- Not implemented: events (`on(:poll_error)`), keep-alive connections, deserialization of `Object` variables into Ruby objects, an asyncio-style (Fiber scheduler) client.

Sources: written for this repository, no code was taken from another project.

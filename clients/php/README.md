# PHP External Task Client

External task client for [Operaton](https://operaton.org) in PHP: a worker that fetches and locks external tasks over the REST API with long polling, runs your handler and reports the result.

## When to use

Use it for workers written in PHP (8.2 or newer) that process Operaton external tasks (`operaton:type="external"` service tasks, and send/intermediate/end events with an external implementation) over `/engine-rest/external-task`. It needs nothing but HTTP access to the engine, so the worker runs anywhere PHP runs (a CLI process, a container, a supervised daemon) and scales independently of the engine.

PHP runs one request at a time: the client is **single-threaded**, and the handlers of a fetched batch run one after another. All tasks of a batch are locked at fetch time, so the lock duration must cover the whole batch: with the defaults (`maxTasks` 10, lock 60 s) a batch whose handlers take more than about 6 s each loses the lock of its last tasks, and another worker (or this one) handles them a second time. Size `maxTasks` and `lockDuration` accordingly (or call `$service->extendLock()`), and start several worker processes for parallelism. Not for: Java workers (use the Operaton Spring Boot external task client), or running inside a web request (the worker is a long-running CLI process).

## Installation

```bash
composer require kthoms/operaton-external-task-client
```

PHP 8.2 or newer with `ext-curl`, `ext-json` and `ext-mbstring`; the only library dependency is `psr/log`. Install `ext-pcntl` (Linux and macOS CLI builds usually have it) for the graceful shutdown on SIGINT and SIGTERM, see [Graceful shutdown](#graceful-shutdown).

The package is published to Packagist from the release tag `clients/php/v<version>` of this repository through the split repository `kthoms/operaton-external-task-client-php`; before the first release, require it from a path or VCS repository.

## Usage

```php
use Kthoms\Operaton\ExternalTaskClient\BpmnError;
use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\ExternalTask;
use Kthoms\Operaton\ExternalTaskClient\ExternalTaskClient;
use Kthoms\Operaton\ExternalTaskClient\TaskFailure;
use Kthoms\Operaton\ExternalTaskClient\TaskService;
use Kthoms\Operaton\ExternalTaskClient\Variable;

$client = new ExternalTaskClient(new ClientConfig(baseUrl: 'http://localhost:8080/engine-rest'));

$client->subscribe(
    'process-invoice',
    function (ExternalTask $task, TaskService $service): array {
        $amount = $task->getVariable('amount');                      // typed values decoded to PHP
        if ($amount <= 0) {
            throw new BpmnError('INVOICE_REJECTED', 'no amount', ['reason' => 'empty']); // handleBpmnError
        }
        if (!partnerIsUp()) {
            throw new TaskFailure('partner down', retries: 3, retryTimeout: 30);         // handleFailure
        }

        return ['approved' => true, 'total' => Variable::long($amount * 100)];           // complete
    },
    variables: ['amount'],
    processDefinitionKey: 'invoice-processing',
);

$client->run(); // Ctrl-C / SIGTERM: stop fetching, finish the batch, return
```

Handler contract: any `callable(ExternalTask, TaskService): array|null` (a closure, an invokable object, a `[$object, 'method']`). The client always ends the task, a handler that returns does not leave it locked:

- Returning **`null` completes** the task without variables; returning an **array completes** it with those variables (name => value). Both apply unless the handler already finished the task through the service (`complete`, `handleFailure`, `handleBpmnError`, `unlock`). Any other return value fails the task with an error.
- **Throwing** fails the task: `BpmnError($code, $message, $variables)` throws a BPMN error; `TaskFailure($message, $details, $retries, $retryTimeout)` fails the task with explicit retry settings (neither is an `OperatonException`, so a `catch (OperatonException)` in your handler cannot swallow them); any other `Throwable` fails it with `Class: message` and the stack trace as error details (the trace may contain argument values, depending on `zend.exception_ignore_args`). A locked task is never dropped silently. The retries default to the task's retries minus one, or `defaultRetries` on the first failure; at `0` the engine creates an incident.
- A task whose variables cannot be decoded (a Json variable that is not valid JSON, an unparseable date) is failed with a message naming the variable and the cause, with the same retries and retry timeout as for a throwing handler; the other tasks of the batch are handled normally. A fetched task without an `id` or `topicName` cannot be reported to the engine: it is logged at error level and skipped, its lock expires by itself, and the rest of the batch is handled.
- If the outcome cannot be reported (the engine is unreachable), the error is logged and the task stays locked until its lock expires.
- `TaskService` offers `complete`, `handleFailure`, `handleBpmnError`, `extendLock`, `unlock`, `setVariables($variables, local: false)`, `setRetries` and `downloadFile`. `complete`, `handleFailure`, `handleBpmnError` and `unlock` finish the task; a second one throws `TaskServiceException`. Engine errors surface as `EngineException` (HTTP status, engine message and error type), unreachable engines as `EngineUnavailableException`.

`subscribe($topic, $handler, lockDuration:, variables:, localVariables:, businessKey:, processDefinitionId(s):, processDefinitionKey(s):, processDefinitionVersionTag:, tenantId(s):, withoutTenantId:, processVariables:, includeExtensionProperties:)` returns a `Subscription` (`->unsubscribe()`). `variables: null` fetches all variables, `[]` none. A topic is subscribed once. Poll once, for tests or your own loop, with `runOnce()` (returns the number of handled tasks).

### Variables

Plain PHP values map to their natural type: `bool` Boolean, `int` Integer (Long outside 32 bit), `float` Double, `string` String, `DateTimeInterface` Date, `array`/`stdClass` Json, `null` Null. Anything else throws `VariableException` rather than guessing. Pick the type explicitly with `Variable::string / boolean / integer / long / double / date / json / object($serialized, $typeName, $dataFormat) / file($content, $filename, $mimeType, $encoding) / bytes / null`. On the task, `getVariable()` returns the PHP value (Json parsed with big integers kept as strings, Date as `DateTimeImmutable`), `getTypedVariable()` the `Variable` with its type and value info. Object values arrive serialised (`deserializeValues=false`); File content is read with `$service->downloadFile($name)`.

### Graceful shutdown

`run()` installs handlers for `SIGINT` and `SIGTERM` with `ext-pcntl` (asynchronous signals), stops fetching, finishes the handler that is running, **unlocks the tasks of the batch that were not started** and returns; the previous signal handlers are restored. PHP runs a signal handler only when the blocking cURL call returns, so a signal that arrives **during a long poll is not acted on until the poll returns: stopping can take up to `asyncResponseTimeout`** (30 s by default). Tasks that poll locked while stopping are unlocked. Set `asyncResponseTimeout` below the stop grace period of your supervisor (Docker's default is 10 s, Kubernetes' 30 s), for example `asyncResponseTimeout: 5`. Without `ext-pcntl` (Windows, or a PHP build without it) `run()` throws `ConfigurationException`: use `run(installSignalHandlers: false)` and call `$client->stop()` from your own signal handler or supervisor.

### Authentication, TLS and logging

`Auth::basic($user, $password)` and `Auth::bearer($token)` (a string, or a closure that returns the current token for every request) set the `Authorization` header; both redact the secret in `__toString()` and in dumps. TLS is verified by default; `caBundle:` names a CA file, `tlsVerify: false` turns verification off and logs a warning when the client is constructed (do not use it in production). Password and token parameters carry `#[\SensitiveParameter]`, so they stay out of stack traces. Redirects are not followed. Logging goes to any PSR-3 logger passed as second constructor argument, by default to `error_log()` for warnings and errors.

## Configuration

`ClientConfig` (all durations in seconds, integers or floats):

| Option | Default | Meaning |
|---|---|---|
| `baseUrl` | `http://localhost:8080/engine-rest` | REST root of the engine (http or https, no credentials, query or fragment) |
| `workerId` | generated (host, pid, random) | lock owner; unique per worker process |
| `maxTasks` | `10` | tasks fetched and locked per request |
| `asyncResponseTimeout` | `30` | long polling timeout (`0`: no long polling, wait `idleInterval` between empty polls) |
| `lockDuration` | `60` | default lock duration (per subscription: `lockDuration:`); must cover the whole batch |
| `usePriority` | `true` | fetch by task priority |
| `includeExtensionProperties` | `true` | fetch `operaton:properties` |
| `defaultRetries` | `3` | retries set on a first failure |
| `defaultRetryTimeout` | `10` | delay before a failed task is fetched again |
| `backOff` | `new BackOff(1, 2, 60, 0.1)` | initial delay, factor, maximum, jitter after failed polls; reset by a successful poll |
| `idleInterval` | `1` | wait between empty polls when long polling is off |
| `auth` | none | `Auth::basic()` or `Auth::bearer()` |
| `headers` | `[]` | extra request headers |
| `requestTimeout` | `30` | timeout of ordinary requests (a long poll gets this plus `asyncResponseTimeout`) |
| `tlsVerify` | `true` | verify the server certificate |
| `caBundle` | none | path of a CA bundle file |
| `serviceRetries` | `2` | retries of task service calls, see below |

Defaults at a glance: lock duration **60 s**, retries on a first failure **3**, retry timeout **10 s**, `maxTasks` **10**, `includeExtensionProperties` **true**, long poll **30 s**.

`serviceRetries` applies to task service calls only (never to the fetch, which the loop's back-off retries). A **write** (`complete`, `handleFailure`, `handleBpmnError`, `extendLock`, `unlock`) is retried only when the request certainly never reached the engine (the connection could not be established: host or proxy not resolved, connection refused, TLS handshake failed; a timeout never counts, not even one that fires before any bytes arrive) or the answer was 503; it is **never repeated after a timeout or a dropped connection**, because then the outcome of the write is unknown: the engine may have executed it. The error is raised (`EngineUnavailableException`) and the client logs that it could not report the outcome; check the task in the engine if it matters. Reads and `setRetries` are also retried after timeouts and on 502/503/504.

Invalid values throw `ConfigurationException` at construction. Failed polls (engine down, 5xx) are retried with the back-off; a configuration or authorisation error is logged on every attempt and never ends the loop silently.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | `operaton/operaton` latest 2.0.x |
| 2.1 | `operaton/operaton` latest 2.1.x |
| 2.2 | `operaton/operaton` latest 2.2.x |

Needs PHP 8.2+. The unit tests run on the runner's PHP and, as the verification of the 8.2 floor, in the pinned `php:8.2-cli` container (`client-build.sh clients/php unit`); the integration tests run on the runner's PHP.

## Example

[`example/`](example/): an order-fulfilment worker (topic `reserve-stock`) with its BPMN model (reserve the stock, or a BPMN error to "Order backordered"), `compose.yaml` starting `operaton/operaton:2.2.3`, and a script that deploys the model and starts sample orders.

## Development

```bash
composer install
composer format                  # php-cs-fixer
composer lint                    # composer validate, php-cs-fixer --dry-run, phpstan level max
composer test:unit
OPERATON_URL=http://localhost:8080/engine-rest composer test:integration
composer archive --format=zip --dir=artifacts
```

CI runs the same stages through `.github/scripts/client-build.sh clients/php <stage>`. The unit tests cover variables, configuration, the task service, the polling loop (a fake transport) and the cURL transport (a `php -S` stub server). The integration tests (`OPERATON_URL`, `OPERATON_VERSION`; they fail, never skip, without an engine) deploy a BPMN with an external task and assert completion with typed variables, failure with retries and an incident, BPMN error routing, lock extension, unlock, filters, basic and bearer auth, backoff against a stopped endpoint, graceful stop and the example. Without PHP on the machine, run them from the official images: `docker run --rm -v "$PWD:/app" -w /app/clients/php composer:2 install` and `php:8.3-cli` (plus `docker-php-ext-install pcntl`) for the tests; start an engine with `docker run -d --rm -p 127.0.0.1:8080:8080 operaton/operaton:2.2.3`. The tests deploy uniquely named processes and can share an engine.

Design decisions and best guesses:

- The operations, the typed variables and the REST wire format follow the contract of the other external task clients (`docs/conventions/clients.md`); durations are seconds (as in the Python client), names are camelCase. **Differences from the JS client**: the lock duration defaults to 60 s (JS 50 s); a first failure sets `defaultRetries` = 3 with a 10 s retry timeout and later failures decrement the engine's value (JS: 2 retries, 5 s); a handler that returns `null` completes the task (JS unlocks a task the handler did not end); an explicit `handleFailure` without retries uses the task's retries minus one (JS: 0); there is no `sorting` option.
- PHP has no threads: handlers of a batch run sequentially; `maxTasks` defaults to `10`, so the lock must cover the whole batch (see above). One process fetches for all topics in a single request.
- A handler's normal return completes the task; an explicit service call still works.
- Fetched with `deserializeValues=false`; the client decodes Json, Date and Bytes itself so engine-side Java classes are never needed.
- `ext-curl` as transport (one reused handle, no redirects, http/https only) instead of a PSR-18 client: a long poll needs per-request timeouts and signal interruption that PSR-18 does not express. `psr/log` is the one dependency, so the worker logs to your logger.
- The version lives in `src/Version.php` (`composer.json` has none: Packagist reads the tag).
- Not implemented: the `sorting` option of fetch-and-lock and Windows signal handling (use `stop()` from your own mechanism).

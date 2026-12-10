# C# External Task Client

External task client for [Operaton](https://operaton.org) in C# (.NET 8): it fetches and locks external tasks over the REST API with long polling, runs one async handler per task and reports the result (complete, BPMN error or failure with retries).

## When to use

Use it for workers written in C# or another .NET language that process Operaton external tasks (`operaton:type="external"` service tasks and events with an external implementation) over `/engine-rest/external-task`. It needs only HTTP access to the engine, so the worker can run anywhere and scale independently. Not for Java workers (use the Operaton Spring Boot external task client).

## Installation

```bash
dotnet add package Kthoms.Operaton.ExternalTaskClient
```

The package targets .NET 8 (LTS) and runs on later runtimes. Its only dependency is `Microsoft.Extensions.Logging.Abstractions`; the JSON handling is `System.Text.Json`.

## Usage

```csharp
using Kthoms.Operaton.ExternalTaskClient;

await using var client = new ExternalTaskClient(new ExternalTaskClientOptions
{
    BaseUrl = new Uri("http://localhost:8080/engine-rest"),
    Authentication = ClientAuth.Basic("demo", "demo"),
});

client.Subscribe(
    "fraud-check",
    async (task, service, ct) =>
    {
        var amount = task.GetVariable("amount").AsDouble();
        if (amount > 10_000)
        {
            // handleBpmnError: an error boundary event with code FRAUD_SUSPECTED catches it
            throw new BpmnErrorException("FRAUD_SUSPECTED", "amount too high");
        }

        await service.ExtendLockAsync(TimeSpan.FromMinutes(1), ct); // optional
        await service.CompleteAsync( // complete
            new Dictionary<string, Variable> { ["riskScore"] = Variable.Of(10), ["approved"] = Variable.Of(true) },
            cancellationToken: ct);
    },
    new SubscriptionOptions { Variables = ["amount"], ProcessDefinitionKey = "fraud-check" });

using var stop = new CancellationTokenSource();
Console.CancelKeyPress += (_, e) => { e.Cancel = true; stop.Cancel(); };
await client.RunAsync(stop.Token); // start, wait, graceful stop
```

**Handler contract.** A handler is `Task (ExternalTask task, ITaskService service, CancellationToken ct)`.

- Returning normally completes the task without variables, unless the handler already settled it through the service (`CompleteAsync` with variables, `HandleFailureAsync`, `HandleBpmnErrorAsync`, `UnlockAsync`).
- Throwing `BpmnErrorException(code, message, variables)` becomes `handleBpmnError`.
- Throwing `TaskFailureException(message, details, retries, retryTimeout)` becomes `handleFailure` with exactly those values.
- Any other exception becomes `handleFailure` with the message and the exception text as details. Without explicit retries the client counts down: the task's retries minus one, or `DefaultRetries - 1` on the first failure; at 0 the engine creates an incident.
- A locked task is never dropped silently: an undecodable task is failed with 0 retries, a task whose topic was unsubscribed meanwhile is unlocked, and a failed report to the engine is logged at error level (the lock then expires and the engine hands the task out again).

**Task service** (`ITaskService`, one per task): `CompleteAsync(variables, localVariables)`, `HandleFailureAsync(message, details, retries, retryTimeout)`, `HandleBpmnErrorAsync(code, message, variables)`, `ExtendLockAsync(duration)`, `UnlockAsync()`. Settling a task twice throws `InvalidOperationException`. `client.TaskService(task)` gives one outside of a handler.

**Variables.** `Variable` keeps the engine's type and never converts silently: `Variable.Of(int)` is Integer, `Of(long)` is Long, `Of(double)` is Double, plus `Of(string)`, `Of(bool)`, `Of(DateTimeOffset)` (Date), `Of(short)` (Short), `Json(JsonNode | text)`, `Xml(text)`, `Bytes(byte[])` (base64 on the wire), `Object(serialized, objectTypeName, serializationDataFormat)` (a serialized Object; both names are required), `File(name, mimeType, content)` (mime type optional), `Null()`: every type the Go client can send. The accessors `AsString`, `AsBoolean`, `AsShort`, `AsInt`, `AsLong`, `AsDouble`, `AsDate`, `AsJson`, `AsXml`, `AsBytes` (Bytes or File), `AsSerializedObject` and the properties `ObjectTypeName`, `SerializationDataFormat`, `FileName`, `MimeType` throw `VariableException` on another type or a null value (`AsLong` also reads a Short or an Integer, a lossless widening). Unlike the Go client's `AsString`, `AsString` reads String only: Json, Xml and Object have their own accessors. Types without a mapping are `VariableType.Other` and passed through unchanged. A value that does not fit its type is a decode error, not a default. Object variables are fetched serialized (`deserializeValues=false`), so `AsSerializedObject` is the engine's text.

**Subscription options** (`SubscriptionOptions`): `LockDuration`, `Variables` (names; default all), `LocalVariables`, `BusinessKey`, `ProcessDefinitionId(s)`, `ProcessDefinitionKey(s)`, `ProcessDefinitionVersionTag`, `TenantIds`, `WithoutTenantId`, `ProcessVariables` (filter on process variable values), `IncludeExtensionProperties`. `Subscribe` returns a `Subscription`; `Unsubscribe()` stops fetching that topic. Each topic can be subscribed once; subscribe before or after `Start()`.

**Lifecycle.** `Start()` spawns the fetch loop; `StopAsync()` stops fetching and waits for running handlers (at most `ShutdownTimeout`, then the handlers' token is cancelled and `ShutdownTimeoutException` is thrown; a handler that then throws is reported like any other failing handler, so its retries count down, as in the Go and Rust clients, and the engine does not wait for the lock to expire); `RunAsync(token)` does both around a cancellation signal. A long poll in flight at stop is cancelled, so tasks the engine locked for it become available again once their lock expires. `DisposeAsync()` stops a started client; a handler that outlives the shutdown timeout can still report its result afterwards (the slot semaphore is not disposed for that reason).

Logging goes through `Microsoft.Extensions.Logging` (`new ExternalTaskClient(options, logger)`); without a logger nothing is written, so pass one in production. Pass your own `HttpClient` (for example from `IHttpClientFactory`) as the third constructor argument to control TLS and proxies; the client sets per-request timeouts itself.

## Configuration

`ExternalTaskClientOptions`:

| Option | Default | Meaning |
|---|---|---|
| `BaseUrl` | (required) e.g. `http://localhost:8080/engine-rest` | REST root of the engine |
| `WorkerId` | generated (host, process id, counter, random) | lock owner; unique per worker process |
| `MaxTasks` | `10` | tasks per fetch and handlers running at once (1 to 10000); a fetch never asks for more than free slots |
| `AsyncResponseTimeout` | `30 s` | long polling timeout (zero: no long polling, `Backoff.Initial` pause between empty polls) |
| `LockDuration` | `30 s` | default lock duration (per subscription: `LockDuration`) |
| `UsePriority` | `true` | fetch by task priority |
| `Authentication` | none | `ClientAuth.Basic(user, password)` or `ClientAuth.Bearer(token)` (secrets are redacted in `ToString`) |
| `Backoff` | `Initial 500 ms, Max 60 s, Factor 2.0` | delay after consecutive failed fetches; reset by a successful one |
| `DefaultRetries` | `3` | retries assumed for a task that has none yet |
| `RetryTimeout` | `10 s` | delay before a failed task can be fetched again |
| `RequestTimeout` | `30 s` | timeout of requests (a long poll gets this plus `AsyncResponseTimeout`) |
| `ShutdownTimeout` | `60 s` | how long `StopAsync` waits for running handlers |

Invalid values throw `ArgumentException` / `ArgumentOutOfRangeException` when the client is created.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | `operaton/operaton` latest 2.0.x |
| 2.1 | `operaton/operaton` latest 2.1.x |
| 2.2 | `operaton/operaton` latest 2.2.x |

## Example

[`example/`](example/): a fraud-check worker (topic `fraud-check`) as a small console project with its BPMN model (approve, or block with a BPMN error), `compose.yaml` starting `operaton/operaton:2.2.2`, and a `deploy` command that deploys the model and starts two transactions.

## Development

```bash
cd clients/dotnet
dotnet restore
dotnet format --verify-no-changes --no-restore      # format and style
dotnet build -c Release --no-restore -warnaserror   # warnings are errors, nullable enabled
dotnet test -c Release --filter "Category!=Integration"   # unit tests, no engine (an in-memory transport)
OPERATON_URL=http://localhost:8080/engine-rest dotnet test -c Release --filter "Category=Integration"
dotnet pack -c Release -o artifacts/nupkg
```

CI runs the same stages through `.github/scripts/client-build.sh clients/dotnet <stage>` with `actions/setup-dotnet` (.NET 8). The integration tests deploy a BPMN with an external task, run the client end to end and assert completion with typed variables in both directions, BPMN errors routed to the boundary event, failures counting retries down to an incident, the filters, extend lock and unlock, and graceful stop. They also run the example. Each test uses its own topic, so they share one engine. The engine is `OPERATON_URL` (for example started with `docker run -d --rm -p 127.0.0.1:8080:8080 operaton/operaton:2.2.2`), or, when only `OPERATON_VERSION` is set, an `operaton/operaton:<OPERATON_VERSION>` container started with Testcontainers.

Without a local .NET SDK, run the same commands in the official image: `docker run --rm -v "$PWD":/w -w /w mcr.microsoft.com/dotnet/sdk:8.0 dotnet test ...` (for Testcontainers mount `/var/run/docker.sock` and set `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal`).

Design decisions:

- Fresh implementation. camunda-worker-dotnet (MIT) informed the design of the feature set only; no code was ported, so there is no NOTICE.
- NuGet package id and root namespace `Kthoms.Operaton.ExternalTaskClient` are a guess; the library targets `net8.0` only (it runs on newer runtimes through roll-forward).
- One polling task fetches for all topics in a single request, bounded by free handler slots (a semaphore); shutdown waits by re-acquiring all slots.
- A handler that returns without settling completes the task (no variables); the handler can settle explicitly instead.
- Fetched with the engine's `deserializeValues=false`; `File` content is not part of fetch-and-lock (a fetched File has its name and mime type, `AsBytes` throws).
- `Json` variables are exchanged as the engine's JSON text and exposed as `System.Text.Json.Nodes.JsonNode`.
- A task id is escaped as one path segment (`Uri.EscapeDataString`); the ids `.` and `..` are refused, because URI normalization would resolve them to another resource.
- Not implemented: setting process variables outside of complete/failure/error, downloading file variable content. A fetched `File` variable cannot be sent back (it has no content); sending one fails with a `VariableException`.

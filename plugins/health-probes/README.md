# Health Probes

Reports job executor, database, deployment and failed-job health for liveness and readiness probes.

The plugin gives an Operaton engine four named health checks, each bounded by a time-out so that the probe
itself cannot hang, and, with Spring Boot, exposes them as Actuator health indicators in the `liveness` and
`readiness` groups that Kubernetes (or any load balancer) calls.

## When to use

- You run Operaton in Kubernetes or behind a load balancer and want traffic gated on the engine's own state: not ready
  while the job executor is stopped, the database does not answer, the expected process definitions are not
  deployed yet, or too many jobs failed without retries left.
- You want a probe that always answers: a database that blocks makes the check report `DOWN` after its time-out, and a
  group of checks answers within the longest time-out of its members (they run concurrently), so set the probe's
  `timeoutSeconds` above that (see the Kubernetes snippet).

Not for you if the health state of the Operaton Spring Boot starter's own `jobExecutor` and `processEngine` indicators is enough: they
report job executor and engine details, but with no time-out, no database or deployment check and no groups. The two
sets can run side by side (this plugin's indicators are named `operaton...`). The plugin
does not repair anything and does not check external systems of your delegates (a payment service that is down is not
an engine failure). Which check belongs in liveness is a decision with consequences: a liveness failure restarts the
pod. The defaults put only the job executor there and keep the database out (restarting every pod does not fix a
database outage); see [Configuration](#configuration).

## Installation

**Spring Boot 4** (Actuator on the class path):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.health-probes</groupId>
  <artifactId>health-probes-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

The starter registers the plugin as a `ProcessEnginePlugin` bean (Operaton's Spring Boot starter adds every such
bean to the engine), one Actuator `HealthIndicator` per check, and puts the configured checks into the groups
`liveness` and `readiness` (it also enables the Actuator probes: `management.endpoint.health.probes.enabled=true`). The
Actuator health API (`org.springframework.boot.health.contributor`) exists from Spring Boot 4.0, so the starter needs Boot 4.0 or newer;
the Operaton minors 2.0 to 2.2 all run on Spring Boot 4.0 or newer.

**Plain engine** (no Spring):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.health-probes</groupId>
  <artifactId>health-probes-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

```java
HealthProbesPlugin plugin = new HealthProbesPlugin();
plugin.setFailedJobThreshold(20);
configuration.getProcessEnginePlugins().add(plugin);
ProcessEngine engine = configuration.buildProcessEngine();
HealthChecks checks = plugin.getHealthChecks();   // available once the engine is built
```

**Shared engine / distribution**: put the jar into the engine's classpath (e.g. `lib/`) and register the plugin in
`bpm-platform.xml`. Every setting is a text, `int`, `long` or `boolean` property, so no subclass is needed; the list
`requiredProcessDefinitionKeys` is the comma-separated text property `requiredProcessDefinitionKeysCsv`. The engine
reads each `<property>` text as written (it is not trimmed).

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.healthprobes.HealthProbesPlugin</class>
  <properties>
    <property name="failedJobThreshold">20</property>
    <property name="requiredProcessDefinitionKeysCsv">order-fulfillment,invoice</property>
  </properties>
</plugin>
```

On a shared engine the plugin is only the API (`getHealthChecks()` from a servlet or JMX bean you write); the
Actuator integration is for Spring Boot.

## Usage

### The checks

| Check | UP when | DOWN when | Time-out |
|---|---|---|---|
| `jobExecutor` | the engine's job executor is running and its acquisition thread is alive | it is stopped, its acquisition thread died (`isActive()` alone stays true then), or the engine has none; always UP when the executor is not required (`jobExecutorRequired`) | `checkTimeoutMillis`; no query, never cached |
| `database` | a query through the engine's own connection path (data source, pool, transaction) answers: it reads the small `ACT_GE_PROPERTY` table | the query fails or does not answer in time (blocked data source, exhausted pool, network partition) | `databaseTimeoutMillis`; one tiny query, cached |
| `deployments` | at least `minimumDeployments` deployments exist and a process definition exists for every `requiredProcessDefinitionKeys` entry | fewer deployments, or a required key is missing | `databaseTimeoutMillis`; one count plus one count per required key, cached |
| `failedJobs` | at most `failedJobThreshold` jobs have no retries left | more than that | `databaseTimeoutMillis`; one query fetching at most threshold + 1 rows, cached |

**Query cost.** The database checks are cached for `cacheTtlMillis` (default 5 s), so probes every few seconds from many
pods cost a handful of small queries per TTL, not one set per request; the `jobExecutor` check is always live. The
`failedJobs` query filters `RETRIES_ = 0` and `ACT_RU_JOB` has no index on `RETRIES_`: it stops after threshold + 1 hits,
but on a healthy table (no failed jobs) the database scans `ACT_RU_JOB` once per TTL. On a very large job table either raise
the TTL, or add an index on `RETRIES_` yourself (an index on a column the engine rewrites on every job failure is
your decision, so the plugin does not create one), or leave `failedJobs` out of the groups (it is then evaluated only for
`/actuator/health`).

A check that throws is `DOWN` with the exception type in `detail` (the cause is logged at `WARN`; messages are not put
into the probe answer because it is often unauthenticated). A check that does not finish within its time-out is
`DOWN` with the detail `timed out after <n> ms`.

### Spring Boot

```yaml
management:
  endpoint:
    health:
      show-details: when-authorized      # the probes need only the status code
operaton:
  extensions:
    plugin:
      health-probes:
        required-process-definition-keys: order-fulfillment
        failed-job-threshold: 20
        database-timeout: 1s
        liveness-checks: jobExecutor
        readiness-checks: jobExecutor,database,deployments
```

```yaml
# Kubernetes container spec
livenessProbe:
  httpGet: { path: /actuator/health/liveness, port: 8080 }
  periodSeconds: 10
  timeoutSeconds: 3        # above the longest check time-out (2 s by default); the Kubernetes default is 1 s
readinessProbe:
  httpGet: { path: /actuator/health/readiness, port: 8080 }
  periodSeconds: 10
  timeoutSeconds: 3
```

`GET /actuator/health/liveness` answers 200 while `livenessState` and the liveness checks are `UP`, 503 otherwise;
`/actuator/health/readiness` likewise for the readiness group. Each group is one indicator
(`operatonLiveness`, `operatonReadiness`) that runs the group's checks concurrently in one call and reports one detail entry
per check (`status`, `detail`, `durationMillis`), so the group answers within the longest time-out of its checks, not the sum,
and on the servlet and the reactive health endpoint alike (the reactive endpoint evaluates indicators on other threads, which
is why the checks of a group are not spread over one indicator each). Besides these, every check is an indicator of its own
(`operatonJobExecutor`, `operatonDatabase`, `operatonDeployments`, `operatonFailedJobs`) for custom groups and the overall
`/actuator/health` (not meant as a probe: the group indicators and the single checks both appear there, evaluated one after
another, so on the servlet endpoint it can take about the sum of the single database checks' time-outs while the database
stalls; with a cache time above 0 the repeated checks cost no further query, with `cache-ttl=0` they do). A single indicator evaluates only its own
check. Until the engine is
built every indicator is `DOWN` with the detail "the process engine has not started yet". The group entries are
defaults of the lowest precedence: an `management.endpoint.health.group.readiness.include` of your own wins, and you
then name the indicators yourself.

### Plain API

```java
HealthChecks checks = plugin.getHealthChecks();
CheckResult database = checks.check(HealthChecks.DATABASE);   // name, status UP|DOWN, detail, duration
List<CheckResult> all = checks.checkAll();                    // the four checks run concurrently
```

A probe starts its own evaluation of each check, or joins the evaluation that is running within its time-out because a
probe that overlaps in time started it; nothing else is shared between probes except the cached result (`cache-ttl`). A
stalled evaluation holds its one worker thread until the stalled call returns; a probe that finds the evaluation of an
earlier, timed-out probe still running does not start another one (that would pile up threads on a stalled database) and
reports the check `DOWN` with the detail "still running: ...", never `UP`. The late answer of an evaluation that exceeded
its time-out is not cached either.

**Age of an answer.** Without the cache (`cache-ttl=0`) an `UP` answer comes from an evaluation that started at most one
time-out before the probe (a joined evaluation reflects the state when it started) and finished within its time-out. With
the cache it is at most `cache-ttl` plus one time-out old: a database that stalls shows up at the latest after that.

## Configuration

Plugin properties (setters on `HealthProbesPlugin`); with the starter the same names under
`operaton.extensions.plugin.health-probes.*` in kebab-case.

| Plugin property | Starter property | Type | Default | Meaning |
|---|---|---|---|---|
| | `enabled` | boolean | `true` | register the plugin and the indicators at all |
| | `configure-health-groups` | boolean | `true` | add the checks to the `liveness` and `readiness` groups and enable the Actuator probes |
| `databaseTimeoutMillis` | `database-timeout` | long ms / `Duration` | 2000 ms | time-out of `database`, `deployments`, `failedJobs`; 1 ms to 60 s |
| `checkTimeoutMillis` | `check-timeout` | long ms / `Duration` | 2000 ms | time-out of `jobExecutor`; 1 ms to 60 s |
| `jobExecutorRequired` | `job-executor-required` | boolean | engine's `jobExecutorActivate` (starter: `operaton.bpm.job-execution.enabled`, default `true`) | `false` on a node that does not execute jobs: the check is then `UP`; a node with job execution disabled never reports `DOWN` for it |
| `cacheTtlMillis` | `cache-ttl` | long ms / `Duration` | 5000 ms | how long the results of `database`, `deployments`, `failedJobs` are reused; 0 to 60 s, 0 queries on every probe |
| `failedJobThreshold` | `failed-job-threshold` | long | `100` | `failedJobs` is `DOWN` above this many jobs without retries left; 0 to 100000 |
| `minimumDeployments` | `minimum-deployments` | int | `0` | `deployments` is `DOWN` below this many deployments; at least 0 |
| `requiredProcessDefinitionKeys` (`requiredProcessDefinitionKeysCsv` in `bpm-platform.xml`) | `required-process-definition-keys` | list | empty | process definition keys that must be deployed |
| | `liveness-checks` | list | `jobExecutor` | checks in the `liveness` group; names: `jobExecutor`, `database`, `deployments`, `failedJobs` |
| | `readiness-checks` | list | `jobExecutor`, `database`, `deployments` | checks in the `readiness` group |

Invalid values (an empty `liveness-checks` or `readiness-checks` list, a time-out outside 1 ms to 60 s, a negative threshold or minimum, a blank key, an unknown check name in
`liveness-checks` or `readiness-checks`) stop the engine or the application from starting; the message names the
property. Use one plugin instance per engine. With the defaults `failedJobs` is in neither group (a failed-job backlog
sits in the shared database, so it would make every pod unready at once); put it into `readiness-checks` when you want
that, as the example does.

`jobExecutorRequired` defaults to whether the engine is meant to run jobs: with a plain engine its `jobExecutorActivate`
setting; with the starter `operaton.bpm.job-execution.enabled` (the starter cannot use `jobExecutorActivate`, because
Operaton's Spring Boot starter builds the engine with it `false` and starts the executor when the application is
ready). A node with job execution disabled is therefore never DOWN for the job executor, neither unready nor restarted.
While a node that should run jobs has not started its executor yet, the check is DOWN (readiness fails until it runs).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The engine tests run on an embedded engine (H2), the example's integration test on PostgreSQL 17. The starter needs Spring Boot 4.0 or newer (the Boot versions of the Operaton minors are 4.0 for 2.0 and 2.1, and 4.1
for 2.2); the build compiles and tests it against the Spring Boot version the repository pins (4.2), the Actuator API
it uses has existed since Boot 4.0.

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `HealthProbesPlugin` | CODE-6 requires every plugin class to extend it; there is no public base class to extend instead | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the bean type the Spring Boot starter collects and adds to the engine (`@ConditionalOnClass` guard) | the plugin interface registered through `processEnginePlugins` (`CODE-6`); there is no public interface to register instead | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | `preInit` parameter: `isJobExecutorActivate()` (the default of `jobExecutorRequired`). `engineClosed` reads `getJobExecutor()` separately, through `ProcessEngineImpl.getProcessEngineConfiguration()`'s covariant return (not the `preInit` parameter): the public `ProcessEngineConfiguration` has no `getJobExecutor()`, only the `isJobExecutor*`/`setJobExecutor*` flag accessors | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.ProcessEngineImpl` | cast in `postProcessEngineBuild`, for the engine-closed check: `JobExecutor.hasRegisteredEngine` takes this type | none found: the public `ProcessEngine.getProcessEngineConfiguration()` returns the public `ProcessEngineConfiguration`, which has no job executor accessor, and `hasRegisteredEngine` takes this type | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobExecutor` | the executor the check reads: `isActive()`, the acquisition thread (read by reflection from the protected field `jobAcquisitionThread`), and `hasRegisteredEngine` | none found: `ProcessEngineConfiguration` has no job executor accessor and `ManagementService` reports no executor state | no (grandfathered) |
| `org.operaton.bpm.engine.impl.jobexecutor.RuntimeContainerJobExecutor` | `instanceof` test: a container-managed executor has no acquisition thread of its own, so the check reports UP instead of DOWN | none found: the class is in the impl package, and the public API exposes no executor type | no (grandfathered) |

## Example

[`example/`](example/): an order-fulfillment service whose liveness and readiness probes are driven through a stopped job
executor, stuck orders and a paused PostgreSQL container, with the exact HTTP answers. Run it from the extension's
root with its own `./mvnw`, see the [example README](example/README.md).

## Development

```bash
cd plugins/health-probes   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl health-probes-plugin -am verify -Doperaton.version=2.2.2   # one declared minor (pins in compatibility/)
```

### Design notes and best-guess decisions

- **Kind**: plugin (it observes the engine; no process step calls it). Written from scratch; no code is ported.
- **Time bound**: every check runs on a daemon worker thread and the caller waits with `Future.get(timeout)`. The
  worker is not interrupted on a time-out (a JDBC call blocked in a socket read does not react to it); it ends when
  the call returns. The time bound, not the call, is what keeps the probe from hanging. A time-out reports `DOWN`
  (not an unknown state) so that readiness fails closed.
- **Cache**: completed results of the three database checks are reused for `cacheTtlMillis`; a time-out is never
  cached; the time bound counts from the start of the evaluation, so later callers of a stalled check get DOWN at once
  and do not wait again. The job executor check is not cached because it costs nothing and a stopped executor should show up at once.
- **Closing**: the plugin detects that the engine was closed (the engine unregisters from its job executor) on the next
  probe, reports DOWN "the process engine is closed" without querying and stops its threads; worker threads also end
  after 5 s of idleness, and Spring closes the plugin with the context.
- **Thread bound per check**: at most one evaluation of a check runs at a time (at most four worker threads per engine),
  and repeated probes of a stalled check do not start new queries against a database that is not answering; they report
  "still running" until the stalled call returns. This is a bound on threads, not a cache: the only reuse of a result is
  `cache-ttl`.
- **One indicator per group**: the Actuator may evaluate the indicators of a group on one thread after another (servlet) or
  concurrently on other threads (reactive). State shared between indicators (an earlier design started a group's checks from
  every indicator, and a later probe could join such a leftover evaluation and report UP for a stalled database) cannot work
  on both, so a group is one indicator that runs its checks in a single call and shares nothing.
- **Database check goes through the engine** (`ManagementService.getProperties()`) instead of `Connection.isValid`, so
  an exhausted pool or a blocked data source shows up as the engine would experience it, and the check needs no SQL
  dialect. It reads a table of a few rows.
- **Job executor check**: requirement derived from the engine's job execution setting (starter: the Operaton property),
  overridable with `jobExecutorRequired`; besides `isActive()` it looks at the acquisition thread (a protected field
  of `JobExecutor`, read by reflection in `JobExecutorCheck` only; an engine without it fails at start-up).
- **Default groups**: liveness has only `jobExecutor`; readiness has `jobExecutor`, `database`, `deployments`. A
  database outage must not restart pods, and a failed-job backlog is shared state. Both are configurable.
- **Group wiring** is an `EnvironmentPostProcessor` (default property source with the lowest precedence) rather than a
  `HealthEndpointGroupsPostProcessor`: the groups then show up in the Actuator configuration like hand-written ones, an
  application override replaces them, and the Actuator's own start-up validation checks the names.
- **Indicator names** are `operaton<Check>` to avoid a clash with the Spring Boot `db` indicator and the Operaton
  starter's `jobExecutor` indicator.
- **Failure detail** shows the exception type only; the full exception is logged at `WARN` on each failing probe.
- **Spring Boot 4 only** for the starter (new Actuator package names). The plain API is independent of Spring.
- **Several engines**: the starter wires the single engine of a Spring Boot application; with several engines use one
  `HealthProbesPlugin` per engine and the plain API.

# Kubernetes Job

Runs a Kubernetes Job from a BPMN service task and continues the process when it finishes, with success and failure mapping, a bounded log tail and cleanup.

## When to use

Use it when a process step is a containerised batch run: a nightly process hands each customer file to a `file-processor` image, waits until the Job has completed, reads the end of the pod log into a variable and cleans the Job up. The step is a service task of the external task topic `kubernetes-job`; its input parameters name the image, command, environment, resource limits and deadline.

How it waits is the point of the design: **no engine thread and no job executor thread is held while the Job runs.** A worker inside the engine fetches and locks the external task, creates the Job and then waits event driven (one informer per allowed namespace watches the connector's Jobs and re-lists them every `resync-period`, so a missed event is caught by the resync). While the Job runs the worker extends the task's lock every third of `lock-duration` and reads each waited-for Job once then (a bounded read load on the API server, one request per tracked Job, in addition to the events); when it has finished the worker reads the log tail, completes the task (or throws the BPMN error, or fails it) and deletes the Job.

Semantics to know before modelling:

- **At-least-once; one Job per step while the Job exists.** The Job name is derived from the engine identity and the activity instance (`<job-name-prefix>-<24 hex digits of SHA-256 of the engine id and the activity instance id>`). When a node dies, a lock expires or a retry runs the step again, the worker finds the Job of the same name (it carries the engine id and the activity instance id) and waits for it instead of starting another. **A second Job can start when the Job is gone when the step is run again:** it was deleted by someone else, or `ttl-after-finished` removed it (`ttlSecondsAfterFinished` counts from the moment the Job finished) while no node held the task, for example because every node was down for longer than the TTL after the Job finished but before the step was completed. The side effect then runs twice. `ttl-after-finished` (default `PT24H`) must therefore be at least twice `lock-duration`, which the configuration enforces, and should be longer than the longest outage you accept. A Job of the same name that belongs to another activity instance or to another engine identity is never adopted: the step fails with an incident, without retries.
- **Every engine (database) has its own identity in the cluster.** Every Job carries its engine's identity as the label `operaton.org/engine-id`, and the identity goes into the Job name, so two engines on separate databases, which can hand out the same activity instance ids, never adopt or delete each other's Jobs. By default the identity is the installation id that the engine stores in its own database (the property `operaton.installation.id`, created once under a database lock when the first node of that database starts): all nodes of one engine share it and keep adopting each other's Jobs, and engines on different databases differ, whatever they are named. Set `engine-id` to choose it yourself (for example when a database is cloned, which clones the installation id too); an explicit value wins. **Change `engine-id` (or move the engine to another database) only while no Jobs run:** the identity is part of the Job name and of the label the worker watches, so the Jobs that run under the old identity are no longer watched, their tasks start a second Job under the new name once their locks expire, and the old Jobs are left to `activeDeadlineSeconds` and `ttl-after-finished`. At startup the worker also checks that the installation id it holds is the one stored in the database; when several nodes start a new database at the same time one may hold an id that was rolled back, and it then refuses to start (restart it, or set `engine-id`).
- **A retry after a failure starts fresh only if the Job was deleted.** With the default `cleanup=always` a failed Job is deleted, so an incident that is retried creates a new Job. With `cleanup=on-success` or `never` the failed Job stays and a retry of the same step adopts it and fails again at once: delete the Job first.
- **The step is the process's view of the Job, not a transaction.** The Job runs in the cluster, outside the engine transaction. Design the container to be safe when its step is run again (for example, a customer file that was processed already is skipped).
- **Failure is an incident by default.** A Job that fails (`BackoffLimitExceeded`, `DeadlineExceeded`, a timeout, a Job deleted by someone else) fails the external task with no retries, which opens an incident whose message names the Job and the reason and whose details hold the log tail. With `onFailure=bpmn-error` the connector throws a BPMN error instead; the model must catch it with an error boundary event, because an uncaught BPMN error does not create an incident in Operaton (the execution just ends).
- **After the Job ran, the connector does not fail the step for what it can no longer repeat.** A log tail that cannot be read, a message or tail that cannot be stored, a Job that cannot be deleted are logged at `WARN` with the Job and the task, and the step completes; the variables `<prefix>LogTail` and `<prefix>Message` can then be unset. A Job that could not be deleted is removed by Kubernetes after `ttl-after-finished`.
- **A call the policy refuses fails loudly and creates nothing.** An image outside `allowed-images`, a namespace outside `allowed-namespaces`, an environment variable name outside `allowed-env-names`, a Secret outside `allowed-secrets`, a limit or deadline above its maximum, an unknown or malformed parameter: the task fails without retries and the incident message names the parameter and the limit. A parameter that is set but blank (for example `${emptyVariable}`) is refused too, not treated as unset: leave a parameter out to get its default. Nothing is clamped or defaulted silently.
- **What a process author can reach, and the trust boundary.** The people who can deploy a model (the BPMN authors) are trusted to the extent of the configuration: they can run any image that matches `allowed-images`, with any command, in any allowed namespace, with the resource limits and deadline up to the configured maxima, and they can read a pod's log tail. They cannot pick the cluster, a namespace or image outside the lists, a Secret that is not listed, or an environment variable that is not listed. **Secrets are passed by reference, not protected from the process author:** the Secret's value is never in the model, a variable or a log line of the connector, but the command is the author's, so `sh -c 'echo $DB_PASSWORD'` prints the value of any key of any Secret in `allowed-secrets` into the log, and the log tail is stored as the process variable `<prefix>LogTail` (visible in Cockpit, the REST API and the history) and, after a failure, in the details of the incident. List only Secrets that every model author may use; a name in `allowed-env-names` may be set as a literal value (`env`) as well as from a Secret (`secretEnv`). Set `max-log-tail-lines` and `default-log-tail-lines` to `0` to read no log at all: then no log reaches a variable or an incident. Keep `allowed-images` narrow: an image that contains a shell is a shell.
- **The pod is hardened as far as root images allow.** No service account token, `allowPrivilegeEscalation: false`, all Linux capabilities dropped, the `RuntimeDefault` seccomp profile, a read-write root file system, and `runAsNonRoot` not set (it would refuse root images such as `busybox`). That meets the "restricted" Pod Security level except `runAsNonRoot`: in a namespace that enforces `restricted` the pods of root images are rejected by admission and the step ends with `DeadlineExceeded`, so use images that run as non-root there, or enforce `baseline`. The Job has no `imagePullSecrets` and no `serviceAccountName`: images are pulled with what the namespace's default service account provides (a private registry needs `imagePullSecrets` on that service account).

Not for: long-running services (a Job is a batch run), CronJobs (schedule with a BPMN timer), Jobs with several pods or parallelism, init containers or volumes (the Job has one container, `restartPolicy: Never`), or clusters you cannot give a service account that may list and watch Jobs. For one-off commands on a host, use the [SSH connector](../ssh/README.md).

## Installation

The connector is an engine plugin: it needs the engine and a cluster, nothing else from Operaton.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.kubernetes-job</groupId>
  <artifactId>kubernetes-job-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Configure at least `allowed-namespaces` and `allowed-images` (see Configuration); the application refuses to start without them. The starter registers the plugin as a bean and closes it with the application. For a log tail longer than `string-variable-limit` the engine needs Spin JSON (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); add them if your application does not have them.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.kubernetes-job</groupId>
  <artifactId>kubernetes-job-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
KubernetesJobConfig config = new KubernetesJobConfig();
config.setKubeconfig("/etc/operaton/kubeconfig");
config.setAllowedNamespaces(List.of("batch"));
config.setAllowedImages(List.of("registry\\.example\\.com/batch/.*"));
config.setAllowedEnvNames(List.of("CUSTOMER_FILE"));
KubernetesJobConnectorPlugin plugin = new KubernetesJobConnectorPlugin(config);
configuration.getProcessEnginePlugins().add(plugin);
// after the engine is closed: plugin.close();
```

`close()` stops the worker and releases the Kubernetes client; Jobs that run stay in the cluster, and the next node that starts adopts them.

**Shared engine / distribution**: put `kubernetes-job-connector-VERSION.jar` and its dependencies (`io.fabric8:kubernetes-client`, `kubernetes-httpclient-jdk` and their dependencies) into the engine's `lib/` and name a small subclass of `io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorPlugin` in `bpm-platform.xml`. `bpm-platform.xml` converts only text and primitive properties, so the subclass builds the configuration in its constructor:

```java
public class BatchJobPlugin extends KubernetesJobConnectorPlugin {
    public BatchJobPlugin() {
        KubernetesJobConfig config = new KubernetesJobConfig();
        config.setAllowedNamespaces(List.of("batch"));
        config.setAllowedImages(List.of("registry\\.example\\.com/batch/.*"));
        setConfig(config);
    }
}
```

**Cluster permissions.** The service account (in-cluster) or the kubeconfig user needs, in every allowed namespace: `batch/jobs`: `create`, `get`, `list`, `watch`, `delete`; `pods`: `list`, `get`; `pods/log`: `get`.

## Usage

A service task with `operaton:type="external"` and the configured topic (default `kubernetes-job`) runs a Job. The parameters are the **local variables** of the task, set as `operaton:inputParameter`s; a name that is not in the table is refused, so a typo fails instead of being ignored. Only the parameters of the table are read from the task: the worker fetches those names and nothing else (a Java value is deserialized only for them, and the engine's own deserialization checks apply), and it learns the names of the task's other local variables without reading their values. The variables the engine itself creates for a multi-instance step (`loopCounter`, `nrOfInstances`, `nrOfActiveInstances`, `nrOfCompletedInstances`) are no parameters and are never refused, so a service task with a multi-instance marker runs one Job per instance. A loop over a collection works as well: the engine keeps its element variable (`operaton:elementVariable`) on the execution above the one that holds the input parameters, so it is not seen as a parameter.

| Parameter | Type | Default | Meaning |
|---|---|---|---|
| `image`\* | text | | The container image; must match one of `allowed-images` completely. |
| `namespace` | text | `default-namespace` | The namespace; must be one of `allowed-namespaces`. |
| `command` | list of text | the image's entrypoint | The container `command`. |
| `args` | list of text | the image's | The container `args`. |
| `env` | map of text | none | Literal environment variables; every name must be in `allowed-env-names`. |
| `secretEnv` | map of text | none | Environment variables read from a Secret: name to `<secret>:<key>`; the name must be in `allowed-env-names`, the Secret in `allowed-secrets`. The value is never in the model or in a variable, but a command can print it (see the trust boundary above). |
| `cpuLimit` | quantity | `default-cpu-limit` | CPU limit, also the request; at most `max-cpu-limit`. |
| `memoryLimit` | quantity | `default-memory-limit` | Memory limit, also the request; at most `max-memory-limit`. |
| `activeDeadlineSeconds` | whole number | `default-active-deadline` | The Job's `activeDeadlineSeconds`, 1 to `max-active-deadline`. Kubernetes enforces it: a Job past it fails with `DeadlineExceeded`. |
| `backoffLimit` | whole number | `0` | How often Kubernetes retries a failed pod, 0 to `max-backoff-limit`. |
| `onFailure` | `fail` \| `bpmn-error` | `fail` | `fail`: the task fails without retries (incident). `bpmn-error`: the connector throws a BPMN error. |
| `errorCode` | text | `KUBERNETES_JOB_FAILED` | The error code of that BPMN error; only with `onFailure=bpmn-error`. |
| `cleanup` | `always` \| `on-success` \| `never` | `always` | When the Job and its pods are deleted (foreground propagation). A Job that timed out is always deleted. |
| `logTailLines` | whole number | `default-log-tail-lines` | The number of log lines read; 0 reads no log. At most `max-log-tail-lines`. |
| `logTailChars` | whole number | `string-variable-limit` | The most characters of the log tail kept (the end of it); 1 to `max-log-tail-chars`. |
| `resultPrefix` | text | `kubernetesJob` | The prefix of the result variables. |

\* required. Quantities are Kubernetes quantities (`500m`, `2`, `512Mi`).

A minimal step (list and map parameters use the `operaton:list` and `operaton:map` elements):

```xml
<bpmn:serviceTask id="processFile" name="Process customer file"
                  operaton:type="external" operaton:topic="kubernetes-job">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="image">registry.example.com/batch/file-processor:1.4.2</operaton:inputParameter>
      <operaton:inputParameter name="args">
        <operaton:list><operaton:value>--file</operaton:value><operaton:value>${customerFile}</operaton:value></operaton:list>
      </operaton:inputParameter>
      <operaton:inputParameter name="env">
        <operaton:map><operaton:entry key="CUSTOMER_FILE">${customerFile}</operaton:entry></operaton:map>
      </operaton:inputParameter>
      <operaton:inputParameter name="secretEnv">
        <operaton:map><operaton:entry key="DB_PASSWORD">customer-db:password</operaton:entry></operaton:map>
      </operaton:inputParameter>
      <operaton:inputParameter name="activeDeadlineSeconds">900</operaton:inputParameter>
      <operaton:inputParameter name="onFailure">bpmn-error</operaton:inputParameter>
      <operaton:inputParameter name="errorCode">FILE_PROCESSING_FAILED</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:boundaryEvent id="fileFailed" attachedToRef="processFile">
  <bpmn:errorEventDefinition errorRef="Error_FileProcessingFailed"/>
</bpmn:boundaryEvent>
```

**Result variables** (with the default prefix; the task completes with them, and the BPMN error carries them too):

| Variable | Value |
|---|---|
| `kubernetesJobName` | The Job's name. |
| `kubernetesJobNamespace` | Its namespace. |
| `kubernetesJobStatus` | `SUCCEEDED` or `FAILED`. |
| `kubernetesJobReason` | The reason Kubernetes gave (`CompletionsReached`, `BackoffLimitExceeded`, `DeadlineExceeded`), or `Timeout` (still running `wait-grace` after its deadline) or `JobNotFound` (deleted by someone else). |
| `kubernetesJobMessage` | The condition's message. |
| `kubernetesJobLogTail` | The end of the log of the Job's newest pod, at most `logTailLines` lines and `logTailChars` characters. Unset when `logTailLines` is 0, the Job has no pod, or the log could not be read. |

Text up to `string-variable-limit` characters is stored as a `String`; a longer log tail (`logTailChars` above the limit) is stored as an object value in the JSON data format that reads back as the same `String`. That needs Spin JSON in the engine: without it a call that may produce such a tail (`logTailChars` above the limit) is refused before the Job is created.

**Timeouts.** The wait for a Job is bounded by `activeDeadlineSeconds`, which Kubernetes enforces, and by `wait-grace` after it as a backstop: a Job still running then is deleted and the step ends as a failure with reason `Timeout`. To bound the whole step in the model, add a timer boundary event; it cancels the step and the connector deletes the orphaned Job at its next lock extension.

## Configuration

Properties of the Spring Boot starter, prefix `operaton.extensions.connector.kubernetes-job.`; the plain-engine plugin takes the same names as setters of `KubernetesJobConfig`. An invalid value stops the engine at startup with the property and the allowed range in the message.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Switches the auto-configuration off (starter only). |
| `kubeconfig` | path | unset | A kubeconfig file. Unset: the in-cluster service account when running in a pod, otherwise the client's own lookup (`KUBECONFIG`, `~/.kube/config`). |
| `context` | text | unset | The kubeconfig context; unset: its current context. |
| `topic` | text | `kubernetes-job` | The external task topic the worker serves. |
| `allowed-namespaces` | list | **required** | The namespaces a Job may be created in. |
| `default-namespace` | text | the only allowed | The namespace of a call without one; required when several are allowed. |
| `allowed-images` | list of regular expressions | **required** | An image must match one completely, and consists of printable ASCII characters. Escape the dots of a host name (`registry\.example\.com/batch/.*`): an unescaped `.` matches any character. |
| `allowed-env-names` | list | none | The environment variable names a call may set. |
| `allowed-secrets` | list | none | The Secrets a call may reference. |
| `default-cpu-limit` / `max-cpu-limit` | quantity | `500m` / `2` | The CPU limit of a call without one, and the highest a call may ask for. |
| `default-memory-limit` / `max-memory-limit` | quantity | `512Mi` / `2Gi` | The same for memory. |
| `default-active-deadline` / `max-active-deadline` | duration | `PT1H` / `PT6H` | The `activeDeadlineSeconds` of a call without one, and the highest allowed; positive whole seconds. |
| `max-backoff-limit` | int | `3` | The highest `backoffLimit`, 0 to 100. |
| `job-name-prefix` | text | `operaton` | The prefix of the Job names; a DNS label of at most 20 characters. |
| `engine-id` | label value | the installation id of the engine's database | The identity of this engine (cluster) in the Kubernetes cluster: a label of every Job and part of its name; a Job of another identity is never adopted; change it only while no Jobs run. Letters, digits, `-`, `_`, `.`, at most 63 characters. |
| `ttl-after-finished` | duration | `PT24H` | `ttlSecondsAfterFinished` of every Job that is not kept (`cleanup` other than `never`): the safety net for Jobs the connector could not delete, and the time in which a finished Job can still be adopted by a node that takes the task over. At least twice `lock-duration`. |
| `wait-grace` | duration | `PT2M` | How long after its deadline a Job may still run before it is deleted and the step fails with `Timeout`. |
| `lock-duration` | duration | `PT1M` | The lock on an external task; extended every third of it while the Job runs, one engine transaction per tracked Job. Keep `max-concurrent-jobs` times the duration of one extension well below a third of it (with the default 20 Jobs and `PT1M` that is no concern; with several hundred Jobs use a longer lock). `PT2S` to `PT1H`. |
| `poll-interval` | duration | `PT2S` | How often the worker fetches new tasks from the engine. |
| `resync-period` | duration | `PT30S` | The informers' resync: every known Job is re-evaluated this often, event or not. `PT1S` to `PT1H`. |
| `max-concurrent-jobs` | int | `20` | The most Jobs one node waits for at once, 1 to 1000; further tasks stay unfetched. |
| `max-retries` | int | `3` | The retries of a task whose start failed for a reason that may pass (a cluster call failed), 0 to 100. |
| `retry-timeout` | duration | `PT30S` | The wait before the engine hands such a task out again. |
| `request-timeout` | duration | `PT30S` | The deadline of one cluster request, a log read included. `PT1S` to `PT10M`. |
| `connect-timeout` | duration | `PT10S` | The deadline for connecting to the API server. |
| `string-variable-limit` | int | `2000` | The longest string variable of the engine's database: 2000 on Oracle, up to 4000 on the others. 1 to 4000. |
| `default-log-tail-lines` / `max-log-tail-lines` | int | `100` / `1000` | The log lines read when a call names none, and the most it may ask for, 0 to 100000. `0` and `0` read no log at all. |
| `max-log-tail-chars` | int | `65536` | The most characters of log tail a call may ask for; at least `string-variable-limit`. |
| `worker-id` | text | random per start | The id the worker locks tasks with. |

The cluster credentials are never in these properties: use the kubeconfig file or the pod's service account.

## Compatibility

| Operaton | Verified with |
|---|---|
| 2.2 | 2.2.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.0 | 2.0.x (latest patch) |

The tests run against a real cluster, k3s (Kubernetes 1.33) in Testcontainers, and the Fabric8 Kubernetes client 7.9. Kubernetes 1.33 is the only cluster version that is tested; the connector uses the stable `batch/v1` Job API, the `job-name` label of a Job's pods and the `Complete` and `Failed` conditions.

## Example

[`example/`](example/README.md) is a nightly customer-file process: a Spring Boot application whose process runs one Job per customer file on a k3s cluster, waits for it, and routes a failed file to a review task. Run it from this folder with its own wrapper:

```bash
cd connectors/kubernetes-job
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
./mvnw -pl example spring-boot:run
```

## Development

Build and test from this folder (Docker is needed for the k3s and PostgreSQL containers; on Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`):

```bash
cd connectors/kubernetes-job
./mvnw -B verify
./mvnw -B -pl kubernetes-job-connector -am verify -Doperaton.version=2.0.0   # a pin of compatibility/operaton-<minor>/pom.xml
```

The tests start one k3s container per JVM and run the engine tests against it: success with exact result variables and log tail, failure as incident and as BPMN error, a Job past its deadline, every refusal of the policy, log tail truncation at the line and character bounds and at the `string-variable-limit` boundary, cleanup, an orphaned Job after the process instance was cancelled, and the takeover of a running Job by another node (no second Job), the timeout backstop, the loss of a task's lock, the cap on concurrent Jobs, a multi-instance step, an engine whose database goes away and a cluster that goes away, and the refusal to adopt a Job of another engine.

### Design notes and best-guess decisions

- **Name.** The extension is `kubernetes-job` (the backlog's name), not `kubernetes`: it covers the Job API only, and the name leaves room for other Kubernetes extensions.
- **External task instead of Connect connectors or delegates (`CODE-7`).** The task of the connector is to wait for a long-running external effect without holding an engine thread. A `JavaDelegate` or Connect connector runs inside the engine transaction on a job executor thread for as long as it takes; the sibling connectors with a long wait (SMS status callbacks) split the step in two. An external task is one BPMN element, gets its lock extension, retries, incident and BPMN error from the engine, and survives a node's death (the lock expires and another node adopts the Job). The worker runs inside the engine through the public `ExternalTaskService`.
- **Authoritative state is the cluster.** An event only triggers an evaluation; the worker reads the Job again before it decides. In-memory state is an index of the Jobs this node waits for and is rebuilt from the engine (locks) and the cluster (Jobs) after a restart.
- **Timeout is the Job's active deadline** plus `wait-grace`, instead of a separate client-side timer parameter, so Kubernetes and the connector agree on when the Job ended. A BPMN timer boundary event is the way to bound the step in the model.
- **Default `onFailure=fail`, default `cleanup=always`.** A failure is loud by default, and a retried incident starts a fresh Job. `bpmn-error` and `on-success`/`never` are opt-ins.
- **`allowed-env-names` and `allowed-secrets`** implement "env names from configuration, secrets by reference only": the process chooses values, the configuration chooses names and Secrets. The default is none, so a deployment that configures nothing cannot inject anything.
- **Requests equal limits** so the pod is in the Guaranteed QoS class and the policy is one number per resource.
- **`ttl-after-finished` is set on every Job that is not kept**, so a Job that could not be deleted is still removed by Kubernetes.
- **Pod security** (`JobFactory`): no service account token, `allowPrivilegeEscalation: false`, `capabilities.drop: [ALL]` and the `RuntimeDefault` seccomp profile; `runAsNonRoot` is not set, which would refuse root images such as `busybox` (see "The pod is hardened as far as root images allow").
- **Log tail.** The last `logTailLines` lines of the newest pod's `job` container are read through a bounded ring buffer (at most 4 MiB are read; more fails the read, which is then logged and leaves the variable unset), and the last `logTailChars` characters are kept.
- **The lists and maps of a call are Java values of the engine's process variables**; the worker fetches the task's local variables by the names of the parameters only, with custom object deserialization for those, and type-checks every value before it uses it. The names of all other local variables of the task are read with a variable query that deserializes nothing, to refuse misspelled parameters and ignore the engine's multi-instance variables. Deserialization of an object variable is the engine's, so the engine's deserialization type validation applies to the values of the parameters.
- **A worker outage does not flood the log.** While fetching tasks fails (the engine's database is down) the worker waits longer after every failed attempt, up to one minute, logs the first failure with its stack trace, reports it again as a single line at most once per minute and logs when it works again; the same holds for the housekeeping loop and for evaluating a Job whose cluster call fails.
- **A retried step that adopts a Job keeps the Job as it was created.** If the call now asks for another image or deadline, a warning says so; the wait is bounded by the deadline the Job really has.
- **Internal Operaton API.** The plugin extends `AbstractProcessEnginePlugin` and the long-text helper reads the engine's variable serializers through `ProcessEngineConfigurationImpl` (the same two uses as every connector; `CODE-6`, `CFG-9`). Nothing else from `org.operaton.bpm.engine.impl` is used.
- **Fabric8 7.9 with the JDK HTTP client**, so the host's engine gets no OkHttp and Kotlin runtime. Fabric8 8.0 is not used: it needs `jackson-annotations` 2.22, which Operaton 2.0 and 2.1 do not bring (they use 2.21), so it fails with a `NoClassDefFoundError` on those minors; 7.9 builds on Jackson 2.21 and runs on all three.
- **Starter.** `KubernetesJobConnectorAutoConfiguration` registers the plugin bean; `KubernetesJobConnectorProperties` extends the plugin's own configuration class, so the property names are the setters' names.
- **Ported code.** Only `LongText` is ported (from CIB seven via the sibling connectors); see `NOTICE` and `origin.yml`.

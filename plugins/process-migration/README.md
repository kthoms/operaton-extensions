# Process Migration Plugin

Plans, validates and runs process instance migrations between process definition versions, with variable conversion and a dry-run report.

It wraps the engine's built-in process instance migration in a small DSL: a plan names the source and the target definition and lists steps (the engine migration, then renames, type conversions, new and deleted variables). The migrator runs the plan for every active instance of the source, each instance in one transaction, and returns a report. A dry run executes the same steps, writes them to the database and rolls them back, so you see which instances would migrate and which would fail before anything changes.

## When to use

Use it when a new version of a process is deployed while instances of the old version are still running, and the move is not just "map equal activities": variables were renamed, changed type or are new, and you want to see the outcome per instance before you commit to it.

- Choose it over a bare `runtimeService.newMigration(...)` when variables have to change with the model, when instances must move all-or-nothing (the engine migration and the variable changes in one transaction), or when you want a dry-run report for a change review.
- Choose it over Cockpit's migration wizard when the migration is repeatable code in your repository, reviewed and tested like the model change itself.
- Do not use it for very large instance counts as a one-shot: it runs sequentially in the calling thread, one transaction per instance. For bulk work use the engine's batch migration (`executeAsync`) and keep variable changes out of it, or build the loop on the custom-batch plugin.
- It migrates active instances. Suspended instances are not touched and are listed in the report as `SKIPPED`; activate them and run the migration again.
- It is a library, not an engine plugin: there is nothing to register.

## Installation

Plain engine or any other embedding (also Spring Boot, nothing to configure):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.process-migration</groupId>
  <artifactId>process-migration-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

Operaton (`operaton-engine`) and SLF4J are `provided`: the host application brings them. Shared engine or distribution: put the jar into the shared `lib/` folder, together with the jar of your migration code.

## Usage

```java
MigrationPlan plan = MigrationPlan.builder()
    .from(ProcessDefinitionSpec.ofVersionTag("order-process", "1"))   // or ofVersion(key, 1), a DeploymentSpec, ...
    .to(ProcessDefinitionSpec.latest("order-process"))
    .step(ModelStep.mapEqualActivities())                              // the engine's migration; exactly one per plan
    .step(VariableStep.renameAndConvert("amount", "totalAmount",
        v -> Variables.doubleValue(Double.valueOf(v.getValue().toString()))))
    .step(VariableStep.constant("currency", Variables.stringValue("EUR")))
    .step(VariableDeleteStep.delete("legacyFlag"))
    .build();

Migrator migrator = new Migrator(processEngine);

MigrationReport dryRun = migrator.dryRun(plan);          // rolled back, see "Dry run, report and failures"
System.out.println(dryRun.toText());
if (!dryRun.hasFailures()) {
    MigrationReport report = migrator.migrate(plan);     // commits, one transaction per instance
}
```

### Selecting definitions

`ProcessDefinitionSpec` selects exactly one definition; the migrator fails when it matches none or several. Criteria: key (required), `versionTag`, version number, `latest`, `tenantId`, and a `DeploymentSpec` (deployment id, name, source, tenant, deployed after / before).

### Steps

Steps run in the order of the plan. First every step's `prepare` runs (variable steps read their source value, still in the old model), then every step's `perform`. A plan needs exactly one `ModelStep`; variable steps may stand before or after it. Because all reads happen before any step performs, a step does not see what an earlier step wrote: to rename a variable and convert it, use one `renameAndConvert` step, not a `rename` followed by a `convert` of the new name.

| Step | What it does |
|---|---|
| `ModelStep.mapEqualActivities()` | Engine migration, mapping activities with the same id. `ModelStep.using(b -> b.mapActivities("old", "new"))` adds or replaces instructions; `new ModelStep(factory)` builds the engine plan yourself. |
| `VariableStep.rename(from, to)` | Renames a process variable. |
| `VariableStep.convert(name, conversion)` | Changes type or value in place; a `Conversion` maps a `TypedValue` to a `TypedValue` (never `null`). |
| `VariableStep.renameAndConvert(from, to, conversion)` | Both. |
| `VariableStep.constant(name, value)` | Creates a variable with a constant value. |
| `VariableStep.builder()` | Free combination of a `ReadStrategy` and a `WriteStrategy` (`ReadProcessVariable`, `ReadTaskVariable(taskDefinitionKey)`, `ReadConstantValue`, `WriteProcessVariable`, `WriteTaskVariable(taskDefinitionKey)`). |
| `VariableDeleteStep.delete(name)` | Deletes a process variable (`builder()` with a `DeleteStrategy` for task variables). |
| your own `Step` | Implement `perform` (and `prepare`, `validate`); keep per-instance state in the `StepExecutionContext`, never in the step. |

A variable step whose source variable does not exist skips and says so in the report (`variable 'x' not present, skipped`); a mistyped name is therefore not a failure. `VariableStep.builder().sourceVariableName("x").required().build()` fails the instance instead.

Object variables are read serialized, not deserialized, so a variable whose class the migrating node does not have still moves; a `Conversion` receives the serialized `ObjectValue` and deserializes explicitly when it needs the object.

Task variable strategies address the task by its definition key at the time the step performs. A read finds no open task: the step is skipped and reported (a write to a missing task fails the instance). Several open tasks with that key (multi-instance) fail the instance. The task is looked up when the step performs, in the model the instance is in at that moment. If the `ModelStep` changes the key of the task, the removal of a renamed task variable (it looks for the old key) finds no task and the old variable stays on it: put such a step before the `ModelStep`, where it still finds the task under its old key.

### Dry run, report and failures

`dryRun` resolves both definitions, validates the plan (the engine builds and validates its migration plan, a custom `Step` may override `validate`; an invalid plan is a `planErrors` entry), then runs all steps for every active instance inside a transaction that is rolled back afterwards. The engine's own per-instance checks (an instance waiting in an activity that has no mapping) and your conversions therefore run for real. It never throws for a bad instance or plan: read `MigrationReport.hasFailures()`, `planErrors()` and `instances()`.

**What a dry run does not undo.** The rollback undoes what happens in the database. It does not undo calls to other systems that happen inside the migration: execution listeners and input/output mappings of the activities the migration starts (for instance when the instance moves into a new sub process), and a history event handler that publishes to Kafka or another system while the command runs. A dry run fires these like a real run. Mitigations: `MigrationPlan.builder().skipCustomListeners()` and `.skipIoMappings()` pass the engine's options of the same name to the migration, so neither the dry run nor the real run calls them (the plan is the same for both, which keeps the dry run honest); run the dry run against a copy of the data when a history handler publishes externally and cannot be switched off for the run.

Every instance is read and processed in the order of its id, `Migrator.pageSize(n)` instances (default 500) at a time. Suspended instances of the source definition are not migrated; each is a report entry with the status `SKIPPED` and the reason, and `hasFailures()` does not count it.

`migrate` does the same and commits, one transaction per instance: all steps of an instance or none. By default the first failing instance throws a `MigrationFailedException` (its `getReport()` lists the instances done so far and the failing one as `FAILED`; the failing instance is unchanged); `new Migrator(engine).continueOnError()` migrates the rest and returns the failures in the report, each also logged at error level. `MigrationPlan.builder().build()` throws an `IllegalArgumentException` for a plan that does not have exactly one `ModelStep`. `dryRun` and `migrate` throw a `ProcessMigrationException` for a definition spec that matches none or several definitions and for source and target being the same definition; `migrate` also throws it for an invalid plan (a `dryRun` reports that in `planErrors`) before any instance is touched.

Every instance runs in a transaction of its own (a requires-new command), also when you call the migrator from inside a transaction (a delegate, a `@Transactional` bean): a failing instance or a dry run does not mark your transaction rollback-only, and instances that were migrated stay migrated when your transaction rolls back afterwards.

The report names variables and their types, never values. A failed instance's `reason` carries the message of the exception that was thrown, and the exception of your own `Conversion` (for example `NumberFormatException: For input string: "twelve"`) can contain the value it choked on; keep that in mind when you log or forward the report.

The engine checks authorization for every command: with authorization enabled, run the migrator as an authenticated user who may migrate and read the instances (otherwise each instance fails). Run it while no other node starts or changes instances of the source definition: a concurrent change is an optimistic locking failure for that instance and shows up as `FAILED`. Suspending the source definition to freeze it makes its instances suspended, and suspended instances are skipped, so activate them for the run.

## Configuration

There are no properties: the behaviour is set in code.

| Setting | Default | Meaning |
|---|---|---|
| `Migrator.continueOnError()` | off (abort at the first failing instance) | Keep migrating after a failing instance; failures are in the report. |
| `Migrator.pageSize(n)` | 500 | How many instances are read at once. |
| `MigrationPlan.builder().skipCustomListeners()` | off | The engine migration skips execution listeners, in the dry run and the real run. |
| `MigrationPlan.builder().skipIoMappings()` | off | The engine migration skips input/output mappings, in the dry run and the real run. |
| `VariableStep.builder().required()` | off (a missing source variable is skipped and reported) | Fail the instance when the source variable does not exist. |

A `Migrator` holds these settings and is not thread-safe: configure it, then use it from one thread.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | `Migrator.commandExecutor()` gets the engine's command executor (`getCommandExecutorTxRequiresNew()`). This is not a lifecycle hook. | None found: `ProcessEngineConfiguration` (public) exposes no command executor. `ProcessEngineContext.withNewProcessEngineContext` (public) gives the work a separate entity cache but does not choose the transaction, which the migrator needs. | yes |
| `org.operaton.bpm.engine.impl.interceptor.CommandExecutor` | Runs each instance read and each instance migration in a transaction of its own, so a failing instance or a dry run does not mark the caller's transaction rollback-only. | None found: the command executor has no public accessor (checked `ProcessEngineConfiguration` and `ManagementService`). | no (grandfathered) |

## Example

[`example/`](example/): an order process whose version 2 renames and retypes the order amount; a release-night service deploys both versions, dry-runs the migration and moves the running orders. Run it from the extension's root with `cd plugins/process-migration`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip` and `./mvnw -pl example spring-boot:run`; `./mvnw verify` runs the Testcontainers tests.

## Development

```bash
cd plugins/process-migration   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl process-migration-plugin -am verify -Doperaton.version=2.0.0   # another minor
```

The tests run a real embedded engine (H2) with two deployed versions of a process and assert the migrated instances, their wait states and variables, the dry run and the rollbacks. The example's integration tests use PostgreSQL via Testcontainers.

### Sources and attribution

The plan, step and strategy model, the definition finder and the migrator are ported from [camunda-community-hub/camunda-7-migration](https://github.com/camunda-community-hub/camunda-7-migration) (Apache-2.0, commit `ff21fbc`), adapted from `org.camunda` to `org.operaton` and reworked. Each ported file carries a `Ported from` line and its changes in the header; [`NOTICE`](NOTICE) lists the files, [`origin.yml`](origin.yml) records the upstream state. The dry-run report, the exceptions and the plan validation are written for this repository.

### Best-guess decisions

- **Library, not an engine plugin.** The migration is called from code; there is no engine hook to register, so no `ProcessEnginePlugin` and no Spring Boot starter.
- **One transaction per instance** instead of the upstream's call-by-call service use: the engine migration and the variable steps of an instance commit together or not at all. The steps run inside one requires-new engine command (`ProcessEngineConfigurationImpl#getCommandExecutorTxRequiresNew()` and `CommandExecutor.execute`, internal engine API, the same one the custom-batch plugin uses), so the services they call join that transaction and the caller's transaction is not involved.
- **Dry run by rollback.** Rolling back a real execution reports exactly what the engine and your conversions would do, instead of re-implementing the engine's validation. The engine has no rollback without an exception, so the rollback is an exception, and the engine logs an exception that closes a command context at error level (`ENGINE-16004 Exception while closing command context`, logger `org.operaton.bpm.engine.context`, `ContextLogger.errorException`) except for a few types it logs at debug level. The dry-run rollback is such a type (it extends the engine's `BadUserRequestException`), so a dry run writes no error line per instance. A real failing instance whose exception is another type (your conversion throws, a step fails) is logged at error level by the engine under that logger and name, besides the migrator's own error line; filter or route the logger `org.operaton.bpm.engine.context` if that is noise for your log alerting.
- **Fail loudly.** Upstream silently dropped a task variable when the task did not exist, ignored the deployment id, and returned nothing; now a missing target task fails the instance, ambiguous specs fail, a plan without exactly one `ModelStep` is rejected, and `migrate` returns a report.
- **Per-instance state in the context.** Upstream stored the value read in `prepare` in the shared step object; the step is now stateless so one plan can be reused and is safe to run again.
- **Active instances only** are migrated, like upstream; suspended ones are reported as `SKIPPED`. The first-class failure policy is abort, `continueOnError()` opts out.
- **Sequential.** One instance after another in the calling thread; no batching or parallelism.

### Known limitations

Each has a mitigation.

- **Suspended instances are not migrated.** They are listed as `SKIPPED` in the report. Activate them (`runtimeService.activateProcessInstanceById`) and run the migration again; the same plan is safe to repeat, it only selects instances still in the source definition.
- **Task variable strategies address one open task per definition key.** Several open tasks fail the instance (a read of an absent task is skipped, a write fails). For multi-instance tasks move the variable on the process instance (a `ReadProcessVariable`/`WriteProcessVariable` step) or write a custom `Step` for the iteration you need.
- **Only variables of the process instance scope and of one task** are addressed; variables local to a sub process or multi-instance execution are not. A custom `Step` can reach them through `context.getProcessEngine()`.
- **The paging works on the instances that stay in the source definition**; an instance that leaves it during the run (migrated by another node, completed) can make the run skip a neighbour. Run the migration while no other node changes instances of the source definition, and run it again: the second run migrates what is left.
- **A dry run fires listeners, input/output mappings and external history handlers**, see "Dry run, report and failures": skip the first two in the plan, or dry-run on a copy of the data.
- **A rename step does not see an earlier step's result** (all reads happen first): use `renameAndConvert`.

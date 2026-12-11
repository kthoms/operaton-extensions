# Process Migration Plugin — example

Version 2 of the order process adds a shipment step and stores the order amount as a number under a new name; on release night three orders are still waiting for approval in version 1, and the migration plan moves them to version 2, converting their variables, after a dry run has shown what will happen.

## What it shows

- A `MigrationPlan` (`OrderMigration`): the engine migration with equal activities, a rename plus type conversion (`amount` string to `totalAmount` double), a new constant variable and a deleted legacy variable.
- A dry run (`Migrator.dryRun`) whose report lists, per order, what would happen, with nothing changed.
- The real run (`Migrator.migrate`), one transaction per order, and the error path: an order with an amount that cannot be converted fails in the dry run, so `ReleaseNight` does not migrate; called directly, `migrate` stops at that order with a `MigrationFailedException`, and the order stays in version 1 until the data is fixed.

## Process model

Version 1 (`src/main/resources/bpmn/v1/order-process.bpmn`):

![Order process, version 1](src/main/resources/bpmn/v1/order-process.png)

Version 2 (`src/main/resources/bpmn/v2/order-process.bpmn`), with the new task Prepare shipment:

![Order process, version 2](src/main/resources/bpmn/v2/order-process.png)

Both have the process id `order-process` and a version tag (`1`, `2`); the plan selects the source by version tag and the target as the latest version. The activity `approve-order` exists in both, which is what `mapEqualActivities` maps.

## Prerequisites

JDK 21, Docker (Compose).

## Run it

```bash
cd plugins/process-migration                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait        # PostgreSQL :5432 (operaton / operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit: http://localhost:8080 (demo / demo)
```

On startup `ReleaseNight` deploys version 1, starts the orders of alice, bob and carol, deploys version 2, logs the dry-run report and migrates. Set `example.auto-run=false` to skip this and call `OrderProcessReleases` and `OrderMigration` yourself; set `example.bad-order=true` to add the order of erin with the amount `twelve` before version 2 is deployed (the error path below). Run it against a fresh database: a second start deploys two more versions and the version-tag selection of the plan then matches several definitions and fails, as designed.

## Walkthrough

Happy path: the log shows the dry run (`WOULD_MIGRATE` per order, with lines such as `variable 'amount' (string) -> 'totalAmount' (double)`) and then the migration (`MIGRATED`). In Cockpit the three orders now run on version 2, still waiting in Approve order; completing the task moves them to Prepare shipment, a task that does not exist in version 1.

Error path: start with `--example.bad-order=true` (`./mvnw -pl example spring-boot:run -Dspring-boot.run.arguments=--example.bad-order=true` from the extension's root), on a fresh database. `ReleaseNight` logs the dry run, which reports the order of erin as `FAILED` (`NumberFormatException`) and the three others as `WOULD_MIGRATE`; because the dry run has a failure, `ReleaseNight` does not call `migrate` and the application stops with an `IllegalStateException` that carries the report. All orders stay in version 1 with their original variables. The continuation is in `ExampleApplicationIT` (`anOrderThatCannotBeConvertedIsReportedAndStopsTheMigrationUntilItIsFixed`, which starts with `example.auto-run=false`): `migrate` called directly throws a `MigrationFailedException` for the order of erin, which is unchanged; after the variable `amount` is set to `12`, the same `migrate` moves every order.

## How it works

- `OrderProcessReleases`: deploys `bpmn/v1` and `bpmn/v2` and starts orders (the stand-in for a release pipeline).
- `OrderMigration.plan()`: the plan; `dryRun()` and `migrate()` call the `Migrator`.
- `ReleaseNight`: the sequence above at startup; it refuses to migrate when the dry run has failures.
- `application.yaml`: `auto-deployment-enabled: false`, because the example deploys the versions itself.

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # Testcontainers integration tests (PostgreSQL), Docker required
```

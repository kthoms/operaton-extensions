# Feature flags plugin — example

A shop prices orders with a new pricing model, rolled out to customers in Germany first: the gateway "New pricing enabled?" follows the OpenFeature flag `new-pricing`, which the flag provider targets by the order's `country`.

## What it shows

- The starter configured only through `application.yaml`: enabled, the domain `shop`, and the process variable `country` as evaluation context.
- A `FeatureProvider` bean (`FlagsConfiguration`): the in-memory provider stands in for a real flag service.
- A gateway condition `${flag('new-pricing', false)}` with the safe default `false`.

## Process model

![Order pricing](src/main/resources/bpmn/order-pricing.png)

`src/main/resources/bpmn/order-pricing.bpmn`: Order received, the gateway New pricing enabled? (flow "flag on" with the condition, default flow "flag off"), the user tasks Price order with new pricing (alice) and Price order with legacy pricing (bob), and the end event Order priced.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd plugins/feature-flags
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL :5432 (operaton / operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; task users: alice / alice, bob / bob)
```

All credentials are throwaway values for this example, for local use only: PostgreSQL `operaton/operaton`, the admin `demo/demo` and the task users `alice/alice` and `bob/bob` that `DemoUsers` creates at startup.

## Walkthrough

Happy path: start `order-pricing` with the variable `country` = `DE` (and any business key): the instance waits in "Price order with new pricing", assigned to alice. Start it with `country` = `US`: it waits in "Price order with legacy pricing", assigned to bob.
Fallback path: start it without `country`: the provider's rule sees no country, the flag is off and the legacy task is created (the integration test finishes that instance). The same happens, with a `WARN` in the log, if the flag service fails or the flag does not exist: the default `false` of the expression decides (proven by the plugin's own tests with a failing provider; the example's in-memory provider cannot fail).
Error path: a `country` value the plugin cannot pass to the provider (a transient variable holding an arbitrary Java object) fails the start with a `ProcessEngineException` that names `process variable 'country'`; the command rolls back and no instance exists.

## How it works

| Where | What |
|---|---|
| `order-pricing.bpmn`, flow `newFlow` | `${flag('new-pricing', false)}` |
| `application.yaml` | `operaton.extensions.plugin.feature-flags.*`: enabled, domain, `context-variables: country` |
| `FlagsConfiguration` | the `FeatureProvider` bean with the rule "country is DE" |
| `DemoUsers` | creates alice and bob (the assignees) at startup, if missing |
| `ExampleApplicationIT` | the happy, fallback and error scenarios above against PostgreSQL |

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # Testcontainers (PostgreSQL); on Colima export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

# DMN from Excel - example

The sales team keeps the customer discount table in an Excel workbook; the order pricing process deploys it with the application and a business rule task evaluates it for every order.

## What it shows

- A workbook (`discount.dmn.xlsx`) deployed like a `.dmn` file through the starter (`dmn-xlsx-plugin-spring-boot-starter`), configured in `application.yaml`.
- A business rule task evaluating the converted decision, and a gateway for the case where no rule matches.
- A workbook that cannot be converted is rejected and nothing is deployed.

## Process model

![Order pricing](src/main/resources/bpmn/order-pricing.png)

`src/main/resources/bpmn/order-pricing.bpmn`: Order received, Determine discount (business rule task, decision `discount`, result variable `discount`), gateway Discount rule found? (the variable `discount` is set: yes), end events Order priced with discount / Order priced at list price. Open it in bpmn.io or Cockpit. The decision table is `src/main/resources/dmn/discount.dmn.xlsx` (sheet `discount`: `tier`, `amount`, `discount`).

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd plugins/dmn-xlsx                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait        # PostgreSQL :5432 (operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Happy path: start `order-pricing` with `tier=gold` and `amount=2500` (Cockpit or REST); the instance ends in "Order priced with discount" and the variable `discount` is `0.15`. In Cockpit, the Decisions view shows the table generated from the workbook (resource `discount.dmn`).
Change the table: edit `discount.dmn.xlsx` (for example `gold`, `>=1000` to `0.2`), restart the application: the changed table is deployed as a new decision definition version.
Error path: start it with `tier=bronze`: no rule matches, `discount` is null and the instance ends in "Order priced at list price". Deploying a file that is not a workbook as `x.dmn.xlsx` fails with `DMN from Excel: cannot convert 'x.dmn.xlsx'`.

## How it works

| Where | What |
|---|---|
| `dmn/discount.dmn.xlsx` | one sheet, header row, one rule per row; `>=1000` is a FEEL unary test, `gold` becomes the string `"gold"` |
| `application.yaml` | `operaton.bpm.deployment-resource-pattern` adds `*.dmn.xlsx` to the auto-deployment; `operaton.extensions.plugin.dmn-xlsx.*` configures the plugin |
| `order-pricing.bpmn`, `determineDiscount` | `operaton:decisionRef="discount"`, `mapDecisionResult="singleEntry"` |

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify               # Testcontainers (PostgreSQL); on Colima export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

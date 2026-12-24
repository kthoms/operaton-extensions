# Bridge for Camunda 7 extensions — example

A shop confirms every order by mail: an order process on Operaton sends its confirmation with the released Camunda 7 mail
extension, running unchanged through the bridge in a Spring Boot application.

## What it shows

* The Camunda 7 mail extension (`camunda-bpm-mail-core` with its Spring Boot starter) added **without the Camunda
  engine** (the `<exclusions>` in [`pom.xml`](pom.xml)), beside the bridge starter, the bridge's connect module and
  Operaton's starter.
* The mail extension configured by its own properties (`camunda.bpm.plugin.mail.*` in
  [`application.yaml`](src/main/resources/application.yaml)), its `mail-send` connector used in an Operaton model.
* The tests send the order and check the mail at the mail server (Mailpit, a real container).

## Process model

![Order process](src/main/resources/bpmn/order-process.png)

[`order-process.bpmn`](src/main/resources/bpmn/order-process.bpmn) (open it in Cockpit or bpmn.io): Order placed, Send
confirmation mail (the connector `mail-send`: recipient `${customerEmail}`, subject `Order ${orderId}`), Order confirmed.

## Prerequisites

JDK 21, Docker (PostgreSQL 17 for the engine, Mailpit as the mail server; throwaway credentials `operaton`/`operaton`).

## Run it

```bash
cd plugins/camunda-bridge                             # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, Mailpit: SMTP on 1025, web UI on 8025
(cd ../.. && ./mvnw -B -ntp -pl tools/bridge-generator -am install)   # once: the shared generator, needed by the build
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit
uses the demo user and any REST API is unauthenticated. See `docs/conventions/examples.md`.

## Walkthrough

Place an order:

```bash
curl -X POST 'http://localhost:8080/orders/42?customerEmail=ada@example.org'
```

The response is the id of the process instance, which has already ended. Open <http://localhost:8025>: one mail,
subject `Order 42`, to `ada@example.org`.

Error path: stop the mail server (`docker compose -f example/compose.yaml stop mailpit`) and repeat the call with another
order id. The `mail-send` connector fails with the mail extension's own `MailConnectorException` ("Failed to send mail:
Couldn't connect to host ..."), the request fails with HTTP 500, and the start is rolled back: no process instance,
running or historic, and no incident.

## How it works

* Dependencies and exclusions: [`pom.xml`](pom.xml). The bridge's connect module registers the mail extension's
  connectors in Operaton's connector registry; the mail starter's auto-configuration builds the mail service from the
  `camunda.bpm.plugin.mail.*` properties.
* The process: [`order-process.bpmn`](src/main/resources/bpmn/order-process.bpmn), started by
  [`OrderController`](src/main/java/io/github/kthoms/operaton/plugin/camundabridge/example/OrderController.java).

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests (Failsafe)
./mvnw -B verify          # Testcontainers (PostgreSQL, Mailpit), Docker required
```

`./mvnw verify` runs the ITs of the example with Failsafe:

* `ExampleApplicationIT` starts the application on a random port against PostgreSQL and Mailpit containers, places order
  42 with a `POST`, and asserts the ended process instance (end event `order-confirmed`, variables `orderId` and
  `customerEmail`) and exactly one mail (subject `Order 42`, to `ada@example.org`) in Mailpit.
* `MailServerDownIT` is the error path: with no mail server the request returns HTTP 500 and nothing of the order
  remains (no process instance, no incident).

The mail extension keeps its configuration in static singletons, so each IT class runs in its own JVM (Failsafe
`reuseForks=false` in [`pom.xml`](pom.xml)).

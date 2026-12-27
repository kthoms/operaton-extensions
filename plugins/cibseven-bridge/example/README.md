# Bridge for CIB seven extensions — example

A shop confirms every order by mail: an order process on Operaton sends its confirmation with the released CIB seven mail
extension and a subscriber of the released CIB seven reactor extension counts the finished orders, both running unchanged
through the bridge in one Spring Boot application.

## What it shows

* Two CIB seven extensions (`cibseven-mail-core` with its Spring Boot starter, `cibseven-reactor-core` with its Spring Boot
  starter) added **without the CIB seven engine** (the `<exclusions>` in [`pom.xml`](pom.xml)), beside the bridge starter
  and Operaton's starter.
* The mail extension configured by its own properties (`camunda.bpm.plugin.mail.*` in
  [`application.yaml`](src/main/resources/application.yaml)), its `mail-send` connector used in an Operaton model.
* A subscriber written against the CIB seven API (`org.cibseven.bpm.engine.delegate.ExecutionListener`, the reactor's event bus).
* The test sends the order and checks the mail at the mail server (Mailpit, a real container) and the subscriber's count.

## Process model

![Order process](src/main/resources/bpmn/order-process.png)

[`order-process.bpmn`](src/main/resources/bpmn/order-process.bpmn) (open it in Cockpit or bpmn.io): Order placed, Send
confirmation mail (the connector `mail-send`: recipient `${customerEmail}`, subject `Order ${orderId}`), Order confirmed.

## Prerequisites

JDK 21, Docker (PostgreSQL 17 for the engine, Mailpit as the mail server; throwaway credentials `operaton`/`operaton`).

## Run it

```bash
cd plugins/cibseven-bridge                            # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, Mailpit: SMTP on 1025, web UI on 8025
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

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

* Dependencies and exclusions: [`pom.xml`](pom.xml). The bridge starter runs the CIB seven plugin beans the two
  extensions define (the reactor's `ReactorProcessEnginePlugin`); the bridge's connect module registers the mail
  extension's connectors in Operaton.
* The process: [`order-process.bpmn`](src/main/resources/bpmn/order-process.bpmn), started by
  [`OrderController`](src/main/java/io/github/kthoms/operaton/plugin/cibsevenbridge/example/OrderController.java).
* The subscriber: [`ProcessEndCounter`](src/main/java/io/github/kthoms/operaton/plugin/cibsevenbridge/example/ProcessEndCounter.java)
  registers a CIB seven `ExecutionListener` for the `end` event of the order process's end event on the reactor's event bus.
  The reactor publishes the events of activities, not of the process itself.

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests (Failsafe)
./mvnw -B verify          # Testcontainers (PostgreSQL, Mailpit), Docker required
```

`./mvnw verify` runs the ITs of the example with Failsafe:

* `OrderProcessIT` starts the application on a random port against PostgreSQL and Mailpit containers, places order 42
  with a `POST`, and asserts the ended process instance (end event `order-confirmed`, variables `orderId` and
  `customerEmail`), exactly one mail (subject `Order 42`, to `ada@example.org`) in Mailpit and exactly one end event
  seen by the subscriber.
* `MailServerDownIT` is the error path: with no mail server the request returns HTTP 500 and nothing of the order
  remains (no process instance, no incident).

The mail extension keeps its configuration in static singletons, so each IT class runs in its own JVM (Failsafe
`reuseForks=false` in [`pom.xml`](pom.xml)).

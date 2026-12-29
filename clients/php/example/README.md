# PHP External Task Client — example

An order-fulfilment worker: a process model sends every incoming order to the external task topic `reserve-stock`; the PHP worker reserves the stock in a (simulated) warehouse, completes the task, or throws a BPMN error that the model routes to a "backordered" end event.

## What it shows

- subscribing with a variable list and a process definition filter;
- an invokable handler class returning variables (complete), throwing `BpmnError` and `TaskFailure`;
- typed variables (a JSON `order` in, an `Integer` and a `Date` out);
- graceful shutdown on Ctrl-C and SIGTERM.

## Process model

![order-fulfilment process](order-fulfilment.png)

`order-fulfilment.bpmn`: start event "Order received" -> external task "Reserve stock" (topic `reserve-stock`) -> end event "Order confirmed"; an error boundary event (`OUT_OF_STOCK`) on the task leads to the end event "Order backordered". Open it in Cockpit (Deployments) or bpmn.io.

## Prerequisites

PHP 8.2+ with `ext-curl`, `ext-mbstring` and `ext-pcntl`, Composer, Docker.

## Run it

```bash
docker compose up -d --wait        # Operaton 2.2.3 on http://localhost:8080 (demo / demo)
composer install                   # links the client from the parent folder
php deploy_and_start.php           # deploys the BPMN, starts ORD-1001, ORD-1002 and ORD-1003
php worker.php                     # processes all three, Ctrl-C to stop
```

Cockpit: http://localhost:8080/operaton/app/cockpit (demo / demo). Set `OPERATON_URL` for another engine, `OPERATON_USER` / `OPERATON_PASSWORD` or `OPERATON_TOKEN` if the REST API is protected.

## Walkthrough

- ORD-1001 (2 keyboards, 1 monitor): reserved; the process ends in "Order confirmed" with `reservationId=RSV-ORD-1001` and `reservedUnits=3`.
- ORD-1002 (3 webcams, none on hand): `BpmnError("OUT_OF_STOCK")`; the process ends in "Order backordered" with `missingSku=WEBCAM-HD`, `missingUnits=3`.
- ORD-1003 (unknown product `TYPEWRITER-X`): `TaskFailure` with `retries: 0`; the engine opens an incident you can see in Cockpit.
- Stop the worker mid-way and restart it: unfinished tasks are fetched again once their lock expires.

## How it works

`src/StockReservation.php` is the handler (the returned array completes the task, a thrown `BpmnError` becomes `handleBpmnError`, a `TaskFailure` becomes `handleFailure`) and builds the subscribed client; `worker.php` configures the connection and runs it. `deploy_and_start.php` talks to the REST API with plain cURL.

## Tests

`tests/Integration/ExampleTest.php` in the parent project deploys this model and runs the worker against a real engine (`composer test:integration`, `OPERATON_URL`); `tests/Unit/ExampleHandlerTest.php` covers the handler.

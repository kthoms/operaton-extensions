# Template Engines - example

A shop confirms an order: Mustache renders the plain-text confirmation, Thymeleaf the HTML mail body for the sales team to review, and Velocity the packing slip for the warehouse.

## What it shows

- A script task with `scriptFormat="mustache"` and a template from the class path (`classpath://mail/confirmation.mustache`), result in the process variable `confirmationText`.
- An input mapping with `scriptFormat="thymeleaf-html"` rendering `mail/confirmation.html` when the user task starts, and an output mapping with an inline `velocity` template rendering the packing slip when it completes.
- Errors are loud: completing the task without the variable `shippingCountry` fails the Velocity template, the task stays open, and it completes once the variable is set.

## Process model

![Order confirmation](src/main/resources/bpmn/order-confirmation.png)

`src/main/resources/bpmn/order-confirmation.bpmn`: Order received, Render confirmation text (script task, Mustache), Review confirmation (user task with the Thymeleaf input mapping and the Velocity output mapping), Confirmation ready.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd plugins/template-engines
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL :5432 (operaton / operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

At boot the example starts one order (business key `demo-order-4711`, customer "Anne O'Brien & Sons"). Open Cockpit, the running instance: the process variable `confirmationText` holds the text from Mustache; the task "Review confirmation" has the local variable `confirmationHtml` from Thymeleaf. Complete the task in Tasklist: the process variable `packingSlip` appears (from Velocity) and the instance ends. Set `example.start-demo-order=false` to start no demo order at boot, or `example.omit-shipping-country=true` for the error path below.

## Walkthrough

Happy path: `confirmationText` reads "Dear Anne O'Brien & Sons, ..." (triple braces keep the apostrophe and the ampersand as they are in a text mail), `confirmationHtml` carries them escaped (`O&#39;Brien &amp; Sons`), the packing slip lists "1 x Mechanical keyboard" and "2 x Wireless mouse" for Germany.
Error path: start the application with the demo order lacking its shipping country, `./mvnw -pl example spring-boot:run -Dspring-boot.run.arguments=--example.omit-shipping-country=true` (from the extension's root). The review task is created; completing it in Tasklist fails with the message `velocity template failed: MethodInvocationException; the cause has the library's message` (the message carries no variable value; the library's text `Variable $shippingCountry has not been set` is in the exception's cause) and the instance stays at the task. In Cockpit, open the instance, add the String variable `shippingCountry` on the Variables tab, and complete the task again: the packing slip is rendered.

## How it works

| Where | What |
|---|---|
| `order-confirmation.bpmn`, `renderText` | `scriptFormat="mustache"` with `operaton:resource="classpath://mail/confirmation.mustache"` |
| `order-confirmation.bpmn`, `reviewConfirmation` | input parameter `thymeleaf-html` from `classpath://mail/confirmation.html`; output parameter `velocity`, inline |
| `DemoOrderStarter` | the order variables as a shop front end hands them over, and the boot-time demo order |
| `OrderLine`, `DemoOrderStarter` | the order lines are a JavaBean list stored as a JSON process variable (Spin), not Java-serialized |
| `ExampleApplicationIT` | both scenarios against PostgreSQL, exact rendered output asserted |

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests, Docker required
./mvnw verify
```

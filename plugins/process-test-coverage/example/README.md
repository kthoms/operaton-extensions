# Process Test Coverage — example

An invoice approval process (small invoices are booked directly, large ones need approval or are
rejected) whose tests must together execute every element of the model, enforced by
`ProcessTestCoverageExtension`.

## What it shows

- the process `invoice-approval` ([`bpmn/invoice-approval.bpmn`](src/main/resources/bpmn/invoice-approval.bpmn)),
  16 elements: 8 flow nodes and 8 sequence flows;
- three tests, one per path, with `withMinimumCoverage(1.0)`: remove one and the build fails
  with the coverage that is left;
- the generated report, `target/process-test-coverage/<test class>/index.html` (BPMN with covered
  elements in green, selectable per test method) and `coverage.json`.

Per-method coverage of the three tests: 56%, 81%, 69%; together 100%.

## Process model

![Invoice approval](src/main/resources/bpmn/invoice-approval.png)

Invoice received, Check invoice, gateway "Approval needed?" (no: straight to Book invoice; yes: Approve invoice by the group `accounting`, then gateway "Approved?"), Book invoice and Invoice booked, or Invoice rejected.

## Run it

```bash
cd plugins/process-test-coverage                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); start "invoice-approval" with variable amount
```

## Test it

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # coverage tests (embedded H2) and an application IT (PostgreSQL via Testcontainers, Docker required)
open example/target/process-test-coverage/*InvoiceApprovalCoverageIT/index.html
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The report loads bpmn-js
from a CDN; offline it shows the element lists only.

## How it works

- `InvoiceApprovalCoverageIT`: the extension, the thresholds and the three path tests.
- `CheckInvoiceDelegate`, `BookInvoiceDelegate`: the service tasks.
- `InvoiceApprovalApplicationIT`: starts the Spring Boot application on PostgreSQL and runs a small
  invoice, to show that the model is deployable in the application too.

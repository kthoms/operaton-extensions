# Mockito Helpers — example

A loan approval process: a credit-bureau delegate scores the applicant, a call activity assesses the risk
in a separate process, and the risk class decides between approval, a manual review and a decline. Its
tests show how to test it in isolation with Mockito Helpers.

## What it shows

- the process `loan-approval` ([`bpmn/loan-approval.bpmn`](src/main/resources/bpmn/loan-approval.bpmn)):
  service task `Check credit score` with an error boundary event (applicant without credit record, goes to a
  manual check), call activity `Assess risk` calling `risk-assessment`, a risk gateway, a user task
  `Review application` with a task listener, and an execution listener that audits approvals;
- `LoanApprovalMockedIT`: six tests on an embedded engine where `autoMock` mocks every delegate and
  listener and `registerCallActivityMock` stands in for the called process, so every test dictates the
  surroundings (credit score, risk class, the bureau error) and verifies what the process called;
- `LoanApprovalApplicationIT`: the same process end to end in the Spring Boot application on PostgreSQL
  with the real delegates and the real called process, plus one test that registers a mock under the name of
  a Spring bean (`creditScoreDelegate`): the Spring expression manager of the engine resolves the mock
  registry ahead of the beans, so the mock shadows the bean on the test thread.

## Process model

![Loan approval](src/main/resources/bpmn/loan-approval.png)

`src/main/resources/bpmn/loan-approval.bpmn`: Loan requested, *Check credit score* (delegate `creditScoreDelegate`; the boundary error *Credit record missing* leads to the user task *Check credit manually* for group `clerks`), call activity *Assess risk*, gateway *Risk class?* (low: *Approve loan*; medium: user task *Review application*, then *Approved?*; high: Loan declined), end events Loan approved / Loan rejected / Loan declined.

![Risk assessment](src/main/resources/bpmn/risk-assessment.png)

`src/main/resources/bpmn/risk-assessment.bpmn`, the called process: Assessment requested, *Classify risk* (delegate `riskClassifierDelegate`), Risk classified. Open them in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker (Compose, and Testcontainers for the tests).

## Run it

```bash
cd plugins/mockito-helpers                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; or alice / alice, bob / bob)
# Start "loan-approval" with variables applicantId (alice, bob, carol; anyone else has no record) and amount (number)
```

Throwaway credentials of the PostgreSQL container: `operaton` / `operaton`, port 5432.

`DemoUsers` creates the users `alice` and `bob` (password = user id) and the group `clerks` with alice as its
member on startup; it keeps existing users on a restart. Log in as `alice` to work on the review and the
manual credit check in Tasklist.

## Walkthrough

- Happy path: `alice`, amount 20000: score 780, risk LOW, loan approved, audit entry written.
- Review: `bob` (score 640) is MEDIUM; the review task goes to `alice`, or to `bob` above 50000;
  `approved=true` completes the loan, `false` rejects it.
- Decline: `carol` (score 520) is HIGH and is declined at once.
- Error path: an applicant without credit record (`dave`) raises `CREDIT_RECORD_MISSING`; a clerk enters the
  `creditScore` in `Check credit manually` and the process continues with the risk assessment.

## How it works

- `CreditScoreDelegate`, `RiskClassifierDelegate`, `ApproveLoanDelegate`, `ReviewAssignmentListener` and
  `AuditListener` are the Spring beans the model references; `CreditBureau` and `AuditLog` are their
  collaborators.
- `LoanApprovalMockedIT` does not start Spring: it runs the model on an engine from `operaton.cfg.xml`
  (PostgreSQL in a Testcontainers container, `jdbc:tc:postgresql:17-alpine:///operaton`) and registers mocks under the same names the beans have.

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify   # both ITs; both start PostgreSQL with Testcontainers, so they need Docker
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

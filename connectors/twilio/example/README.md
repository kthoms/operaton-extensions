# Twilio connector — example

A payout confirmation: before a large payout is released, the finance approver is texted a one-time code, enters it (as a transient variable), and gets a text when the payout is released.

## What it shows

- `twilio-verify-start` and `twilio-verify-check` as connectors in a BPMN process, `twilio-send-message` through its delegate bean (`${sendMessageDelegate}`)
- the code travels as a transient variable (`otp`, read by the connector through `codeVariable`) and is therefore in no runtime variable, historic variable or variable update; the IT asserts that; a wrong code is a result (`approved = false`) that loops back to "Enter the code"
- an expired or already used code (HTTP 404) caught as the BPMN error `TWILIO_NOT_FOUND`, and exhausted attempts (HTTP 429, Twilio code 60202) caught as `TWILIO_60202`, both through `bpmnErrorOn` and error boundary events
- an incident when Twilio stays unavailable; the one-time code is not sent a second time by a retry inside the call

## Process model

![Payout confirmation](src/main/resources/bpmn/payout-confirmation.png)

`src/main/resources/bpmn/payout-confirmation.bpmn`: Large payout requested, Text one-time code to approver (async, connector `twilio-verify-start`), Enter the code (candidate group `finance`), Check the code (connector `twilio-verify-check`, synchronous so that the transient code is still there; error boundary events "Expired or already used", which sends a new code, and "Too many attempts"), Code correct? ("no" returns to Enter the code), Text release notice (async, `${sendMessageDelegate}`), Payout released. Open the file in bpmn.io or Cockpit to see it.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/twilio                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock as a fake Twilio on 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob owns the code task, alice/alice requests payouts)
```

Without further configuration the example talks to the WireMock stub: it accepts the verification and the message, approves the code `123456`, answers every other code with "pending", and records every request at `http://localhost:8089/__admin/requests`. To run against real Twilio, skip the `twilio` service and set `TWILIO_ACCOUNT_SID`, `TWILIO_API_KEY_SID`, `TWILIO_API_KEY_SECRET`, `TWILIO_BASE_URL=https://api.twilio.com/2010-04-01`, `TWILIO_VERIFY_BASE_URL=https://verify.twilio.com/v2`, `TWILIO_FROM` (a Twilio number) and `TWILIO_VERIFY_SERVICE_SID` (see `application.yaml`). Starting a payout needs a real approver phone number; the demo values are fake.

## Walkthrough

Start a confirmation from code, for example a REST controller or a test, with `PayoutService.request("P-100", "EUR 12,500.00", "+4915112345678")`.

1. Happy path: the approver receives the code, bob finds "Enter the code" in Tasklist; the code is submitted with `PayoutService.enterCode(taskId, code)` (or the REST API with a transient variable `otp`), because Tasklist's generic form cannot set transient variables. The process checks it, texts "Payout P-100 of EUR 12,500.00 was confirmed and released." and ends in "Payout released" (the delegate writes `noticeMessageSid`, `noticeStatus`, ...).
2. Wrong code: with the stub, any code other than `123456`. The check returns `approved = false`, the gateway sends the process back to "Enter the code"; no variable holds the wrong code.
3. Expired or already used code: Twilio answers 404; the process leaves "Check the code" through the "Expired or already used" boundary event, back to "Text one-time code to approver" (a new code is sent) and waits in "Enter the code" again; `problem` holds the error message (HTTP status and Twilio code, never the phone number). This is also what happens after a lost answer: the check runs inside the `enterCode` transaction, so if Twilio approved the code but the response never arrived (timeout, connection loss), the transaction rolls back, the task stays open, and entering the same code again meets 404 and restarts the verification with a new code. The window is the request timeout of the check (default 30 s, worst case 130 s with retries, inside an open database transaction and the caller's request).
4. Too many attempts: Twilio answers 429 with code 60202; "Too many attempts" leads to "Confirmation locked". This is not retried as throttling.
5. Outage: when Twilio answers 5xx, starting the verification fails, the job retries once after `R1/PT1S` and then shows an incident in Cockpit. A start is never repeated inside a call. A failing check (Twilio down) fails the `enterCode` call; the task stays open and the code can be entered again.

## How it works

- `payout-confirmation.bpmn`: connector and delegate configuration per task.
- `application.yaml`: the `finance` account (API key, endpoints for the stub, default sender and Verify service).
- `PayoutService`: starts the process.
- `DemoUsers`: seeds alice, bob and the group `finance`.
- `wiremock/mappings`: the stubbed Twilio used by `compose.yaml`.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and PayoutConfirmationIT: PostgreSQL via Testcontainers (Docker required) and WireMock as Twilio
```

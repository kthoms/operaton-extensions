# SMS connector — example

Acme Dental reminds patients of their appointments by SMS through Twilio: a reminder that reaches the phone ends the process, one that does not (or for which no status arrives within a day) asks the front desk to call the patient.

## What it shows

- Sending an SMS from a service task with the delegate bean `smsSendDelegate`, by an engine job that runs after the engine transaction committed.
- Waiting for Twilio's delivery status, verified by its `X-Twilio-Signature` and correlated as the BPMN message `SmsDeliveryStatus`.
- Branching on `smsDeliveryStatus`, with a timer as fallback.
- A message Twilio rejects fails its send job, which ends in a `failedJob` incident on the process instance instead of disappearing.

## Process model

![Appointment reminder](src/main/resources/bpmn/appointment-reminder.png)

`Send reminder SMS` sends the text to the patient's `mobile`. The event-based gateway `Await delivery` waits for `Delivery status received` (the message `SmsDeliveryStatus`) or `No status within 1 day` (timer `P1D`). `Delivered?` ends at `Reminder delivered` when `smsDeliveryStatus` is `DELIVERED`; otherwise, and after the timer, the user task `Call patient` goes to the group `frontdesk`.

## Prerequisites

JDK 21 and Docker.

## Run it

```bash
cd connectors/sms                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock playing Twilio on 8090
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
# the auth token verifies Twilio's X-Twilio-Signature on the callback and has no default (a published one would let
# anyone forge status callbacks); without it the application refuses to start. Generate one into example/.env
# (git-ignored) and load it; for real messages put your account's auth token there instead
(umask 077; printf 'export TWILIO_AUTH_TOKEN=%s\n' "$(openssl rand -hex 32)" > example/.env)
. example/.env
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; front desk: alice / alice, bob / bob)
```

The throwaway credentials are `operaton/operaton` (PostgreSQL), the Twilio account SID `AC00000000000000000000000000000000` and the auth token from `TWILIO_AUTH_TOKEN` (the WireMock stand-in does not check it: its mapping `wiremock/mappings/twilio-create-message.json` matches only the method and the URL). For real messages set `TWILIO_BASE_URL=https://api.twilio.com`, `TWILIO_ACCOUNT_SID`, your account's `TWILIO_AUTH_TOKEN`, `TWILIO_FROM` and `SMS_CALLBACK_URL` (a public URL that reaches this application's callback endpoint `/operaton-sms/callbacks/twilio`, for example through a tunnel). Let the tunnel or proxy forward only `POST /operaton-sms/callbacks/twilio`: a tunnel to the whole port also publishes Cockpit and Tasklist with the throwaway login `demo / demo`, and the processes it can start send real messages.

The application listens on `127.0.0.1` only (`server.address`): a tunnel client running on this machine reaches it as is. Only a tunnel or proxy on another host needs `SERVER_ADDRESS` set (for example `0.0.0.0`), and then the demo user and the REST API are open to that network, so set it only on a machine nobody else can reach.

## Walkthrough

Happy path: start the process `Appointment reminder` in Tasklist (or call `AppointmentReminders.remind`) with `patientName`, `mobile` (E.164, for example `+4915112345678`) and `appointmentTime`. After the transaction commits, the job executor sends the reminder to WireMock (see `http://localhost:8090/__admin/requests`); its form field `StatusCallback` carries the reference. Twilio would now post `sent` and then `delivered` to that URL; the first is acknowledged, the second ends the process at `Reminder delivered`.

Error paths: a status `undelivered` (or `failed`) creates the task `Call patient` for alice and bob, with `smsErrorCode` set. A message Twilio rejects (in the test: the invalid number `+15005550001`) is retried by the send job (`job-retry-time-cycle`, default five attempts a minute apart; the test uses one) and then leaves the process waiting at `Await delivery` with a `failedJob` incident that shows Twilio's error code. Handle it before the one-day timer fires: when the timer path ends the process, the failed send job and its incident go with it.

## How it works

- [`appointment-reminder.bpmn`](src/main/resources/bpmn/appointment-reminder.bpmn): `Send reminder SMS` uses `${smsSendDelegate}` with the input parameters `to` and `text`; the message `SmsDeliveryStatus` is the connector's default status message.
- [`application.yaml`](src/main/resources/application.yaml): the provider configuration `twilio` under `operaton.extensions.connector.sms.providers`, including `callback-url`, the public URL of the callback endpoint `/operaton-sms/callbacks/twilio` that the starter registers.
- [`AppointmentReminders`](src/main/java/io/github/kthoms/operaton/connector/sms/example/AppointmentReminders.java) starts the process with the appointment id as business key; [`DemoUsers`](src/main/java/io/github/kthoms/operaton/connector/sms/example/DemoUsers.java) creates the front desk.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and the example's Testcontainers PostgreSQL tests; Docker required
```

[`AppointmentReminderIT`](src/test/java/io/github/kthoms/operaton/connector/sms/example/AppointmentReminderIT.java) runs the delivered, the undelivered (with a forged callback refused first) and the rejected path end to end, playing Twilio's signed callbacks against the running application.

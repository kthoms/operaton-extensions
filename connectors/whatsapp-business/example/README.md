# WhatsApp Business connector — example

A dental practice asks patients on WhatsApp to confirm their appointment: a *Confirm* tap ends the process with a text confirmation, anything else (a *Cancel* tap, a free-text reply, no reply within a day) asks the front desk to call the patient.

## What it shows

- Sending a template message with body parameters and two quick-reply buttons from a service task with the connector `whatsapp-business-send`, and keeping the message id and the contact as process variables.
- Waiting for the customer's answer at a message event, correlated by the sender's number from Meta's signed webhook (`X-Hub-Signature-256`), with a timer as fallback.
- Sending a free-text confirmation inside the 24-hour window that the customer's reply opened.
- An error the Graph API reports (a recipient that is not allowed) fails the step with its error kind.

## Process model

![Appointment confirmation](src/main/resources/bpmn/appointment-confirmation.png)

`Ask for confirmation` sends the template `appointment_reminder` to the patient's `mobile`. The event-based gateway `Await answer` waits for `Reply received` (the message `whatsappReply`) or `No reply within 1 day` (timer `P1D`). `Confirmed?` (asynchronous before, so that the work after the reply runs in a job and not inside Meta's webhook request, see the extension's README) goes to `Send confirmation` and `Appointment confirmed` when the reply's payload is `confirm`; otherwise, and after the timer, the user task `Call patient` goes to the group `frontdesk`.

## Prerequisites

JDK 21 and Docker.

## Run it

```bash
cd connectors/whatsapp-business                       # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock playing the Graph API on 8090
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; front desk: alice / alice, bob / bob)
```

**The demo secrets are published fallbacks**: anyone who reads this file can sign a delivery with `demo-app-secret`. Set `WHATSAPP_APP_SECRET` and `WHATSAPP_VERIFY_TOKEN` (and the access token) in the environment before you expose the endpoint through a tunnel or any public URL. The application listens on `127.0.0.1` only (`server.address`), so Cockpit with `demo / demo` is not reachable from the network; a tunnel running on the same host reaches it as is. Set `SERVER_ADDRESS` (for example `0.0.0.0`) only when the tunnel or proxy runs on another host, and only after the secrets above are set.

The throwaway credentials are `operaton/operaton` (PostgreSQL) and, in `application.yaml`, the access token `demo-access-token`, the app secret `demo-app-secret` and the verify token `demo-verify-token`. For real messages set `WHATSAPP_BASE_URL=https://graph.facebook.com`, `WHATSAPP_ACCESS_TOKEN`, `WHATSAPP_PHONE_NUMBER_ID`, `WHATSAPP_APP_SECRET` and `WHATSAPP_VERIFY_TOKEN`, and configure the callback URL `https://<public host>/operaton-whatsapp-business/webhook` in the Meta app dashboard (a public URL that reaches this application, for example through a tunnel).

## Walkthrough

Happy path: call `AppointmentConfirmations.ask` (or start the process `Appointment confirmation` in Tasklist with `patientName`, `mobile` in international format, for example `+4915112345678`, and `appointmentTime`). The template goes to WireMock (see `http://localhost:8090/__admin/requests`). Play Meta's webhook with a signed button reply (the integration test shows how to sign); the process sends the text confirmation and ends at `Appointment confirmed`. Sign the exact body bytes with the example's app secret (`demo-app-secret`) and send the signature in `X-Hub-Signature-256` to the webhook endpoint:

```bash
BODY='{"object":"whatsapp_business_account","entry":[{"id":"102290129340398","changes":[{"field":"messages","value":{"messaging_product":"whatsapp","metadata":{"phone_number_id":"106540352242922"},"messages":[{"from":"4915112345678","id":"wamid.IN0001","timestamp":"'"$(date +%s)"'","type":"button","button":{"payload":"confirm","text":"Confirm"}}]}}]}]}'
SIG=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac demo-app-secret | sed 's/^.* //')
curl -i -X POST http://localhost:8080/operaton-whatsapp-business/webhook \
  -H 'Content-Type: application/json' -H "X-Hub-Signature-256: sha256=$SIG" --data-binary "$BODY"
```

`from` is the patient's number without the `+`, the key the reply is correlated by. A changed byte in the body or a wrong secret gives `401`.

Error paths: a *Cancel* tap or any other reply creates the task `Call patient` for alice and bob, with `whatsappReplyPayload` set; a delivery with a wrong or missing signature is answered `401` and the process keeps waiting; a recipient the API refuses (Graph error `131030`; WireMock answers it for the number `+4915100000000` through [`graph-refused-recipient.json`](wiremock/mappings/graph-refused-recipient.json), the number the test uses) fails the start with the error kind `RECIPIENT` and the API's message.

## How it works

- [`appointment-confirmation.bpmn`](src/main/resources/bpmn/appointment-confirmation.bpmn): `Ask for confirmation` and `Send confirmation` use the connector `whatsapp-business-send`; the output parameters `whatsappMessageId` and `whatsappContact` are what the webhook correlates by.
- [`application.yaml`](src/main/resources/application.yaml): the account, the endpoint and the webhook switch under `operaton.extensions.connector.whatsapp-business`.
- [`AppointmentConfirmations`](src/main/java/io/github/kthoms/operaton/connector/whatsappbusiness/example/AppointmentConfirmations.java) starts the process with the appointment id as business key; [`DemoUsers`](src/main/java/io/github/kthoms/operaton/connector/whatsappbusiness/example/DemoUsers.java) creates the front desk.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and the example's Testcontainers PostgreSQL tests; Docker required
```

[`AppointmentConfirmationIT`](src/test/java/io/github/kthoms/operaton/connector/whatsappbusiness/example/AppointmentConfirmationIT.java) runs the confirm, the cancel, the forged-delivery and the refused-recipient paths and the handshake end to end, playing Meta's signed deliveries against the running application with a WireMock Graph API.

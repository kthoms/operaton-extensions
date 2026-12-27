# DocuSign connector - example

A contract process sends a contract to a customer for signature through DocuSign, waits for DocuSign Connect to report that the customer signed, declined or the envelope was voided, downloads the signed PDF, and withdraws the request when nobody answers within 14 days.

## What it shows

Creating an envelope from a template with a signer role and tab values, a safe retry of the create task, correlating signed Connect callbacks to a waiting process, and downloading the signed document as a file variable.

## Process model

![Contract signing](src/main/resources/bpmn/contract-signing.png)

"Send contract for signature" is the `CreateEnvelopeDelegate`, `asyncBefore` so that a retried job reaches DocuSign with the same transaction id; its `signers` input parameter builds the signer role from the process variables. The event-based gateway waits for the messages `docusign-envelope-completed`, `-declined` and `-voided` (correlated by the starter's Connect endpoint) or a timer of 14 days. "Download signed contract" is the `DownloadSignedDocumentDelegate`, "Withdraw the request" the `VoidEnvelopeDelegate`.

## Prerequisites

JDK 21, Docker, `openssl`.

## Run it

From the extension's root, which has its own Maven Wrapper. The compose file starts PostgreSQL (`operaton`/`operaton`) and a WireMock stand-in for DocuSign on `http://localhost:8089` (canned answers, see `wiremock/mappings`; the stand-in does not check the JWT). The connector still signs a JWT, so give it a throwaway key:

```bash
cd connectors/docusign
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
export DOCUSIGN_PRIVATE_KEY="$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048)"
# the stand-in speaks plain HTTP on localhost: that must be asked for explicitly (the defaults are TLS and DocuSign's hosts)
export DOCUSIGN_AUTH_HOST=localhost:8089 DOCUSIGN_ALLOWED_HOSTS=localhost DOCUSIGN_ALLOW_INSECURE_HTTP=true
# the Connect key has no default (a published one would let anyone post forged events); without it the application
# refuses to start. Generate one into example/.env (git-ignored) and load it; the walkthrough signs with it
(umask 077; printf 'export DOCUSIGN_CONNECT_HMAC_KEY=%s\n' "$(openssl rand -hex 32)" > example/.env)
. example/.env
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080/operaton/app/ (demo / demo)
```

`allow-insecure-http` defaults to `false` in `application.yaml` (`DOCUSIGN_ALLOW_INSECURE_HTTP`), and so do the allowed hosts to DocuSign's own (`*.docusign.net,*.docusign.com`): only the local stand-in run above, and `ContractSigningIT` (which sets `allow-insecure-http=true` and `allowed-hosts=localhost` as test properties), switch to plain HTTP on localhost. With the flag on, the connector logs a warning at startup.

If port 8080 (the application) or 5432 (PostgreSQL) is taken on your machine, set `SERVER_PORT` (for example `SERVER_PORT=8083`) and `SPRING_DATASOURCE_URL` (for example `jdbc:postgresql://localhost:55433/operaton`, with the compose file's port mapping changed to match) before `spring-boot:run`, and use that port in the URLs below.

To use the DocuSign developer sandbox instead, skip the `docusign` service and the three stand-in variables, and set `DOCUSIGN_ACCOUNT_ID`, `DOCUSIGN_INTEGRATION_KEY`, `DOCUSIGN_USER_ID`, `DOCUSIGN_PRIVATE_KEY` and `DOCUSIGN_CONNECT_HMAC_KEY` (the defaults already point at `account-d.docusign.com` with TLS); Connect needs a public URL for `/operaton-docusign/connect` (a tunnel). Set `DOCUSIGN_CONNECT_HMAC_KEY` to a fresh secret first (the application does not start without it), and let the tunnel forward only `POST /operaton-docusign/connect`, never the web apps, `/engine-rest` or any other path: the example's `/engine-rest` is unauthenticated and Cockpit uses `demo`/`demo`, and the loopback binding does not protect what a tunnel publishes.

## Walkthrough

1. Start "Contract signing" with the variables `templateId` (a GUID), `contractTitle`, `signerName`, `signerEmail` and `amount`, for example through the REST API (the example's `/engine-rest` is unauthenticated, loopback only):

   ```bash
   curl -s -X POST http://localhost:8080/engine-rest/process-definition/key/contract-signing/start \
     -H 'Content-Type: application/json' -d '{"variables":{
       "templateId":{"value":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"},"contractTitle":{"value":"Service agreement 42"},
       "signerName":{"value":"Jane Doe"},"signerEmail":{"value":"jane@example.test"},"amount":{"value":"1200.00"}}}'
   ```

   After a moment the instance waits at the gateway with `docusignEnvelopeId` set (with the stand-in: `99999999-8888-7777-6666-555555555555`). The stand-in always answers with this same envelope id, so every instance you start waits for the same one: keep **one** waiting instance when you post a valid event in step 2 (an event is correlated to every instance that waits for the id), and start a new one for each outcome you want to try.
2. Play DocuSign Connect: sign an event with the HMAC key and post it (in a second terminal, also in `connectors/docusign`;
   `. example/.env` loads the key there too).

   ```bash
   . example/.env                                     # DOCUSIGN_CONNECT_HMAC_KEY of the running application
   BODY='{"event":"envelope-completed","apiVersion":"v2.1","generatedDateTime":"'"$(date -u +%Y-%m-%dT%H:%M:%SZ)"'","data":{"envelopeId":"99999999-8888-7777-6666-555555555555"}}'
   SIG=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac "$DOCUSIGN_CONNECT_HMAC_KEY" -binary | openssl base64)
   curl -i -X POST http://localhost:8080/operaton-docusign/connect -H "X-DocuSign-Signature-1: $SIG" \
     -H 'Content-Type: application/json' --data-binary "$BODY"
   ```

   The process downloads the document and ends as "Contract signed"; `docusignDocument` holds the PDF. With `envelope-declined` it ends as "Contract declined".
3. Error path: start a second instance first (step 1; the one of step 2 has ended), then change one character of the signature and post again: the endpoint answers 403 (`invalid_signature`) and the instance keeps waiting.

## How it works

- `src/main/resources/bpmn/contract-signing.bpmn`: the model; the signers and tab values are built in the input parameters of the first task.
- `src/main/resources/application.yaml`: the connector's configuration; secrets come from the environment.
- `DocusignApplication`: the plain Spring Boot application; the starter registers the plugin and the Connect endpoint.
- `ContractSigningIT`: the process end to end (below).

## Run the tests

```bash
./mvnw verify   # from connectors/docusign: the extension's tests and the example's Testcontainers integration tests, Docker required
```

`ContractSigningIT` uses PostgreSQL (Testcontainers) and, because DocuSign has no local server, WireMock inside the test for DocuSign's API; the Connect events are real signed HTTP requests to the application.

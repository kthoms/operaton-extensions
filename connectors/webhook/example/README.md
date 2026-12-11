# Webhook connector - release gate example

A push to the repository (a signed GitHub webhook) starts a deployment-approval process; the release manager approves it, and the deployment is released when the payment provider confirms the payment (a signed Stripe-style `payment_succeeded` webhook).

## What it shows

- two routes with the `github` and `stripe` presets: HMAC verification, replay protection, de-duplication by delivery id in PostgreSQL;
- start a process from a webhook (business key = commit SHA) and correlate a message to the waiting instance by that business key;
- the sender's view: 202, 200, 409 for a redelivery, 404 for an event that arrives before the process waits, 403 for a forged or replayed signature.

## Process model

![Deployment approval](src/main/resources/deployment-approval.png)

`src/main/resources/deployment-approval.bpmn`: Push received, Approve deployment (user task, `alice`), Payment succeeded (message catch event), Deploy release (`DeploymentService`), Release deployed.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/webhook                                 # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432 (operaton / operaton / operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

```bash
BODY='{"ref":"refs/heads/main","after":"abc123","repository":{"full_name":"acme/shop"},"pusher":{"name":"carol"}}'
SIG=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac demo-github-secret | sed 's/^.* //')
curl -i -X POST localhost:8080/operaton-webhooks/github-push -H 'Content-Type: application/json' \
  -H 'X-GitHub-Event: push' -H 'X-GitHub-Delivery: d-1' -H "X-Hub-Signature-256: sha256=$SIG" -d "$BODY"
```

The answer is `202` with the process instance id; sending it again gives `409`. Approve the task in Tasklist (as `alice`), then confirm the payment:

```bash
TS=$(date +%s)
PAY='{"id":"evt_1","type":"payment_succeeded","data":{"object":{"id":"pay_1","amount":4900,"metadata":{"commit":"abc123"}}}}'
SIG=$(printf '%s.%s' "$TS" "$PAY" | openssl dgst -sha256 -hmac demo-payment-secret | sed 's/^.* //')
curl -i -X POST localhost:8080/operaton-webhooks/payments -H 'Content-Type: application/json' \
  -H "Stripe-Signature: t=$TS,v1=$SIG" -d "$PAY"
```

`200` and the release is deployed. A wrong secret gives `403`; a payment before approval gives `404`.

## How it works

- Routes and secrets: `src/main/resources/application.yaml` (secrets from `GITHUB_WEBHOOK_SECRET` and `PAYMENT_WEBHOOK_SECRET`, demo defaults only for local use).
- Process: `deployment-approval.bpmn`, delegate `DeploymentService`.
- Test: `ReleaseGateIT` sends real signed HTTP requests.

## Run the tests

```bash
./mvnw verify           # from the extension's root: extension tests and the example's Testcontainers PostgreSQL tests, Docker required
```

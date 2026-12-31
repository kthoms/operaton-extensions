# JSON Web Token connector — example

A payment partner calls the shop back with a signed token when an order is paid. The partner callback process verifies that token against the partner's published JWK set before it trusts a single claim, and confirms the order to the partner with a short-lived token the shop signs with its own key.

## What it shows

- `jwt-verify` with a key from a JWK set (`jwks-url`): the partner's ES256 signature, `iss`, `aud`, `exp` and the required claims `sub`, `status`, `amount`, `jti` are checked; the claims become process variables through output mappings (`${subject}`, `${claims.status}`)
- the BPMN error `JWT_INVALID` caught by a boundary event: an expired or tampered token ends the process at "Callback rejected" with the reason in `rejectionReason`, and nothing is sent to the partner
- `jwt-sign` with the shop's own ES256 key (`pem`), a 5-minute lifetime and the claims as an `operaton:map`
- the issued token used as a bearer token in the confirmation call (`ConfirmationSender`), an asynchronous job with two attempts (`R2/PT1S`): a refused confirmation ends as an incident; repeating the job sends the same confirmation again with the token issued before the asynchronous boundary, which expires 5 minutes (`PT5M`) after it was issued; a partner that deduplicates by `callbackId` recognises the repeat (the shipped fake partner does not deduplicate)
- the integration test: the whole process against PostgreSQL with a WireMock container that serves exactly the shipped mappings, fed with the shipped demo tokens

## Process model

![Partner payment callback](src/main/resources/bpmn/partner-callback.png)

`src/main/resources/bpmn/partner-callback.bpmn`: Payment callback received, Verify partner token (`jwt-verify`; error boundary Token invalid leading to Callback rejected), Issue confirmation token (`jwt-sign`), Send confirmation to partner (asynchronous Java delegate), Order confirmed. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker, OpenSSL.

## Run it

The shop's signing key is never shipped: generate a throwaway P-256 key once into `example/.env` (git-ignored, one line) and source it in every terminal that runs the application; the application refuses to start without it.

```bash
cd connectors/jwt                                   # the extension's root, with its own Maven Wrapper
(umask 077; printf 'export OUTBOUND_SIGNING_KEY_PEM="%s"\n' \
  "$(openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 | tr '\n' ' ')" > example/.env)
. example/.env
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake partner (WireMock) 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The fake partner is WireMock on http://localhost:8089 (`wiremock/mappings/`): its JWK set at `/.well-known/jwks.json` holds the public half of a throwaway demo key whose private half was discarded after signing the tokens in `demo-tokens/`, and its `POST /confirmations` accepts any bearer token (and refuses order `order-1003`). Because it speaks plain `http`, `application.yaml` sets `allow-insecure-http: true` for the `partner` key; for a real partner set `PARTNER_JWKS_URL` to its `https` URL and `PARTNER_JWKS_ALLOW_HTTP=false`, and `PARTNER_CONFIRMATION_URL`. PostgreSQL uses the throwaway database, user and password `operaton`. The requests the fake partner received are at http://localhost:8089/__admin/requests.

## Walkthrough

Start a callback through the REST API (the example listens on `127.0.0.1` only; the REST API needs no login), from the extension's root:

```bash
curl -s -X POST http://localhost:8080/engine-rest/process-definition/key/partner-callback/start \
  -H 'Content-Type: application/json' \
  -d "{\"variables\":{\"callbackToken\":{\"value\":\"$(cat example/demo-tokens/paid.jwt)\",\"type\":\"String\"}}}"
```

In code, `CallbackService.receive(token)` does the same (a webhook controller would pass the bearer token of the partner's request). Each step below is a test of `PartnerCallbackIT`, with the same token file:

1. `paid.jwt` (order `order-1001`, valid until 2100): the token verifies against the JWK set, `orderId=order-1001`, `paymentStatus=paid`, `amount=149.9`, `callbackId=cb-order-1001`; the shop signs a confirmation token (ES256, `kid` `shop-2026`, `iss` `https://shop.example`, `aud` `partner`, 5 minutes) and the job posts `{"orderId":"order-1001","status":"confirmed","callbackId":"cb-order-1001"}` with `Authorization: Bearer <token>`; the process ends at "Order confirmed".
2. `expired.jwt` (order `order-1002`, expired on 2026-01-01): `jwt-verify` throws `JWT_INVALID`, the process ends at "Callback rejected", `rejectionReason` starts with `expired:`; no confirmation is sent.
3. `tampered.jwt`: `paid.jwt` with the amount changed in the payload; the signature no longer verifies: "Callback rejected" with `bad-signature: the signature does not verify with key 'partner'`.
4. `refused.jwt` (order `order-1003`): verified and signed as in step 1, but the partner answers HTTP 409 to the confirmation; the job fails twice (`R2/PT1S`) and raises an incident on "Send confirmation to partner" with the message `The partner refused the confirmation of order order-1003: HTTP 409` (the token is never in the message). After the cause is fixed, retry the job in Cockpit: the process continues from that task. The retry reuses the token that `issueConfirmation` put into the process before the asynchronous boundary; it is not issued again. That token expires 5 minutes after its issue time (`expiresIn` `PT5M`), so a retry after that time sends an expired token, which a partner that checks `exp` refuses (the shipped fake partner accepts any bearer token). Retry within those 5 minutes, or the confirmation carries an expired token.

The verify and sign tasks run in the starting transaction, so the caller learns at once whether the callback was accepted; an unreachable JWK set fails the start itself (the partner then retries its callback). The confirmation is a write to another system, so it is its own job: a failure there does not undo the verified callback.

## How it works

- `partner-callback.bpmn`: the connector parameters per task (`key`, `jwt`, `requiredClaims`; `claims` as `operaton:map`, never as JSON text with an interpolated expression), the `JWT_INVALID` error with `errorCodeVariable`/`errorMessageVariable`, `asyncBefore` and `failedJobRetryTimeCycle` on the confirmation.
- `pom.xml`: the starter; Connect (`operaton-engine-plugin-connect`) runs the connectors.
- `application.yaml`: the keys `partner` (JWK set, ES256, issuer, audience) and `outbound` (PEM from `OUTBOUND_SIGNING_KEY_PEM`, ES256, key id, issuer, audience), and the confirmation URL.
- `CallbackService`: starts the process with the callback token.
- `ConfirmationSender`: posts the confirmation with the issued token as bearer token and fails on any non-2xx answer.
- `wiremock/mappings/` and `demo-tokens/`: the fake partner of `compose.yaml` and the integration test, and the tokens of the walkthrough.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# PartnerCallbackIT: PostgreSQL and WireMock (the fake partner, with the shipped mappings) via Testcontainers
```

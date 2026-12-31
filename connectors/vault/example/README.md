# HashiCorp Vault connector - example

A customer applies for an account and gives the number of their ID document. The process encrypts the number with
Vault's Transit engine as soon as the application arrives, keeps a keyed fingerprint (HMAC) to find other applications
with the same document, and decrypts the number only in the task that calls the verification provider. The number
itself is never stored by the engine: it arrives as a transient variable, and the decrypt step sets it as a transient
variable again. The engine's data lives in PostgreSQL, the keys in a development Vault.

## What it shows

- `vault-encrypt` with a **derived** key and the customer id as `context`: every ciphertext is bound to its customer,
  a ciphertext copied into another customer's application does not decrypt
- `vault-hmac` for a fingerprint that is equal for equal numbers, without storing the number
- `vault-decrypt` into the transient variable `documentNumber`, read by the next task in the same transaction
- `asyncBefore` on the decrypt, so a Vault failure is a job with retries and then an incident
- the connection configured with `operaton.extensions.connector.vault.connections.default.*`

## Process model

![KYC document verification](src/main/resources/bpmn/kyc-verification.png)

Source: [`src/main/resources/bpmn/kyc-verification.bpmn`](src/main/resources/bpmn/kyc-verification.bpmn). Application
received, *Encrypt ID document number* (`vault-encrypt`, key `kyc-documents`), *Fingerprint ID document number*
(`vault-hmac`, key `kyc-fingerprint`), user task *Review application*, *Decrypt ID document number* (`vault-decrypt`,
asynchronous), *Verify document with provider* (the bean `documentVerifier`), gateway *Document valid?*: Customer
verified, or Document rejected.

`DocumentVerifier` stands in for the provider: it checks the ICAO 9303 check digit of the number (nine characters, then
the check digit), so `L01X00T471` is valid and `L01X00T470` is not.

## Prerequisites

- JDK 21
- Docker (Compose), for PostgreSQL and Vault

## Run it

```bash
cd connectors/vault                                   # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and a development Vault with the keys
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit
uses the demo user and any REST API is unauthenticated. Set `SERVER_ADDRESS` only on a machine nobody else can reach.

Credentials (throwaway, local only): PostgreSQL `operaton` / `operaton` on port 5432; Vault on
`http://127.0.0.1:8200` in development mode (in memory, unsealed) with the root token `example-root-token`.
[`vault-init.sh`](vault-init.sh) starts it and creates the Transit engine and the keys `kyc-documents` (derived) and
`kyc-fingerprint`; the integration test starts Vault with the same script. HashiCorp Vault is under the Business Source
License 1.1; `openbao/openbao` with `bao` in place of `vault` in the script works the same way (the connector is tested
against OpenBao, this script is not).

## Walkthrough

Start the process with the document number as a **transient** variable (a Tasklist start form would store it), for
example through the REST API:

```bash
curl -s -X POST http://localhost:8080/engine-rest/process-definition/key/kyc-verification/start \
  -H 'Content-Type: application/json' \
  -d '{"variables": {
        "customerId": {"value": "C-1001", "type": "String"},
        "documentNumber": {"value": "L01X00T471", "type": "String", "valueInfo": {"transient": true}}}}'
```

- In Cockpit, the instance waits in *Review application* with the variables `customerId`, `documentCiphertext`
  (`vault:v1:...`) and `documentFingerprint` (`vault:v1:...`); there is no `documentNumber`.
- Complete *Review application* in Tasklist: the instance ends in "Customer verified" (`documentValid` is `true`).
- Start it with `L01X00T470`: it ends in "Document rejected".
- Start two applications with the same number: their `documentFingerprint` is equal, their `documentCiphertext` is not.

Error path: set `documentCiphertext` of one waiting instance to the ciphertext of another customer's application
(Cockpit, *Variables*) and complete the review. The decrypt fails (Vault: HTTP 400, the derived key does not match),
the job's retries run out and Cockpit shows an incident on *Decrypt ID document number*; its message has no document
number. Set the variable back to the instance's own ciphertext and retry the job in Cockpit: the instance completes.

## How it works

- The connectors are configured in `kyc-verification.bpmn`; the connection in `src/main/resources/application.yaml`
  (`VAULT_ADDR` and `VAULT_TOKEN` override it). In production: `https`, AppRole and a policy that allows `update` on
  `transit/encrypt/kyc-documents`, `transit/decrypt/kyc-documents` and `transit/hmac/kyc-fingerprint` only (see the
  extension's README, "Keys and policies").
- The connectors register through the starter's auto-configuration; `operaton-engine-plugin-connect` is a dependency
  of the example.
- `DocumentVerifier` is the stand-in provider; it logs only whether the number is valid, never the number.

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's Testcontainers integration tests, Docker required
```

`ExampleApplicationIT` runs the three paths above (verified with a scan of the history for the number, rejected with
equal fingerprints, and the incident with its repair) against PostgreSQL and Vault started with `vault-init.sh`.

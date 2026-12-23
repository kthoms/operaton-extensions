# Variable Encryption Plugin — example

An online bank processes account applications in Operaton. The applicant's IBAN, birth date and profile (name, address,
tax id) are encrypted in the database, in the runtime tables and in the history, while the process, its
delegate and the clerk keep working with the plain values.

## What it shows

* The Spring Boot starter configuring the plugin (`application.yaml`): a key `demo-2026-01` read from `APP_ENCRYPTION_KEY` and the names
  `iban`, `birthDate`, `applicantProfile` (a JSON object variable) to encrypt. `passportNumber` is encrypted because
  the code tags it with `EncryptedVariables.encrypted(...)`; `product` and `ibanValid` stay plain.
* The raw database rows next to the API view: `GET /api/applications/{id}/stored` shows what `ACT_RU_VARIABLE`,
  `ACT_HI_VARINST` and `ACT_HI_DETAIL` really hold (marker with key id, envelope bytes), while
  `GET /api/applications/{id}` returns the same variables decrypted.
* A delegate (`IbanValidator`) that reads the plain IBAN: encryption is transparent to process code.
* Tampering with the stored ciphertext is detected: reading the variable fails with an integrity error.

## Process model

![Account application](src/main/resources/bpmn/account-application.png)

[`account-application.bpmn`](src/main/resources/bpmn/account-application.bpmn) (open it in Cockpit or bpmn.io): Application received, Validate IBAN, then Application rejected (invalid IBAN) or Review application by the group `clerks`, who approve (Account opened) or reject.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd plugins/variable-encryption                                  # the extension's root, with its own Maven Wrapper
# The example ships no encryption key: without APP_ENCRYPTION_KEY the plugin refuses to start.
# Generate one into example/.env (git-ignored) and load it in every terminal that runs the example:
(umask 077; printf 'export APP_ENCRYPTION_KEY=%s\n' "$(openssl rand -base64 32)" > example/.env)
. example/.env
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432 (throwaway credentials operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; clerk: alice / alice)
```

`APP_ENCRYPTION_KEY` is the Base64 of 32 random bytes (AES-256). Data encrypted with one key cannot be read
after the key changes (reading fails with an unknown-key or integrity error), so keep `example/.env` for as long as
the example's database lives. To start over with a new key, remove the database
(`docker compose -f example/compose.yaml down -v`), generate a new `example/.env` and start again. Never commit a
real key.

## Walkthrough

Submit an application:

```bash
curl -s -X POST localhost:8080/api/applications -H 'Content-Type: application/json' -d '{
  "name":"Ada Lovelace","street":"12 Analytical Street","city":"10115 Berlin","taxId":"TAXID-12-345-678",
  "iban":"DE89370400440532013000","birthDate":"1990-12-10","passportNumber":"C01X00T47","product":"Giro account"}'
# {"processInstanceId":"..."}
curl -s localhost:8080/api/applications/<id>          # decrypted, as the engine API returns it
curl -s localhost:8080/api/applications/<id>/stored   # the same variables as stored: ciphertext
```

In `psql` (`docker compose -f example/compose.yaml exec postgres psql -U operaton`): `select "NAME_", "TEXT_", "LONG_" from act_ru_variable;` shows
the marker `$operaton-ve$1$demo-2026-01` for the encrypted variables and plain text for `product`.

* A valid IBAN (`DE89370400440532013000`): a task "Review application" for the group `clerks`; open it in Tasklist
  as `alice`: the variables are readable. Complete it with `approved=true|false`.
* An invalid IBAN (`DE00370400440532013000`): the process ends in "Application rejected".
* Modify a byte of `act_ge_bytearray.bytes_` of an encrypted variable and read the variable: it fails with
  "Integrity check failed for variable 'iban'", it never returns garbage or plaintext.

## How it works

* `application.yaml`: the key and the variable names (`operaton.extensions.plugin.variable-encryption.*`).
* `AccountApplicationService`: sets the variables; `iban`, `birthDate` and `applicantProfile` are encrypted by
  name, `passportNumber` by tag.
* `IbanValidator`: reads `iban` as if nothing were encrypted.
* `StoredRows`: reads the raw rows with `JdbcTemplate`, bypassing the engine.

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify   # Testcontainers integration test on PostgreSQL, Docker required
```

`UnsetKeyIT` asserts that the application refuses to start when `APP_ENCRYPTION_KEY` is unset. `AccountApplicationIT` sets its own random key and runs the process and asserts through JDBC that no plaintext of the IBAN, name, address, tax
id, birth date or passport number appears in any variable row, history row or byte array, that the engine API
returns the plain values (also from the history after the instance ended), and that a tampered ciphertext fails.

# Airtable connector — example

When someone registers for a session of a conference whose sessions and attendees an organizing team keeps in an Airtable base, the event registration process finds the session, records the attendee and confirms the registration.

## What it shows

- `airtable` connector operations `list`, `upsert` and `update` in one process
- a `list` with `match` (`{Name}="…"` built from the process variable `session`, correctly quoted whatever the name contains) whose first record supplies the session id (`${records[0].id}`) that drives a gateway
- `upsert` by the merge field `Email`: a registration submitted twice, or a job the engine retries, updates the same attendee instead of creating a second one (`created` reports which happened); the attendee's `Session` is a linked-record field written as a list of record ids
- one job per Airtable task (`operaton:asyncBefore` on every service task): a failing task is retried on its own and never repeats an earlier write; starting a process returns before the Airtable calls ran
- the opt-in BPMN error: `bpmnErrorCodes=INVALID_VALUE_FOR_COLUMN` on the attendee step and a boundary error event when Airtable rejects the attendee data
- rate limits: an HTTP 429 is waited for (`Retry-After`, else Airtable's 30 second penalty) and retried inside the task; a limit that does not clear fails the task so the engine's retry takes over
- the account `events` in `application.yaml` (the fake Airtable of `compose.yaml` by default)
- the integration test: the whole process against PostgreSQL with a WireMock container standing in for Airtable (there is no Airtable emulator image; the stubs follow the Web API reference)

## Process model

![Event registration](src/main/resources/bpmn/event-registration.png)

`src/main/resources/bpmn/event-registration.bpmn`: Registration received, Find session in Airtable, Session known? — no: Unknown session; yes: Upsert attendee by email (error boundary Invalid registration leading to Registration rejected), Confirm registration, Registration confirmed. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/airtable                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake Airtable (WireMock) 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and any REST API is unauthenticated; set `SERVER_ADDRESS` only on a machine nobody else can reach.

Airtable is played by WireMock on http://localhost:8089 with a throwaway token (`demo-personal-access-token`) and base id (`appA1b2C3d4E5f6G7`); PostgreSQL uses the throwaway database, user and password `operaton` (`compose.yaml`, `application.yaml`); the requests WireMock received are at http://localhost:8089/__admin/requests. To use a real base: create the tables `Sessions` (fields `Name`, `Capacity`) and `Attendees` (fields `Email`, `Name`, `Session` as a link to `Sessions`, `Status` as a single select with the option `Confirmed`), create a personal access token with the scopes `data.records:read` and `data.records:write` for that base, then set `AIRTABLE_BASE_URL=https://api.airtable.com`, `AIRTABLE_ACCESS_TOKEN` and `AIRTABLE_BASE_ID`. Set them together: `application.yaml` falls back to WireMock for each one separately, so a real token set alone would be sent to WireMock and kept in its request journal.

## Walkthrough

Start a registration from code, for example a web form controller or a test: `RegistrationService.submit(new Registration("ada@analytical-engines.example", "Ada Lovelace", "Keynote: The Analytical Engine"))`. It returns the process instance id before any Airtable call ran: every Airtable task is its own job, run by the job executor a moment later. Watch the instance in Cockpit, or wait for it to end before reading its variables (`EventRegistrationIT` polls the history).

The stubs in `wiremock/mappings/` play every step below; `compose.yaml` mounts them and `EventRegistrationIT` copies the same files into its WireMock container. They tell the paths apart by request content: the session name decides between found (`Keynote: The Analytical Engine`), no access (`Restricted workshop`, HTTP 403) and not found (any other name); the attendee's email decides between a new and a known attendee (`ada@analytical-engines.example`, a WireMock scenario), the rate limit (`grace@hopper.example`, once), the rejected value (`not-an-email`) and a new attendee (any other address).

1. Known session: once the jobs have run, the session is found (`sessionId`), the attendee is upserted by the email (`attendeeCreated=true`, `attendeeId`) with a link to the session, and the attendee's `Status` is set to `Confirmed`.
2. Unknown session (any other session name, for example `Nope`): the list returns no record, the process ends in "Unknown session" without writing an attendee.
3. The same registration again: the upsert answers with the same record in `updatedRecords` (`attendeeCreated=false`, same `attendeeId`); no plain `create` ever runs.
4. Rate limit (registering `grace@hopper.example`): Airtable answers 429 with `Retry-After: 1`; the task waits a second, repeats the call and goes on.
5. Validation error (registering `not-an-email`): Airtable rejects the attendee (`INVALID_VALUE_FOR_COLUMN`, HTTP 422), the BPMN error ends the process in "Registration rejected" before the registration is confirmed.
6. Any other error (for example `INVALID_PERMISSIONS_OR_MODEL_NOT_FOUND`, HTTP 403: the token has no access to the base; the session `Restricted workshop`) fails the task's job; the engine retries it (3 attempts, the engine default; no `failedJobRetryTimeCycle` is set) and then raises an incident on that task. The incident message names the status and the error type, never the attendee's data or the token. After fixing the cause (for example granting the token access to the base), retry the job in Cockpit: the process continues from that task.

## How it works

- `event-registration.bpmn`: the connector parameters per task (`fields` and `match` as `operaton:map`, the linked session as an `operaton:list` inside the map, never as JSON text or a formula with an interpolated expression, which a name containing a quote would break or change; one `asyncBefore` job per service task; `${recordCount > 0 ? records[0].id : null}` in the output mapping).
- `pom.xml`: the starter; Connect (`operaton-engine-plugin-connect`) runs the connector.
- `application.yaml`: the `events` account; base URL, token and base id come from the environment.
- `RegistrationService`: starts the process with the registration as variables and the email as business key.
- `wiremock/mappings/`: the fake Airtable of `compose.yaml` and `EventRegistrationIT`, one file per walkthrough path (session found, unknown and restricted; attendee upsert new, known, rate-limited, invalid and any other; the confirming update).

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# EventRegistrationIT: PostgreSQL and WireMock (as Airtable) via Testcontainers
```

# HubSpot connector — example

When a prospect signs up, the customer onboarding process records them as a HubSpot contact, finds or creates their company, creates a deal and links the records, so that sales sees one complete picture.

## What it shows

- `hubspot` connector operations `upsert`, `search`, `create` and `associate` in one process
- `upsert` by the unique property `email`: a sign-up submitted twice, or a job the engine retries, updates the same contact instead of creating a second one (`created` reports which happened)
- a `search` with a filter (`domain EQ …`) whose `recordCount` drives a gateway and whose first record supplies the company id (`${records[0].id}`)
- one job per HubSpot task (`operaton:asyncBefore` on every service task): a failing task is retried on its own and never repeats an earlier create, so a retry cannot duplicate the company or the deal; starting a process returns before the HubSpot calls ran
- the opt-in BPMN error: `bpmnErrorCodes=VALIDATION_ERROR` on the contact step and a boundary error event when HubSpot rejects the contact data
- rate limits: an HTTP 429 with `Retry-After` is waited for and retried inside the task; a limit that does not clear fails the task so the engine's retry takes over
- the account `crm` in `application.yaml` (the fake HubSpot of `compose.yaml` by default)
- the integration test: the whole process against PostgreSQL with a WireMock container standing in for HubSpot (there is no HubSpot emulator image; the stubs follow the CRM API reference)

## Process model

![Customer onboarding](src/main/resources/bpmn/customer-onboarding.png)

`src/main/resources/bpmn/customer-onboarding.bpmn`: Sign-up received, Upsert contact in HubSpot (error boundary Invalid contact leading to Sign-up rejected), Find company by domain, Company known? — no: Create company; both then Associate contact with company, Create deal, Associate deal with contact, Customer onboarded. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/hubspot                               # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake HubSpot (WireMock) 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

HubSpot is played by WireMock on http://localhost:8089 with a throwaway token (`demo-private-app-token`); PostgreSQL uses the throwaway database, user and password `operaton` (`compose.yaml`, `application.yaml`); the requests it received are at http://localhost:8089/__admin/requests. To use a real portal (a free developer test account): create a private app with the scopes `crm.objects.contacts.read`/`write`, `crm.objects.companies.read`/`write` and `crm.objects.deals.read`/`write`, then set `HUBSPOT_BASE_URL=https://api.hubapi.com` and `HUBSPOT_ACCESS_TOKEN`. Set both together: `application.yaml` falls back to WireMock for each one separately, so a real token set alone would be sent to WireMock and kept in its request journal.

## Walkthrough

Start an onboarding from code, for example a web form controller or a test: `OnboardingService.submit(new SignUp("ada@analytical-engines.example", "Ada", "Lovelace", "Analytical Engines Ltd", "analytical-engines.example", "Team", 12000))`. It returns the process instance id before any HubSpot call ran: every HubSpot task is its own job, run by the job executor a moment later. Watch the instance in Cockpit, or wait for it to end before reading its variables (`CustomerOnboardingIT` polls the history).

The compose stubs (`wiremock/mappings/`) play the new-customer path (step 1). Steps 2 to 6 are what `CustomerOnboardingIT` reproduces with its own scenario stubs.

1. New customer: once the jobs have run, the contact is upserted by the email (`contactCreated=true`), the company search finds nothing, "Analytical Engines Ltd" is created, the contact is associated with it, the deal "Analytical Engines Ltd - Team" is created in stage `appointmentscheduled`, and associated with the contact. `contactId`, `companyId` and `dealId` are process variables.
2. Known company: the search returns it, no second company is created, `companyId` is the found id.
3. The same sign-up again: the upsert answers `created=false` for the same contact id; no plain `create` of a contact ever runs.
4. Rate limit: HubSpot answers 429 with `Retry-After: 1`; the task waits a second, repeats the call and goes on.
5. Validation error: HubSpot rejects the contact (`VALIDATION_ERROR`), the BPMN error ends the process in "Sign-up rejected" before a company or deal is touched.
6. Any other error (for example `MISSING_SCOPES`, HTTP 403) fails the task's job; the engine retries it (3 attempts, the engine default; no `failedJobRetryTimeCycle` is set) and then raises an incident on that task. The tasks before it are not repeated and keep their work in HubSpot; the incident message names the status, the category and the correlation id, never the address. After fixing the cause (for example granting the scope), retry the job in Cockpit: the process continues from that task.

## How it works

- `customer-onboarding.bpmn`: the connector parameters per task (`properties` as `operaton:map`, the search `filters` as a list of maps (`operaton:list` of `operaton:map`), never as JSON text with an interpolated expression, which a domain containing a quote would break or change; one `asyncBefore` job per service task, `${recordCount > 0 ? records[0].id : null}` in the output mapping).
- `pom.xml`: the starter; Connect (`operaton-engine-plugin-connect`) runs the connector.
- `application.yaml`: the `crm` account; base URL and token come from the environment.
- `OnboardingService`: starts the process with the sign-up as variables and the email as business key.
- `wiremock/mappings/`: the fake HubSpot of `compose.yaml` (contact upsert, company search and create, deal create, associations).

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# CustomerOnboardingIT: PostgreSQL and WireMock (as HubSpot) via Testcontainers
```

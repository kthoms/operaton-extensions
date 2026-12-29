# Salesforce connector — example

When a prospect submits the web form, the lead qualification process records the lead in Salesforce, a sales representative qualifies it, and a qualified lead gets an opportunity unless one is already open for that form.

## What it shows

- `salesforce` connector operations `upsert`, `update` and `query` in one process
- `upsert` by the external id `Web_Form_Id__c` (the form id, also the business key) for the lead and the opportunity: a re-submitted form or an engine retry updates the same record instead of creating a second one (for the opportunity also after it was closed, where a `create` would fail with `DUPLICATE_VALUE` on the unique field). Re-submitting a form after its opportunity was closed (won or lost) therefore updates the opportunity and reopens it: the upsert sets `StageName` to `Qualification` and overwrites `Amount` and `CloseDate`
- the query result mapped with Spin as `${S(recordsJson)}`: a JSON variable, which has no string-variable-limit
- a SOQL query with a bound placeholder (`:formId`) and its result count driving a gateway
- the opt-in BPMN error: `bpmnErrorCodes=DUPLICATES_DETECTED` on the lead step and a boundary error event when a Salesforce duplicate rule blocks the lead
- the org `crm` in `application.yaml` (client credentials flow, the fake Salesforce of `compose.yaml` by default)
- the integration test: the whole process against PostgreSQL with WireMock standing in for Salesforce (there is no Salesforce emulator image; the stubs follow the REST API Developer Guide)

## Process model

![Lead qualification](src/main/resources/bpmn/lead-qualification.png)

`src/main/resources/bpmn/lead-qualification.bpmn`: Web form submitted, Record lead in Salesforce (error boundary Duplicate lead leading to Duplicate lead rejected), Qualify lead (user task for alice or bob), Qualified? — no: Mark lead unqualified, Lead disqualified; yes: Find open opportunities, Opportunity already open? — no: Create opportunity; both then Mark lead qualified, Lead qualified. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/salesforce                            # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait # PostgreSQL 5432, fake Salesforce (WireMock) 8089
./mvnw install -Dmaven.test.skip                    # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; sales users alice/alice and bob/bob)
```

Salesforce is played by WireMock on http://localhost:8089 with throwaway credentials (`demo-consumer-key` / `demo-consumer-secret`); the requests it received are at http://localhost:8089/__admin/requests. To use a real org (a Developer Edition or sandbox): create an external client app with the client credentials flow and a run-as user, add the custom text field `Web_Form_Id__c` (External ID, unique) to Lead and Opportunity, then set `SALESFORCE_LOGIN_URL` (your My Domain URL), `SALESFORCE_CLIENT_ID` and `SALESFORCE_CLIENT_SECRET`.

## Walkthrough

Start a qualification from code, for example a web form controller or a test: `LeadService.submit(new WebForm("WF-2026-0042", "Ada", "Lovelace", "ada@example.com", "Analytical Engines Ltd", 120, "Difference Engine", 250000))`. Then complete "Qualify lead" in Tasklist as alice with the variable `qualified` (`true` or `false`).

1. Qualified, no open opportunity: the lead is upserted by `WF-2026-0042` (`leadCreated=true` the first time), the query finds no open opportunity, "Analytical Engines Ltd - Difference Engine" is upserted by the form id in stage Qualification with the expected close date in 90 days, and the lead status becomes Qualified. `leadId` and `opportunityId` are process variables.
2. Qualified, opportunity already open: the query returns it (`openOpportunitiesJson`, a Spin JSON variable), no second opportunity is created, the lead is marked Qualified.
   A form submitted again after its opportunity was closed: the query finds no open one, and the upsert updates the closed opportunity (`created=false`) instead of failing on the unique form id.
3. Not qualified: the lead status becomes Closed - Not Converted.
4. Duplicate rule: Salesforce answers `DUPLICATES_DETECTED`, the BPMN error ends the process in "Duplicate lead rejected" before anyone is asked to qualify.
5. Any other Salesforce error (for example `INVALID_EMAIL_ADDRESS`) fails the task; the incident message names the status, the error code and the field, never the address. An expired session (HTTP 401) is renewed once and the call repeated.

## How it works

- `lead-qualification.bpmn`: the connector parameters per task (`record` as `operaton:map`, the SOQL template and its `parameters`, `${S(recordsJson)}` in the output mapping).
- `pom.xml`: Connect runs the connector; Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) stores the query result as a JSON variable.
- `application.yaml`: the `crm` org; login URL and credentials come from the environment.
- `LeadService`: starts the process with the form as variables and the form id as business key; `DemoUsers`: seeds alice and bob.
- `wiremock/mappings/`: the fake Salesforce of `compose.yaml` (token endpoint, lead upsert and update, opportunity query and upsert).

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
# LeadQualificationIT: PostgreSQL via Testcontainers, WireMock as Salesforce
```

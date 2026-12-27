# Confluence connector — example

A release is ready; the process makes sure it has exactly one release notes page in the space `DOC`: it updates the page when it exists (with the version it read, so a concurrent edit becomes a conflict), otherwise creates it, attaches the build report, waits for the approval of a release manager and comments the approval on the page.

## What it shows

- `confluence-search` (connector) with a `{{placeholder}}` CQL query and `cqlParameters`, to find the page of the version before creating a duplicate
- `confluence-create-page` (connector) with plain text turned into storage format (`bodyFormat` `text`) and `bpmnErrorOn`, so a rejected page ends at an error boundary event instead of an incident
- `confluence-get-page` (connector) reading the current version, and `confluence-update-page` through the delegate bean `${confluenceUpdatePageDelegate}` with `version` and `bpmnErrorOn` `CONFLICT`
- `confluence-add-attachment` (connector) with the build report from a bytes variable
- `confluence-add-comment` (connector) for the approval
- one Confluence instance in `application.yaml`, the token from the environment
- the integration tests: a WireMock container (the same `wiremock/mappings` as `compose.yaml`) as Confluence Cloud, PostgreSQL via Testcontainers

## Process model

![Release notes](src/main/resources/bpmn/release-notes.png)

`src/main/resources/bpmn/release-notes.bpmn`: Release ready, Find release notes page, the gateway Page exists? leads to Create release notes page, or to Read current page and Update release notes page; both continue with Attach build report, Approve release (candidate group `releaseManagers`), Comment the approval and Release documented. The boundary error event on Create catches `CONFLUENCE_BAD_REQUEST` and `CONFLUENCE_FORBIDDEN` (Page not created), the one on Update `CONFLUENCE_CONFLICT` (Page changed meanwhile). Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/confluence                              # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432, fake Confluence Cloud (WireMock) 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
# the stub plays Confluence Cloud; the example has no defaults for these, a real site needs your own values
CONFLUENCE_BASE_URL=http://localhost:8089 CONFLUENCE_EMAIL=bot@example.test CONFLUENCE_API_TOKEN=demo-api-token \
  ./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob approves, alice/alice publishes)
```

All credentials of this example are throwaway values for the local stack: PostgreSQL `operaton`/`operaton`, the fake Confluence's `bot@example.test`/`demo-api-token` (WireMock checks neither), and the web app users `demo`/`demo`, `alice`/`alice`, `bob`/`bob`.

The requests land in WireMock: http://localhost:8089/__admin/requests. The stubs are in `wiremock/mappings`: a search finds nothing, except for the version `1.0.0-existing`, which finds the page `4711`, and `1.0.0-conflict`, which finds the page `4712` whose update Confluence answers with 409; the page of the version `1.0.0-rejected` is answered with 400 and the one of `1.0.0-outage` with 503. `CONFLUENCE_BASE_URL`, `CONFLUENCE_EMAIL` and `CONFLUENCE_API_TOKEN` have no defaults (an unset one stops the start). To talk to a real Confluence Cloud set them to your site, account email and API token, and change the space key `DOC` in the model to yours.

## Walkthrough

Publish from code, for example a controller or a test: `ReleaseNotesService.publish("4.2.0", "Highlights\nFaster checkout", reportBytes)`.

1. New release: the search finds nothing, the page `Release 4.2.0` is created, the report is attached; the process waits at "Approve release". The page id and URL are process variables.
2. Approved: bob completes the task with a note; it is added as a comment on the page. The process ends at "Release documented".
3. Repeated release: publish `1.0.0-existing` (or any version whose page exists); the page is read, updated with its version plus one, and the process continues as above. The attachment is named `build-report-<version>-<process instance id>.txt`: Confluence refuses a second attachment of the same name on a page, so a name that is unique per run lets a repeated release run attach its report to a page that already holds the report of an earlier run.
4. Conflict: if Confluence answers 409 for the update (someone edited the page after it was read; version `1.0.0-conflict` against the stub), the process ends at "Page changed meanwhile" with `pageErrorCode` and `pageErrorMessage`; nothing is overwritten.
5. Rejected page: a 400 or 403 for the create call (version `1.0.0-rejected` against the stub) ends at "Page not created".
6. Outage: a 5xx or a network failure is not modelled; starting the process fails with the error, and with a job (after a wait state) it retries and finally shows an incident in Cockpit.

## How it works

- `release-notes.bpmn`: connector, delegate and boundary event configuration per task.
- `application.yaml`: the Confluence instance; the secret comes from the environment.
- `ReleaseNotesService`: starts the process; `DemoUsers`: seeds alice, bob and the group `releaseManagers`.

## Run the tests

```bash
./mvnw verify   # from the extension's root: its tests and the example's integration tests
# ReleaseNotesIT: PostgreSQL and a WireMock container as Confluence Cloud, both via Testcontainers
```

# Google Workspace connector — example

When HR hires someone, the onboarding process adds the employee to the roster Google Sheet, creates an onboarding folder in Google Drive, uploads a generated welcome letter into it and shares the folder with the new colleague.

## What it shows

- `google-workspace` connector operations `sheets.append`, `drive.create-folder`, `drive.upload` and `drive.share` in one process
- a nested list as `values` written in the model (`operaton:list`), a file variable (`welcomeLetter`, created by a Java delegate) as the upload `content`, and `reuseExisting` so that re-running the folder step does not create a second folder
- the opt-in BPMN error: `bpmnErrors=true` on the roster step and a boundary error event for `GOOGLE_NOT_FOUND` when the roster sheet is gone or not shared with the service account
- the account `hr` in `application.yaml` (service account key file, endpoint overrides for the fake Google)
- the integration test: the whole process against PostgreSQL with WireMock standing in for Google (there is no Google emulator image; the stubs follow the API references)

## Process model

![Employee onboarding](src/main/resources/bpmn/employee-onboarding.png)

`src/main/resources/bpmn/employee-onboarding.bpmn`: Employee hired, Add employee to roster (error boundary Roster not found leading to Roster sheet missing), Create onboarding folder, Generate welcome letter (delegate bean `welcomeLetterDelegate`), Upload welcome letter, Share folder with employee, Employee onboarded. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker, openssl and python3 (for the demo key).

## Run it

```bash
cd connectors/google-workspace                       # the extension's root, with its own Maven Wrapper
example/wiremock/generate-demo-key.sh                # example/demo-service-account.json: a throwaway key, accepted by the fake Google only
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432, fake Google (WireMock) 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; users alice/alice and bob/bob)
```

Google is played by WireMock on http://localhost:8089; the requests it received are at http://localhost:8089/__admin/requests. To use real Google, create a service account and key, share a spreadsheet with a tab `Roster` and a Drive folder with the service account's e-mail, then set `GOOGLE_SA_KEY_PATH`, `ROSTER_SHEET_ID` and `ROOT_FOLDER_ID`, and remove the `*-base-url` and `token-uri` lines from `application.yaml` so that the default Google endpoints are used.

## Walkthrough

Start an onboarding from code, for example a controller or a test: `OnboardingService.onboard("Ada Lovelace", "ada@example.com", "Engineering", "2026-03-02")`.

The roster row is written with the default `valueInputOption=RAW` (set explicitly in the BPMN): the values come from a form, and `USER_ENTERED` would evaluate a text starting with `=` as a formula.

1. Happy path: the row `Ada Lovelace, ada@example.com, Engineering, 2026-03-02` is appended to `Roster`, the folder `Onboarding Ada Lovelace` is created below the root folder, the letter is uploaded into it and the folder is shared read-only with `ada@example.com` (Google sends the notification). The ids and links are process variables (`folderId`, `folderLink`, `letterFileId`, `permissionId`).
2. Roster missing: Google answers 404, the BPMN error `GOOGLE_NOT_FOUND` ends the process in "Roster sheet missing" before Drive is touched.
3. Rate limit: an HTTP 429 on the roster append is retried with backoff and the process continues.
4. Any other Google error (for example a 400 when sharing) fails the task; the incident message names the status and Google's reason only, never the address.

## How it works

- `employee-onboarding.bpmn`: the connector parameters per task.
- `application.yaml`: the `hr` account; the key file path and the ids come from the environment.
- `WelcomeLetterDelegate`: builds the letter as a file variable; `OnboardingService`: starts the process; `DemoUsers`: seeds alice and bob.
- `wiremock/`: the fake Google of `compose.yaml` and the script that creates the throwaway key.

## Run the tests

```bash
./mvnw verify   # from the extension's root: its tests and the example's integration tests
# OnboardingIT: PostgreSQL via Testcontainers, WireMock as Google
```

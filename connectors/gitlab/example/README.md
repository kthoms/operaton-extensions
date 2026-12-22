# GitLab connector — example

A release pipeline: a blocking defect is found, the process opens a GitLab issue for it, a release manager approves the release, and the process runs the release pipeline of a branch, waits for it, comments on the issue when it passed and ends in an incident that names the failing job when it did not.

## What it shows

- `gitlab-issue-create`, `gitlab-comment-create`, `gitlab-pipeline-run` and `gitlab-pipeline-get` as connectors in a BPMN process, and the same comment through its delegate bean (`${commentCreateDelegate}`)
- a pipeline started with a variable (`VERSION`) that the process passes as a map built by a bean method (`${releaseService.pipelineVariables(version)}`), never as JSON text around process data, waited for inside the call (`waitTimeout`) and then, when it is still running, with a timer loop of `gitlab-pipeline-get` readings steering an exclusive gateway on `pipelineFinished`, bounded by a counter
- `gitlab-pipeline-get` with `failOnFailure`: a failed pipeline fails the job and the incident in Cockpit reads `pipeline 10 ended with status failed; failed jobs: integration-tests`
- a `403` for the issue, caught as the BPMN error `GITLAB_FORBIDDEN` by an error boundary event (`bpmnErrorOn`) and handed to a release manager
- one account in `application.yaml` with a default project, and a token read from the environment

## Process model

![Release pipeline](src/main/resources/bpmn/release-pipeline.png)

`src/main/resources/bpmn/release-pipeline.bpmn`: Blocking defect found, Open defect issue (error boundary "Not allowed" leads to Open defect issue by hand, then Handed to release manager), Approve release (candidate group `releaseManagers`), Approved?; declined: Comment: release declined, Release declined; approved: Run release pipeline, Pipeline finished? (the pipeline status after the call); yes: Verify pipeline result (fails with an incident when the pipeline failed), Comment: release pipeline passed, Release pipeline passed; no: Wait for pipeline (timer `release.pipeline-poll-interval`, default `PT30S`), Read pipeline status, back to the gateway, at most `release.max-pipeline-checks` (default 20) readings, then Review unfinished pipeline (a user task for `releaseManagers`), Handed to release manager (pipeline unfinished). Open the file in bpmn.io or Cockpit to see it.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/gitlab                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock as a fake GitLab API on 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob approves, alice/alice reports)
```

Without further configuration the example talks to the WireMock stub, which answers with canned documents and records every request at `http://localhost:8089/__admin/requests`. In the stub the ref `main` has a pipeline that is running on its first reading and passed on the second, and the ref `broken` has a pipeline that failed in the job `integration-tests`. The credentials in `compose.yaml` (user and password `operaton`) and the token `stub-token-not-real` are throw-away values. To run against a real project skip the `gitlab` service and set `GITLAB_URL` (for example `https://gitlab.com`), `GITLAB_TOKEN` (a token with the scope `api`) and `GITLAB_PROJECT` (id or path); the project needs a `.gitlab-ci.yml` whose jobs run for pipelines created through the API.

## Walkthrough

Start a release from code, for example a REST controller or a test, with `ReleaseService.request("1.4.0", "main", "Login fails for new users")` (version, ref, title of the defect issue).

1. Happy path: the process opens the issue (`issueIid`, `issueUrl`); bob finds "Approve release" in Tasklist and completes it with `approved = true`. The process runs the pipeline of `main` with `VERSION=1.4.0` (`pipelineId`, `pipelineUrl`), reads its status until it is finished, verifies the result and comments the link on the issue.
2. Declined: `approved = false`; the process comments "Release 1.4.0 was declined." on the issue and ends; no pipeline is created.
3. Failed pipeline: `request("1.4.1", "broken", ...)` and approval; the pipeline fails in `integration-tests`, "Verify pipeline result" fails with `pipeline 10 ended with status failed; failed jobs: integration-tests` and the incident shows it in Cockpit.
4. Unfinished pipeline: when a pipeline is still running after `release.max-pipeline-checks` readings the process creates the task "Review unfinished pipeline" for a release manager and ends only when it is completed.
5. Refused issue: when GitLab answers 403 for the issue, the process leaves "Open defect issue" through the error boundary event and waits in "Open defect issue by hand"; `issueProblem` holds the message.

## How it works

- `release-pipeline.bpmn`: connector and delegate configuration per task.
- `application.yaml`: the account (endpoint, token and default project from the environment, the stub otherwise) and the loop settings.
- `ReleaseService`: starts the process with version, ref and defect title.
- `DemoUsers`: seeds alice, bob and the group `releaseManagers`.
- `wiremock/mappings`: the stubbed GitLab API used by `compose.yaml`; `ReleasePipelineIT` loads the same files for its walkthrough test.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; ReleasePipelineIT: PostgreSQL via Testcontainers (Docker required) and WireMock as the GitLab API
```

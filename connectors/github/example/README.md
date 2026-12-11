# GitHub connector — example

A release gate: a developer requests a release for a commit, the process checks that the commit's statuses and check runs are green, a release manager approves, and the process creates the GitHub release, dispatches the deploy workflow and comments on the tracking issue; a commit with a failed check run opens a blocker issue instead, checks that are still running are asked about again after a pause (a bounded number of times), and a commit without any CI result, or whose checks never finish, goes to a release manager.

## What it shows

- `github-commit-status`, `github-release-create`, `github-workflow-dispatch` and `github-issue-create` as connectors in a BPMN process, and `github-issue-comment` through its delegate bean (`${issueCommentDelegate}`)
- the combined answer of statuses and check runs (`ciState`: `success`, `failure`, `pending`, `none`) steering an exclusive gateway with a bounded timer loop for `pending`
- a `422` for a tag that already exists, caught as the BPMN error `GITHUB_UNPROCESSABLE` by an error boundary event (`bpmnErrorOn`) and handed to a release manager
- one account in `application.yaml` with a default repository, and a token read from the environment
- an incident, naming the reset time, when GitHub's rate limit resets later than `max-retry-wait`

## Process model

![Release gate](src/main/resources/bpmn/release-gate.png)

`src/main/resources/bpmn/release-gate.bpmn`: Release requested, Check commit status (async), CI state?; success: Approve release (candidate group `releaseManagers`), Approved?, Create release (error boundary "Tag exists" leads to Resolve tag conflict), Dispatch deploy workflow, Comment on tracking issue, Release published; declined: Release declined; failure: Open blocker issue, Release blocked; pending: Wait for CI (timer `ciPollInterval`, default `PT30S`, then Check commit status again, at most `maxCiAttempts` = `release.max-ci-attempts`, default 20, times); none, or still pending after the last attempt: Review missing CI result (a user task for `releaseManagers`), then Handed to release manager (no CI result). Open the file in bpmn.io or Cockpit to see it.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/github                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock as a fake GitHub API on 8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; bob/bob approves, alice/alice requests)
```

Without further configuration the example talks to the WireMock stub, which answers with canned documents and records every request at `http://localhost:8089/__admin/requests`. In the stub the commit `green0000` has green checks, `red11111` has a failing check run, and the release `v1.4.1` answers 422 (tag exists). To run against a real repository skip the `github` service and set `GITHUB_API_URL=https://api.github.com`, `GITHUB_TOKEN` (a fine-grained token with Issues: write, Contents: write, Actions: write, Commit statuses: read, Checks: read), `GITHUB_OWNER` and `GITHUB_REPO`; the repository needs a `deploy.yml` workflow with `on: workflow_dispatch` and an optional input `version`.

## Walkthrough

Request a release from code, for example a REST controller or a test, with `ReleaseService.request("1.4.0", "green0000", 12)` (version, commit, number of the tracking issue).

1. Happy path: bob finds "Approve release" in Tasklist and completes it with `approved = true`. The process creates the release `v1.4.0` with generated release notes (`releaseUrl` holds its URL), dispatches `deploy.yml` on the tag with the input `version`, and comments the link on issue 12.
2. Declined: `approved = false`; nothing is created.
3. Red commit: `request("1.4.0", "red11111", 12)` needs no approval; the process opens an issue labelled `release-blocked` (`blockerIssue`, `blockerUrl`) and ends. Running checks (`pending`) make the process wait `release.ci-poll-interval` and ask again; a commit with neither statuses nor check runs (`none`), or checks that are still pending after `release.max-ci-attempts` attempts, creates the task "Review missing CI result" for a release manager and opens no issue, because no CI result is neither green nor red; the process ends only when that task is completed. The blocker issue names the source of the failure (commit statuses and check runs).
4. Tag exists: `request("1.4.1", "green0000", 12)` and approval; GitHub answers 422, the process leaves "Create release" through the error boundary event and waits in "Resolve tag conflict"; `releaseProblem` holds the message (HTTP status and `tag_name: already_exists`).
5. Rate limit: when GitHub answers with an exhausted limit that resets in an hour, the job fails after the bounded retries and shows an incident in Cockpit whose message names the reset time.

## How it works

- `release-gate.bpmn`: connector and delegate configuration per task.
- `application.yaml`: the account (endpoint, token and default repository from the environment, the stub otherwise).
- `ReleaseService`: starts the process with version, commit and tracking issue.
- `DemoUsers`: seeds alice, bob and the group `releaseManagers`.
- `wiremock/mappings`: the stubbed GitHub API used by `compose.yaml`.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; ReleaseGateIT: PostgreSQL via Testcontainers (Docker required) and WireMock as the GitHub API
```

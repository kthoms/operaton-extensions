# BPMN Lint Plugin - example

An insurance claim intake process goes through a deployment pipeline: the draft model is rejected at deployment with a report that names every rule violation, the fixed model is deployed and runs end to end.

## What it shows

- The starter (`bpmn-lint-plugin-spring-boot-starter`) with the rule severities configured in `application.yaml` (`history-time-to-live` raised to an error).
- A pipeline step (`DeploymentPipeline`) that deploys a model; a draft with four errors and three warnings is rejected with `BpmnLintException`, nothing is deployed, and the report lists rule, element and fix.
- The fixed model passes without findings, is deployed as a new version and runs: an asynchronous service task, a user task with candidate group, a boundary timer, and a gateway with a default flow.
- The same rules as a build check without an engine (`BpmnLinter`).

## Process model

The fixed model, `src/main/resources/bpmn/claim-intake.bpmn`:

![Claim intake](src/main/resources/bpmn/claim-intake.png)

Claim reported, Register claim (service task, delegate expression `registerClaim`, `asyncBefore`), Assess claim (user task, candidate group `adjusters`), a boundary timer `PT72H` that escalates to Claim escalated, gateway Claim covered? (yes: `${covered}`, default flow no) to Claim approved / Claim rejected.

The draft, `src/main/resources/drafts/claim-intake-draft.bpmn` (same process id, not deployed at startup):

![Claim intake draft](src/main/resources/drafts/claim-intake-draft.png)

Its defects: Register claim has no implementation; the timer says `after 3 days`; the gateway has neither a default flow nor a condition on the `no` flow; Assess claim has no assignee or candidates; the Claim rejected end event has no name; the process has no `operaton:historyTimeToLive`.

## Prerequisites

JDK 21, Docker (Compose).

## Run it

```bash
cd plugins/bpmn-lint                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait        # PostgreSQL :5432 (operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Happy path: the application starts and deploys `bpmn/claim-intake.bpmn` (`operaton.bpm.deployment-resource-pattern` is limited to `bpmn/*.bpmn`). Start `claim-intake` in Cockpit; the claim is registered, the task *Assess claim* appears for the group `adjusters`; complete it with `covered=true` and the instance ends in *Claim approved*, with `covered=false` it takes the default flow to *Claim rejected*.

Error path: the pipeline deploys `drafts/claim-intake-draft.bpmn` and the deployment fails (findings in rule order, abridged):

```
BPMN lint rejected deployment 'pipeline: drafts/claim-intake-draft.bpmn': 4 error(s), 3 warning(s)
[ERROR] service-task-implementation ...#registerClaimTask: Service task has no implementation: ...
[WARNING] element-name ...#claimRejected: endEvent has no name.
[WARNING] exclusive-gateway-default-flow ...#coveredGateway: Exclusive gateway has 2 outgoing flows but no default flow; ...
[ERROR] exclusive-gateway-conditions ...#flowNotCovered: Outgoing flow of exclusive gateway 'coveredGateway' has no condition ...
[ERROR] timer-iso8601 ...#assessmentOverdue: Timer timeDuration: 'after 3 days' is rejected by the engine's timer parser (...)
[WARNING] user-task-assignment ...#assessClaim: User task has no assignee, ...
[ERROR] history-time-to-live ...#claim-intake: Executable process has no operaton:historyTimeToLive; ...
```

Fixing the model (the diff between the two files) makes the report empty. Set `operaton.extensions.plugin.bpmn-lint.fail-on-error=false` to see what a rollout would reject without rejecting.

## How it works

| Where | What |
|---|---|
| `application.yaml` | `operaton.extensions.plugin.bpmn-lint.severities.*` tunes the rules; `deployment-resource-pattern` keeps the draft out of the startup deployment |
| `DeploymentPipeline` | the deploy step; the plugin lints inside `deploy()` |
| `RegisterClaim` | the delegate behind `${registerClaim}` |
| `ExampleApplicationIT` | rejected draft, fixed model run end to end (both gateway branches), standalone linter |

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify               # Testcontainers (PostgreSQL); on Colima export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

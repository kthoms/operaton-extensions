# History Archive S3 Plugin — example

An insurer settles claims in Operaton. The history of every settled claim is archived to S3 by the plugin's scheduled
sweep; later the engine's history cleanup removes the claim from the database, and the service desk still opens its full
history from the archive.

## What it shows

* The Spring Boot starter configuring the plugin (`application.yaml`): bucket `claims-history`, prefix `claims/`, a
  sweep every 15 seconds (demo value; production: minutes to hours, far below the history time to live).
* The job executor doing all of it: the sweep timer, the batch with its seed and execution jobs; the application never
  calls the plugin to archive.
* Archive first, clean up later: the claim's history is archived, its time to live ends, the cleanup deletes it from the
  engine database, and `GET /api/claims/{id}/history` still returns it, because it reads the `HistoryArchive` bean and
  never asks the engine.
* The error path: a claim that is still open (or unknown) has no archive and answers 404.

## Process model

![Claim settlement](src/main/resources/bpmn/claim-settlement.png)

[`claim-settlement.bpmn`](src/main/resources/bpmn/claim-settlement.bpmn) (open it in Cockpit or bpmn.io): Claim reported,
Assess claim (a delegate that rates the claim), gateway "Payout above limit?", Review claim (group `claims`) for
claims above 10 000.00, then Pay out claim and Claim settled.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd plugins/history-archive-s3                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432 (operaton/operaton), LocalStack S3 on 4566 (test/test) with the bucket claims-history
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo; the claims handler alice / alice is seeded)
```

## Walkthrough

Start a claim; `amount` is in cents:

```bash
curl -s -u demo:demo -H 'content-type: application/json' localhost:8080/engine-rest/process-definition/key/claim-settlement/start -d \
 '{"variables":{"claimant":{"value":"Erika Mustermann","type":"String"},"amount":{"value":2500000,"type":"Long"}}}'
```

The REST API (`/engine-rest`, from `operaton-bpm-spring-boot-starter-rest`) is unauthenticated in this demo: use it for local runs only.

* `amount` above 1 000 000 (10 000.00): the claim waits at "Review claim" (candidate group `claims`); log in to
  Tasklist as `alice` / `alice` (seeded by [`SeedUsers`](src/main/java/io/github/kthoms/operaton/plugin/historyarchives3/example/SeedUsers.java)
  as a member of `claims`; demo credentials only), claim and complete the task, and the claim is settled.
* `amount` at or below the limit: the claim is paid out and settled at once.

Within the sweep interval plus the sweep min age (15 + 5 seconds here) of a settled claim, a batch archives its history
to S3; read it through the service desk endpoint or list the bucket with the AWS CLI:

```bash
curl -s localhost:8080/api/claims/<processInstanceId>/history | head -c 600    # the archived document
AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test aws --endpoint-url http://localhost:4566 --region us-east-1 s3 ls s3://claims-history/claims/
```

Open claims answer `404`. To see the cleanup case, set the removal time of the settled instance into the past (a batch
the engine runs) and run the history cleanup, then ask the service desk again; the claim is gone from Cockpit's history
and still served by the archive:

```bash
curl -s -u demo:demo -H 'content-type: application/json' -X POST localhost:8080/engine-rest/history/process-instance/set-removal-time -d \
 '{"historicProcessInstanceIds":["<processInstanceId>"],"absoluteRemovalTime":"2020-01-01T00:00:00.000+0000"}'
curl -s -u demo:demo -X POST localhost:8080/engine-rest/history/cleanup?immediatelyDue=true
curl -s localhost:8080/api/claims/<processInstanceId>/history | head -c 200
```

## How it works

* Plugin settings: [`application.yaml`](src/main/resources/application.yaml)
* Delegates: [`AssessClaim`](src/main/java/io/github/kthoms/operaton/plugin/historyarchives3/example/AssessClaim.java), [`PayOutClaim`](src/main/java/io/github/kthoms/operaton/plugin/historyarchives3/example/PayOutClaim.java)
* The read side: [`ClaimHistoryController`](src/main/java/io/github/kthoms/operaton/plugin/historyarchives3/example/ClaimHistoryController.java), which uses the `HistoryArchive` bean of the starter (open to anyone in this demo: the archive's read methods check no authorization, so a real application authorizes the caller first)
* Users: [`SeedUsers`](src/main/java/io/github/kthoms/operaton/plugin/historyarchives3/example/SeedUsers.java) creates `alice` in `claims`

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # Testcontainers (PostgreSQL + LocalStack S3), Docker required
```

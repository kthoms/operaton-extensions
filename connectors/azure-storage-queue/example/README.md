# Azure Queue Storage — example

An insurer's claim process runs on Azure Queue Storage: a `claim-filed` queue message starts it, an assessment request goes to a worker (an Azure Function, in the scenario) on the `assessment-requests` queue after the transaction commits, the worker's answer on `assessment-results` is correlated with the waiting claim, and an approval or rejection notice is sent to `claim-notifications`.

## What it shows

- starting a process from a queue message (business key and variables mapped from the JSON body)
- sending from BPMN with the `azure-storage-queue-send` connector after the transaction commits (nothing is sent when the process rolls back)
- correlating a queue message with a waiting instance by business key, with an optional field (`$.payout?`)
- retry and poison handling: an answer that arrives before its claim waits is received again after `retry-backoff`; a message that is no claim goes to the `claim-filed-poison` queue

## Process model

![Claim process](src/main/resources/bpmn/claim-process.png)

The `claims` subscription (queue `claim-filed`) starts `claim-process` for each message. The service task "Request assessment" sends the work item (`ClaimService#assessmentRequest`, written as JSON by the connector) to `assessment-requests` after the commit and the process waits at "Assessment received" until the `assessments` subscription correlates the worker's answer from `assessment-results`. The gateway selects the task that sends the approval or the rejection notice to `claim-notifications`.

## Prerequisites

JDK 21 and Docker (Compose, and Testcontainers for the tests).

**Throwaway credentials.** PostgreSQL uses `operaton` / `operaton`. The queue service is [Azurite](https://learn.microsoft.com/azure/storage/common/storage-use-azurite), Microsoft's Azure Storage stand-in, with its **well-known development account** `devstoreaccount1` and the key that every Azurite documents: public values, not secrets. `compose.yaml` publishes the ports on `127.0.0.1` only. Never use them for a real account; for Azure read the key (or use a managed identity) from the environment, see the connector's README.

## Run it

```bash
cd connectors/azure-storage-queue                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL and Azurite (queue service on localhost:10001)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and any REST API is unauthenticated.

## Walkthrough

Azurite starts empty; the application creates the queues (`create-queues: true`) when it starts. Use any Azure Storage client with the development connection string (`DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey=Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw==;QueueEndpoint=http://127.0.0.1:10001/devstoreaccount1;`), for example Azure Storage Explorer or the Azure SDK.

Happy path: add `{"claimId":"c-1","amount":420.50,"customer":"alice"}` to the queue `claim-filed`. Process `c-1` starts and waits at "Assessment received"; the queue `assessment-requests` holds the work item `{"claimId":"c-1","amount":420.50,"customer":"alice"}`. Add `{"claimId":"c-1","verdict":"approved","payout":400}` to `assessment-results`: the answer is correlated with the waiting claim, which ends at "Claim approved", and `claim-notifications` holds `{"claimId":"c-1","customer":"alice","outcome":"approved","payout":400}`. With `"verdict":"rejected"` (and no payout) the claim ends at "Claim rejected" and the notice has no `payout`.

Error paths: add `this is not json` to `claim-filed`. The message is poison, so it is copied to `claim-filed-poison` and deleted. Add an answer for a claim that does not exist yet: no instance waits, the engine call fails, the message becomes visible again after the `retry-backoff` of 3 seconds and, after five receives, moves to `assessment-results-poison`. An answer that arrives a few seconds before its claim waits is thus still correlated.

## How it works

- [`claim-process.bpmn`](src/main/resources/bpmn/claim-process.bpmn): the `azure-storage-queue-send` connector tasks with `queue` and `message`, and the message catch event `assessment-done`.
- [`application.yaml`](src/main/resources/application.yaml): the connection (Azurite) and the `claims` and `assessments` subscriptions with their mapping.
- [`ClaimService`](src/main/java/io/github/kthoms/operaton/connector/azurestoragequeue/example/ClaimService.java): the work item and the notice, written as JSON by the connector.
- [`compose.yaml`](compose.yaml): PostgreSQL and Azurite (only its queue service), the same image and command as the integration test.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration test (PostgreSQL and Azurite through Testcontainers), Docker required
```

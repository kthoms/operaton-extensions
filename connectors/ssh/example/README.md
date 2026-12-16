# SSH Connector — example

A release deployment with approval: an operator requests release `x.y.z`; the process checks the free disk space on the target host `web-01` over SSH, the operations group approves, and the deployment script runs on the host with the release as a quoted argument; a release the script refuses goes to an investigation task with the script's exit code and stderr.

## What it shows

- the `ssh-exec` connector (`Check free disk space`, asynchronous: the SSH call runs in the job executor, not in the request that starts the process, and a host that is down ends in retries and an incident instead of a failed start) with `onExitFailure=return`: the exit code of `test` is an answer for the gateway, not an error; `stdout` becomes the variable `freeKb`
- `SshExecDelegate` as the Spring bean `${sshExecDelegate}` (`Deploy release`, asynchronous): the release passed in `arguments` (quoted, so `2.5.0; touch /config/pwned` reaches the script as text), `onExitFailure=bpmn-error` with the error code `DEPLOYMENT_FAILED`, results as `deployExitCode`, `deployStdout`, `deployStderr`
- a named server with a pinned host key fingerprint (throwaway key in `ssh/`) configured through the Spring Boot starter
- the seed users `alice` and `bob` (passwords `alice`, `bob`) in the group `operations`, which approves deployments and investigates failed ones

## Process model

![Release deployment](src/main/resources/bpmn/release-deployment.png)

`src/main/resources/bpmn/release-deployment.bpmn`: Release requested (form field `release`), Check free disk space (`ssh-exec`), Enough disk space?, Approve deployment (`operations`, form field `approved`), Approved?, Deploy release (`SshExecDelegate`) with the error boundary event Deployment failed, Investigate failed deployment, and the end events Release deployed, Deployment refused, Deployment rejected, Deployment abandoned. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/ssh                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, target host web-01: SSH on 2222 (deployer / deployer)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit and Tasklist: http://localhost:8080 (demo / demo; alice / alice)
```

The credentials are throwaway values for this example only.

## Walkthrough

1. Happy path: in Tasklist start "Release deployment" with release `2.4.1`. The job executor runs the disk check right after the start; log in as `alice`, claim "Approve deployment", tick the checkbox and complete it. The job executor runs "Deploy release"; the process ends in "Release deployed". On the host: `docker compose -f example/compose.yaml exec web-01 cat /config/current/VERSION` prints `2.4.1`.
2. Error path: start it with release `2.5.0; touch /config/pwned` and approve. `deploy-release` receives the whole text as one argument, refuses it with exit code 65, and the process waits in "Investigate failed deployment" with `deployStderr` and `deploymentError`; `/config/pwned` does not exist.
3. Rejection: complete "Approve deployment" without the checkbox; the process ends in "Deployment rejected" and nothing runs on the host.

## How it works

- `release-deployment.bpmn`: the connector and the delegate with their input parameters.
- `application.yaml`: the server `web-01` (`operaton.extensions.connector.ssh.servers.web-01`) with its pinned host key fingerprint and a 10 minute command timeout.
- `ssh/deploy-release`: the simulated deployment script on the host (validates the version, installs it under `~/releases`, switches `~/current`).
- `DemoUsers`: the users `alice`, `bob` and the group `operations`.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and ReleaseDeploymentIT: PostgreSQL and an OpenSSH host via Testcontainers, Docker required
```

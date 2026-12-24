# Git Connector — example

A GitOps release with approval: a release manager requests image tag `x.y.z`; the process clones the deployment repository `demo/deployments`, writes the tag into `deploy/values.yaml` and commits it, tags the release `vx.y.z`, pushes the commit and the tag, removes its workspace, and the operations group approves the rollout. A push that the Git server rejects (somebody else pushed first) goes to a "Resolve push conflict" task instead of overwriting their work.

## What it shows

- the `git-clone`, `git-write-file` (with a commit message), `git-tag`, `git-push` and `git-cleanup` connectors in one chain; the clone and the push are asynchronous (`asyncBefore`): the Git calls run in the job executor, not in the request that starts the process, and a server that is down ends in retries and an incident instead of a failed start
- `git-push` with `onRejected=bpmn-error`: the boundary event "Push rejected" catches `GIT_PUSH_REJECTED`; the push is never forced
- a named repository `deployments` configured through the Spring Boot starter (`application.yaml`): the URL, the credentials and the author identity are configuration, the process only names the repository (or leaves it out: it is the default)
- a Spring bean in an expression (`${releaseFiles.valuesYaml(imageTag)}`) that renders the file content, because BPMN expression text is trimmed and a YAML file ends with a line break
- the seed users `alice` and `bob` (passwords `alice`, `bob`) in the group `operations`, which approves rollouts and resolves push conflicts

## Process model

![GitOps release](src/main/resources/bpmn/gitops-release.png)

`src/main/resources/bpmn/gitops-release.bpmn`: Release requested (form field `imageTag`), Clone deployment repository, Set image tag and commit, Tag the release, Push commit and tag with the error boundary event Push rejected, Remove workspace, Approve rollout (`operations`, form field `approved`), Approved?, the end events Rollout approved and Rollout rejected, and for a rejected push Resolve push conflict and the end event Release abandoned. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/git                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, Gitea on 3000 with the repository demo/deployments
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit and Tasklist: http://localhost:8080 (demo / demo; alice / alice)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user.

The credentials are throwaway values for this example only: the Gitea user `demo` with the password `demo-password-123` (created by `gitea/bootstrap.sh`, the connector sends the password as its `token`), and the users `demo`, `alice` and `bob` of the engine. Never use them elsewhere; a real deployment configures an access token from the environment or a secret store (`GIT_TOKEN`, `GIT_USERNAME` and `GIT_URL` override the defaults in `application.yaml`).

## Walkthrough

1. Happy path: in Tasklist start "GitOps release" with image tag `2.4.1`. The job executor clones, commits, tags and pushes right after the start; log in as `alice`, claim "Approve rollout", tick the checkbox and complete it; the process ends in "Rollout approved". In Gitea (http://127.0.0.1:3000/demo/deployments, user `demo`) the file `deploy/values.yaml` on `main` now reads `tag: 2.4.1`, the commit "Release 2.4.1" is by "Release Bot", and the tag `v2.4.1` exists.
2. Rejected push: the push is its own job, so another writer can get in before it. In Cockpit (Processes, GitOps release, Job Definitions) suspend the job definition of "Push commit and tag", start the process with image tag `3.0.0`, edit a file on `main` in the Gitea web UI, then activate the job definition. The push is rejected with `REJECTED_NONFASTFORWARD`, the boundary event fires with `failureCode` `GIT_PUSH_REJECTED`, the process waits in "Resolve push conflict", and neither the tag `v3.0.0` nor the release commit reached Gitea. `GitopsReleaseIT` does exactly this.
3. Invalid input: start it with image tag `bad tag`. The commit is made in the workspace, `git-tag` refuses the tag name, the job retries and the process ends in an incident whose message names the operation and the repository but no URL or credential; nothing reached Gitea.

## How it works

- `gitops-release.bpmn`: the connectors and their input parameters.
- `application.yaml`: the repository `deployments` (`operaton.extensions.connector.git.repositories.deployments`), the default repository and a clone depth of 10.
- `ReleaseFiles`: renders `deploy/values.yaml`.
- `DemoUsers`: the users `alice`, `bob` and the group `operations`.
- `gitea/bootstrap.sh`: starts Gitea and creates the user, the repository and its first file; `compose.yaml` and the integration test use the same image and the same script.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and GitopsReleaseIT: PostgreSQL and Gitea via Testcontainers, Docker required
```

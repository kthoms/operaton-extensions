# Bridge for Fluxnova extensions — example

TODO: the scenario in two sentences (who does what, and where the extension comes in).

## Process model

![TODO process name](src/main/resources/bpmn/TODO-process.png)

TODO: the elements of the model in one or two sentences. Render the PNG from the BPMN with
`tools/render-bpmn.sh <extension>` and commit it with the `.bpmn` file.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd plugins/fluxnova-bridge
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (and the services the scenario needs)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and any REST API is unauthenticated. If a step needs the application reachable from elsewhere, name `SERVER_ADDRESS` there and say that the demo user and the REST API are then open to that network. An inbound secret is never shipped: generate it once into `example/.env` (git-ignored; `umask 077`, `openssl rand -hex 32`) and source it (`. example/.env`) before the run command and in every terminal that needs it; the application refuses to start without it. See `docs/conventions/examples.md`.

## Test it

```bash
./mvnw verify                 # from plugins/fluxnova-bridge: the extension's tests and the example's Testcontainers integration tests, Docker required
```

## What to look at

TODO: the BPMN file, the configuration and the code that use the extension.

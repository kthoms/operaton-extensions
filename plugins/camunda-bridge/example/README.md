# Bridge for Camunda 7 extensions — example

A skeleton Spring Boot application with the bridge starter and a one-step process. The scenario with the verified
Camunda 7 extensions replaces it once they are verified.

## Process model

The model `example.bpmn` (start, end) is the template's placeholder.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd plugins/camunda-bridge
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and any REST API is unauthenticated. See `docs/conventions/examples.md`.

## Test it

```bash
./mvnw verify                 # from plugins/camunda-bridge
```

## What to look at

`ExampleApplication` and `application.yaml`.

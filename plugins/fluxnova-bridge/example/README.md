# Bridge for Fluxnova extensions — example

A Spring Boot application that greets a user, through a process started by the released Fluxnova AI/MCP plugins'
own registered tool, running on Operaton through the bridge.

## Process model

![Greet and confirm](src/main/resources/bpmn/example.png)

`start` is a Fluxnova AI/MCP start event (`mcp:toolName="greet"`): the released
`fluxnova-engine-plugins-ai-mcp-start-event` plugin's parse listener reads it and registers a tool in the
`fluxnova-engine-plugins-ai-mcp-server` plugin's tool registry, both running on Operaton through the bridge. `greet`
is a Fluxnova-typed `JavaDelegate` (swapped by the bridge at deployment) with a Fluxnova-typed `ExecutionListener` on
its `end` event. `jsonRoundTrip` is a Fluxnova-typed delegate that sets a Spin `json` process variable and reads it
back through the facade. `callConnector` is an Operaton connector service task that calls a Fluxnova connector,
registered through Fluxnova's own `ConnectorProvider` service file and republished in Operaton's connector registry
by the bridge. `confirm` is a user task with a Fluxnova-typed `TaskListener` on its `create` event; completing it
reaches `end`.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd plugins/fluxnova-bridge
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`):
Cockpit uses the demo user and any REST API is unauthenticated. If a step needs the application reachable from
elsewhere, name `SERVER_ADDRESS` there and say that the demo user and the REST API are then open to that network.
See `docs/conventions/examples.md`.

## Test it

```bash
./mvnw verify                 # from plugins/fluxnova-bridge: the extension's tests and the example's Testcontainers integration tests, Docker required
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

`ExampleApplicationIT` calls the AI/MCP tool registered for `greet`, confirms the user task once the Fluxnova-typed
`TaskListener` recorded its invocation, and asserts: the process completes, the delegate's `greeting` variable, the
`ExecutionListener`'s invocation, the connector's answer, and the round-tripped JSON document name.

## What to look at

- [`src/main/resources/bpmn/example.bpmn`](src/main/resources/bpmn/example.bpmn): the AI/MCP start event, the
  delegate's `ExecutionListener`, the connector service task, the user task's `TaskListener`.
- [`GreetingDelegate`](src/main/java/io/github/kthoms/operaton/plugin/fluxnovabridge/example/GreetingDelegate.java),
  [`RecordingExecutionListener`](src/main/java/io/github/kthoms/operaton/plugin/fluxnovabridge/example/RecordingExecutionListener.java),
  [`RecordingTaskListener`](src/main/java/io/github/kthoms/operaton/plugin/fluxnovabridge/example/RecordingTaskListener.java),
  [`JsonRoundTripDelegate`](src/main/java/io/github/kthoms/operaton/plugin/fluxnovabridge/example/JsonRoundTripDelegate.java):
  Fluxnova-typed classes the bridge swaps in, unmodified Fluxnova API.
- [`ExampleConnector`](src/main/java/io/github/kthoms/operaton/plugin/fluxnovabridge/example/ExampleConnector.java)
  and its `META-INF/services/org.finos.fluxnova.connect.spi.ConnectorProvider` entry: a Fluxnova connector, reached
  from an Operaton connector service task through the bridge.
- `pom.xml`: the dependency shape a real Fluxnova AI/MCP + connect + Spin application needs, without the foreign
  engine (see the extension README's [Installation](../README.md#installation)).

# Examples

Every extension has `example/`: a runnable, near-real-world Spring Boot application that uses the
extension the way a user would. It follows the style of the
[Operaton examples](https://github.com/operaton/operaton-examples) (self-contained Spring Boot
application, `compose.yaml`, Testcontainers integration tests). It is built and run from the
extension's root with the extension's own Maven Wrapper (`./mvnw`, see
[module-structure.md](module-structure.md#maven-wrapper)); the example has no wrapper of its own and
no command uses a relative path to another folder's wrapper. It is never released
([module-structure.md](module-structure.md#what-is-released)).

## Scope

- **One extension, one realistic scenario** (for example a Kafka connector inside an order process),
  not a feature tour. The README states the scenario in its first sentence.
- Minimal: no code, dependency or model element that does not serve the scenario.
- Self-contained: depends on the extension's artifact (or starter) and Operaton, never on another
  example or extension. Copy, do not share.

## Layout

```
example/
  pom.xml
  compose.yaml                        external systems the scenario needs
  README.md
  src/main/java/...                   <Name>Application and the scenario's code
  src/main/resources/                 *.bpmn, *.dmn, application.yaml
  src/test/java/...                   *IT classes (Testcontainers)
```

The Java package is `io.github.kthoms.operaton.<kind>.<name without dashes>.example`.

## Rules

- **Models**: BPMN/DMN in `src/main/resources`, `xmlns:operaton="http://operaton.org/schema/1.0/bpmn"`
  (never `camunda`), `isExecutable="true"`, `operaton:historyTimeToLive` set, process id in
  kebab-case equal to the file name, meaningful element names (verb-object for tasks), named
  gateway flows, full BPMN DI so the model opens in Cockpit and bpmn.io.
- **Application**: `@SpringBootApplication` class `<Name>Application`; `application.yaml`; admin
  user `demo/demo` through `operaton.bpm.admin-user`; named seed users (`alice`, `bob`). Code is
  complete, never a stub.
- **`compose.yaml`**: exactly the services the scenario needs (PostgreSQL plus the extension's
  external systems), each with a `healthcheck`, dependents using `depends_on: condition:
  service_healthy`, fixed documented ports published on the loopback interface only (`"127.0.0.1:5432:5432"`: the
  credentials are throwaway and public; the same holds for every `docker run -p` in docs and scripts), throwaway
  credentials stated in the README.
  Examples assume they run one at a time.
- **Run commands**: the [run commands](#run-commands) work without further configuration, except for the
  environment variables the README exports first (see Inbound secrets).
- **Listen address**: the example application listens on loopback only, with `server.address:
  ${SERVER_ADDRESS:127.0.0.1}` as the last key of `application.yaml`: its web apps use the demo user `demo / demo`
  and any REST API it includes is unauthenticated. The README names `SERVER_ADDRESS` only where a step needs the
  application reachable from elsewhere (a tunnel on another host, a container calling back, a SaaS callback), and
  says that the demo user and the REST API are then open to that network.
- **Inbound secrets**: an example never ships a value for a secret it verifies on incoming requests (webhook
  signing keys, bearer tokens, verify tokens) and for keys that protect the example's stored data. `application.yaml` reads it as `${VAR:}`: empty when unset, so the
  extension refuses to start with an error about the missing secret (a placeholder without a default stays the literal
  text `${VAR}` in Spring Boot binding, which is a published value). The README generates the value once into
  `example/.env` (git-ignored; `umask 077`, `openssl rand -hex 32`, one `export VAR=value` line per variable, so `docker compose` reads the same file) and sources it
  (`. example/.env`) in every terminal that needs it, so the application and the walkthrough share one value. A test
  asserts that startup fails without it. Outbound credentials sent only to the example's own stand-ins (WireMock, dev containers) may keep throwaway
  defaults.
- **Integration tests** (`*IT`, Failsafe) run the process **end to end**: deploy, start, drive
  through wait states, assert the end event, variable values and the effect on the external system.
  External systems run as real Testcontainers; no mocks of the system the extension integrates
  with (WireMock only if the extension's concept is calling an arbitrary REST API). ITs use
  PostgreSQL via Testcontainers, not H2. Cover the happy path and at least one error path. No
  `Thread.sleep`; use Awaitility.
- Failsafe is declared with `integration-test` and `verify`; check that `Tests run:` is greater
  than zero.

## README

Sections, in this order: title with one-sentence scenario; what it shows; process model (PNG
rendered from the BPMN, no Mermaid); prerequisites (JDK 21, Docker); run it (the
[run commands](#run-commands), Cockpit URL and credentials); walkthrough (happy and error path); how
it works (links from model elements to code); run the tests (`./mvnw verify`).

### Run commands

Every command runs in the extension's root (`<kinds>/<name>/`), which the README says once
(`cd connectors/kafka`); `docker compose` names the example's file with `-f example/compose.yaml`,
also for `exec` and `down`:

```bash
cd connectors/kafka                                  # the extension's root, with its own ./mvnw
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip                     # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
./mvnw verify                                        # the extension's tests and the example's end-to-end tests (Docker)
```

`install` comes first because the example depends on the extension's snapshot artifacts: it puts
them into the local Maven repository (`~/.m2`), and `-pl example` takes them from there, so repeat it
after changing the extension. It skips the tests with `-Dmaven.test.skip`, since `-DskipTests` does
not stop Failsafe from running the example's integration tests.

The extension README's `## Development` section runs from the extension's root as well
(`./mvnw -B verify`, `./mvnw -B -pl <name>-<kind> -am verify -Doperaton.version=<x.y.z>`); commands
that span several extensions run from the repository's root with its wrapper.

### Process model PNG

Every `.bpmn` file of a Java extension's example (`plugins/`, `connectors/`: the folders `tools/render-bpmn.sh` scans) has a PNG of the same name next to it
(`src/main/resources/bpmn/order-process.bpmn` and `.../order-process.png`), rendered from the BPMN
source with `bpmn-to-image`, as in operaton-examples. Mermaid and hand-drawn diagrams are not used:
they drift from the model. The README embeds the PNG right after the `## Process model` heading:

```markdown
## Process model

![Order process](src/main/resources/bpmn/order-process.png)
```

Render with `tools/render-bpmn.sh` (all examples, or one: `tools/render-bpmn.sh connectors/kafka`).
It uses `bpmn-to-image` when it is installed and otherwise runs it in a Docker container, so nothing
is installed on the machine. Commit the PNG together with every change of the `.bpmn` file; the
diagram must show the model that the README describes.

## Differences from operaton-examples

Maven only (no Gradle build); the example's version and parent are the extension aggregator's;
there is no numbering of examples and no root registry: the extension README's `## Example`
section is the entry point.

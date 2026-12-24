# Bridge for Camunda 7 extensions

Lets a named list of released Camunda 7 Community Hub extensions run unchanged on Operaton 2.x: the bridge jars
contain the Camunda engine API (`org.camunda.bpm.engine.**`), implemented over Operaton, and a process engine plugin
that runs the foreign plugins and delegates. Built on the generator and runtime of the
[CIB seven bridge](../cibseven-bridge/README.md).

> **Incubating** (scaffold): the modules, the build, the version canary and the split-package check exist; the engine API,
> the plugin and the verified extensions follow. No artifact is released (`0.1.0-SNAPSHOT`).

Not affiliated with, endorsed or sponsored by Camunda Services GmbH. Camunda is a trademark of Camunda Services GmbH,
named only to describe compatibility.

## When to use

When a process application depends on a Camunda 7 Community Hub extension that has no Operaton counterpart, and you
want to run the extension's released jar as it is, not a fork. Where an Operaton extension of this repository covers
the need, use that one instead.

## Installation

No artifact is released yet; the coordinates will be (all with the groupId
`io.github.kthoms.operaton.plugin.camunda-bridge`):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.camunda-bridge</groupId>
  <artifactId>camunda-bridge-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

| Artifact | Purpose |
|---|---|
| `camunda-bridge-plugin` | the Camunda engine API over Operaton, the engine plugin |
| `camunda-bridge-plugin-spring-boot-starter` | Spring Boot auto-configuration |
| `camunda-bridge-plugin-connect` | Camunda connectors in Operaton's connector registry |
| `camunda-bridge-plugin-spring` | Camunda's Spring classes |
| `camunda-bridge-plugin-test` | `ProcessEngineExtension` (JUnit 5) and `Mocks` for the Camunda test extensions |

## Usage

Not available yet: the runtime is ported from the CIB seven bridge in the next steps of the implementation plan.

## Configuration

None yet.

## Compatibility

Operaton 2.0, 2.1 and 2.2 are declared in `extension.yml`; each is built in CI at its latest patch, and
`EngineVersionCanaryTest` fails a matrix entry that runs on another engine version. The Camunda version mirrored is
7.24.0 (tag `7.24.0` of camunda/camunda-bpm-platform, Apache-2.0).

"Verified with the listed Camunda 7 Community Hub extensions" is claimed only once the list exists, with versions and the
check date; no extension is verified yet, and "all Camunda 7 extensions" is never claimed.

## Example

[`example/`](example/): a skeleton Spring Boot application with the starter; the scenario with the verified extensions
replaces it.

## Development

```bash
cd plugins/camunda-bridge   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

Modules: the published modules above; the test-only `camunda-bridge-plugin-verification*` modules (deploy skipped, the
foreign engine allowed on purpose: wiring canary, engine version canary, split-package check, generator input, and
one module per verified extension family); `example`.

Sources and attribution: the Camunda API declarations are generated from Camunda 7.24.0 by `tools/bridge-generator`
(API signatures only); the hand-written runtime is ported from `plugins/cibseven-bridge`. See [NOTICE](NOTICE),
[origin.yml](origin.yml) and the root NOTICE.

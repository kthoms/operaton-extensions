# Bridge for Fluxnova extensions

TODO one paragraph: what it does and for whom.

## When to use

TODO: the problems it solves; when NOT to use it and what to use instead.

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.fluxnova-bridge</groupId>
  <artifactId>fluxnova-bridge-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

**Plain engine**: register the plugin in code (or as a bean in `operaton.cfg.xml`):

```java
processEngineConfiguration.getProcessEnginePlugins().add(new FluxnovaBridgePlugin());
```

**Spring Boot**: the starter registers the `FluxnovaBridgePlugin` from the properties under
[Configuration](#configuration); set `operaton.extensions.plugin.fluxnova-bridge.enabled=false` to switch it off.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.fluxnova-bridge</groupId>
  <artifactId>fluxnova-bridge-plugin-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

TODO: shared engine / distribution (`lib/` folder and `bpm-platform.xml`), if supported.

## Usage

TODO: the BPMN and/or Java snippets for the main use cases.

## Configuration

| Property | Default | Meaning |
|---|---|---|
| `operaton.extensions.plugin.fluxnova-bridge.enabled` | `true` | Whether the Spring Boot auto-configuration is active. |
| `operaton.extensions.plugin.fluxnova-bridge.…` | | TODO |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): TODO one line describing the scenario.

## Development

```bash
cd plugins/fluxnova-bridge   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

TODO: design notes, sources and attribution (if any code is ported), known limitations.

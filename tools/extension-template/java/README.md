# __TITLE__

TODO one paragraph: what it does and for whom.

## When to use

TODO: the problems it solves; when NOT to use it and what to use instead.

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.__KIND__.__NAME__</groupId>
  <artifactId>__NAME__-__KIND__</artifactId>
  <version>VERSION</version>
</dependency>
```

**Plain engine**: register the plugin in code (or as a bean in `operaton.cfg.xml`):

```java
processEngineConfiguration.getProcessEnginePlugins().add(new __CLASS__Plugin());
```

**Spring Boot**: the starter registers the `__CLASS__Plugin` from the properties under
[Configuration](#configuration); set `operaton.extensions.__KIND__.__NAME__.enabled=false` to switch it off.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.__KIND__.__NAME__</groupId>
  <artifactId>__NAME__-__KIND__-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

TODO: shared engine / distribution (`lib/` folder and `bpm-platform.xml`), if supported.

## Usage

TODO: the BPMN and/or Java snippets for the main use cases.

## Configuration

| Property | Default | Meaning |
|---|---|---|
| `operaton.extensions.__KIND__.__NAME__.enabled` | `true` | Whether the Spring Boot auto-configuration is active. |
| `operaton.extensions.__KIND__.__NAME__.…` | | TODO |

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
cd __KINDS__/__NAME__   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

TODO: design notes, sources and attribution (if any code is ported), known limitations.

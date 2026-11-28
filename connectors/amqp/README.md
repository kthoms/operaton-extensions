# AMQP connector

TODO one paragraph: what it does and for whom.

## When to use

TODO: the problems it solves; when NOT to use it and what to use instead.

## Installation

Maven (embedded engine or Spring Boot):

```xml
<dependency>
  <groupId>org.operaton.extensions</groupId>
  <artifactId>operaton-connector-amqp</artifactId>
  <version>VERSION</version>
</dependency>
```

TODO: registration (Spring Boot auto-configuration / process engine plugin / shared engine).

## Usage

TODO: the BPMN and/or Java snippets for the main use cases.

## Configuration

| Property | Default | Meaning |
|---|---|---|
| `operaton.extensions.connector.amqp.…` | | TODO |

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
./mvnw -B -pl connectors/amqp -amd verify
```

TODO: design notes, sources and attribution (if any code is ported), known limitations.

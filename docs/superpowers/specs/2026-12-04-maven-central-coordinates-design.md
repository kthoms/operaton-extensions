# Maven Central coordinates and Java packages

Status: awaiting approval. Date: 2026-12-04.

## Intent

Extensions are published to Maven Central, where the only verified namespace is
`io.github.kthoms`. Every groupId must therefore sit under it. The Java base package follows the
groupId, so a coordinate and its package read the same.

## Goals

- All released and aggregating groupIds are under `io.github.kthoms.operaton`.
- Each Java extension's base package equals its groupId with dashes removed.
- Nothing from the engine's own namespaces (`org.operaton.bpm`, `org.operaton.spin`,
  `org.operaton.connect`) is touched.
- The build, the structure check, the templates and the docs agree on the new scheme.

## Non-goals

- Central publishing setup (POM metadata, signing, sources and javadoc jars, JReleaser deploy
  config). Separate change, builds on this one.
- Changing artifactIds, folders, tag names or versions.
- Keeping the old package as an alias. Accepted by the user: a later ownership change is a
  breaking change for users.

## Decided (by the user)

- Scheme A, the prefix swap, with the artifactId unchanged.
- The base package matches the groupId.

## Approaches considered

- **A. Prefix swap** (chosen): `org.operaton.<kind>.<name>` becomes
  `io.github.kthoms.operaton.<kind>.<name>`; artifactIds stay.
- **B. One groupId** `io.github.kthoms.operaton` with renamed artifactIds: shortest, but renames
  every artifact and loses the per-extension group.
- **C. One group per kind** (`...operaton.connectors`): fewer groups, same artifactIds, but
  groups no longer map to one extension.

## The new scheme

| Item | Old | New |
|---|---|---|
| Extension groupId | `org.operaton.connector.kafka` | `io.github.kthoms.operaton.connector.kafka` |
| Parent and aggregators | `org.operaton.extensions` | `io.github.kthoms.operaton.extensions` |
| Compatibility pins | `org.operaton.extensions.compatibility` | `io.github.kthoms.operaton.extensions.compatibility` |
| Java package | `org.operaton.extensions.connector.kafka` | `io.github.kthoms.operaton.connector.kafka` |
| Package, dashed name | `org.operaton.extensions.plugin.historykafka` | `io.github.kthoms.operaton.plugin.historykafka` |

Package rule: groupId, dashes removed (`history-kafka` becomes `historykafka`, as today).

## Size of the change (measured)

835 Java files and 124 `org/operaton/extensions` source directories (to `git mv`); 28 `pom.xml`;
18 `AutoConfiguration.imports` and 9 `ConnectorProvider` service files (class names inside);
22 READMEs, 2 NOTICE files, 14 BPMN/XML resources and test configs with class names;
`tools/extension-template` (`__KIND__`/`__PKG__` tokens), `check-structure.sh`,
`docs/conventions/module-structure.md`, `examples.md`, `documentation.md`,
`repository-design.md`, `CLAUDE.md` (Project Rules, Maven coordinates), `tools/new-extension.sh`.

## Calls made by me (not the user's)

- The property prefix `operaton.extensions.<kind>.<name>.` stays. It is a configuration key, not
  a Java or Maven name; changing it breaks users' config for no Central need. 98 files stay as is.
- The SPI service file *names* (`org.operaton.connect.spi.ConnectorProvider`) stay: they name the
  engine's interface. Only the implementation class names inside change.
- Wire and event values that name engine concepts stay: the history-kafka CloudEvents type prefix `org.operaton.history.` (`EventSerializer.java`) is a payload value, not a Java name.
- The OpenTelemetry `instrumentationScopeName` default and the bare logger root `org.operaton.extensions` are rewritten by meaning: to `io.github.kthoms.operaton.opentelemetry-tracing` and `io.github.kthoms.operaton` (the scope name is runtime-visible; nothing was released).
- The old `org.operaton.extensions` string is rewritten only where it is this repository's own
  package or groupId, never by blind replace: `org.operaton.bpm`, `.spin`, `.connect` are untouched.

## Verification

- A full build and test run of every extension against every declared Operaton minor (the change
  touches the shared parent, so the whole reactor is in scope).
- Grep invariants after the rewrite: no `org.operaton.extensions` and no
  `org.operaton.(connector|plugin)` left in sources, resources, poms, docs or templates; every
  `src/main/java` tree sits under the path equal to its groupId; every class named in an imports
  or service file exists.
- `check-structure.sh` updated to enforce the new groupId and package rule (an update to an
  existing check, not a new guard). The template generates a module that passes it.

## Left to the builder

Order of the mechanical steps, whether to script the rewrite or use the IDE refactoring, and
how to split into commits. Work happens in a new worktree off `develop`; the current checkout is
a Dependabot branch and is not used.

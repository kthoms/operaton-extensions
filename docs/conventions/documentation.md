# Documentation

## Extension README

Every extension has a `README.md` with exactly these level-2 headings, in this order. A CI script
(`.github/scripts/check-structure.sh`) enforces them. Add more content as level-3 headings under
these; do not add other level-2 headings — with one exception: a plugin's `## Internal API`
(`DOC-15`), which is its own level-2 section, last in the file, after `## Development` and its
subsections (not a subsection of Development; it documents the plugin's internal-API use, not its
design decisions).

```markdown
# <Extension name>

One sentence: what it does (same as the POM description).

## When to use
## Installation
## Usage
## Configuration
## Compatibility
## Example
## Development
## Internal API    <!-- plugins only; last section, see DOC-15 -->
```

| Section | Content |
|---|---|
| When to use | The problem it solves, when to choose it, and when not (alternatives, limits). |
| Installation | Maven coordinates for each way of using it, see below. |
| Usage | How to enable it and use it from a process model; minimal BPMN/Java snippets. |
| Configuration | Every property: name, type, default, meaning, in a table. Plugin properties and, if there is a starter, `operaton.extensions.<kind>.<name>.*`. |
| Compatibility | The table of verified Operaton minors, see below. |
| Example | What `example/` demonstrates and how to run it, from the extension's root with its own `./mvnw` ([examples.md](examples.md#run-commands)). |
| Development | How to build and test this extension, how to run against another Operaton version, design notes, and the sources of ported code (see [licensing-and-attribution.md](licensing-and-attribution.md)). |
| Internal API | Plugins only: every internal type the production code uses, see below. |

### Installation

Give all applicable variants, with the version as `<version>`. Until the first release, write the
placeholder `VERSION` in the `<version>` of the extension's own `<dependency>` blocks; the release
replaces it, and every later release updates those blocks and the `<artifactId>-<version>.jar` names in
the extension's Markdown files (`CHANGELOG.md` excluded) by itself. A Maven extension's documentation
needs at least one `<dependency>` block of its own, or the release fails:

For clients, give the registry install command instead (`npm install`, `pip install`,
`go get`, `cargo add`, `dotnet add package`, `composer require`, `gem install` or the `Gemfile` line; Bash: the `curl` command that fetches `operaton-etc.sh` from the release tag).

Variants for Java extensions:

- **Plain engine**: the artifact dependency, and how to register the plugin
  (`processEnginePlugins` in the engine configuration).
- **Spring Boot**: the starter dependency (if there is one) and the properties to set.
- **Shared engine / distribution**: where to put the jar (for example `lib/`) and the
  `bpm-platform.xml` or configuration entry.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.kafka</groupId>
  <artifactId>kafka-connector</artifactId>
  <version>1.0.0</version>
</dependency>
```

### Compatibility

The table is generated from the `compatibility` list in `extension.yml` (`operatonVersion` must
agree with it), never written from
memory. Format:

| Operaton | Verified with |
|---|---|
| 2.2 | 2.2.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |

The older two-column form `Operaton | Verified` with `yes` is accepted. Only minors listed in `compatibility` appear. How they are verified:
[compatibility.md](compatibility.md).

### Internal API

For a plugin, `## Internal API` is the README's last section, as
[internal-api.md](internal-api.md#documenting) describes (`DOC-15`).

## Further documents

Put them in the extension's `docs/` folder and link them from the README:

| File | Content |
|---|---|
| `docs/user-guide.md` | Longer usage material, recipes, troubleshooting |
| `docs/developer-notes.md` | Internals, extension points, how to debug |
| `docs/design-decisions.md` | Decisions with context and consequences, newest first |

## Catalog entry rule

Every extension has exactly one row in [the catalog in the README](../../README.md#extension-catalog). The tables are **generated** from
`extension.yml` (`title`, `shortDescription`, `compatibility`, `status`, and the released version in
`coordinates`): run `tools/generate-catalog.py` in the pull request that adds an extension or changes one
of those fields, and commit the result. The Status column shows the released version, with " - Incubating"
below 1.0 and " - Deprecated" for a deprecated extension, or the status (for example "Incubating") while
the extension has not been released; the release
scripts update it, never a contributor. CI runs
`tools/generate-catalog.py --check` and fails when the catalog is out of date. Status is `incubating`,
`stable` or `deprecated`. The [backlog](../backlog.md) is written by hand; remove an idea when it is built.

## Style

Plain, precise English; no marketing wording. Tables where they help. State each rule once and link
to it. Link with relative paths.

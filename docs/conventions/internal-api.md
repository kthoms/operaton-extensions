# Internal API of the Operaton engine

Types under `org.operaton.bpm.engine.impl`, `org.operaton.bpm.container.impl` and the other `impl`
packages of Operaton are not public API. They can change or disappear in any minor, which is why
the compatibility matrix exists ([compatibility.md](compatibility.md)). The rules here keep their
use small, visible and agreed.

## Rules

1. **Avoid internal API.** A solution that uses only public API is always preferred, even when it
   is longer or less convenient. Internal API is less desirable by definition.
2. **Ask before each new use.** Before a plugin's **production code** (`src/main`) uses an internal
   type that is not on the [whitelist](#whitelist), the author (human or agent) asks the maintainer
   whether the type should be whitelisted. The question names the type, what it is needed for and
   which public API was considered and why it does not do. In an agent session the maintainer is
   the user, so the agent asks inline and waits; no agent whitelists a type on its own.
3. **A whitelisted type needs no question.** Once the maintainer approved a type and it is on the
   list, every plugin may use it without asking again, within the scope stated on its row. A
   refusal is recorded too, under [Declined](#declined), so the question is not asked twice.
4. **Document every use.** Each plugin lists the internal types its production code uses in its
   README (see [Documenting](#documenting)), whitelisted or not.
5. **Isolate it.** Internal API is confined to as few classes as possible, so a failing minor has
   one place to fix (`CODE-10`), and every use is covered by engine tests on all declared minors
   (`TEST-2`).

**Scope: the plugin's own shipped code only.** These rules, `CODE-13` and `DOC-15`, cover the
plugin module's `src/main` — the code that ships in the plugin's own artifact and that another
team's engine runs. They do not cover:
- `src/test`: test code commonly needs `ProcessEngineConfigurationImpl` and similar types to
  assemble an embedded engine for testing; that is normal test-harness code, not the plugin's
  shipped behaviour. A type used only in `src/test` is not listed in the README's `### Internal
  API` section and is not covered by the `CODE-13` grep.
- `example/src/main`: the example is a runnable demo, not part of what a consumer depends on. A
  plugin's README may still note an example-only use for transparency (labelled
  `(example/src/main only)`), but it is not required and does not block `CODE-13`.

**How a use is found, not only its imports.** `DOC-15` lists every internal type the plugin's
`src/main` actually uses, however it is referenced: an `import`, a fully-qualified name used inline
(no import — common when the name collides with another import, or appears only once), or a class
name given as a string to reflection (`Class.forName`, matching a command's simple or full class
name). The `CODE-13` grep (below) only catches the first kind; the other two are checked by eye
during review, as the `grep` note under [Documenting](#documenting) says.

**Existing use, at the time of writing.** The two rules are enforced differently going forward.
`CODE-13` ("ask before each new use") is prospective only: the next PR that touches a plugin's
existing internal-API use asks about it then, and it is not applied retroactively to the 26 plugins
in the repository today. `DOC-15` ("document every use") has no such grandfathering — a plugin's
README documents its full, current internal-API surface whenever `DOC-15` is checked, whitelisted
or not, old or new. See [Whitelist](#whitelist) for which of the existing non-whitelisted uses
`CODE-13`'s prospective-only enforcement leaves open.

Requirement IDs: `CODE-13` and `DOC-15` in [extension-guidelines.md](extension-guidelines.md).

## Documenting

The plugin README has its own top-level section `## Internal API`, the last section in the file
(after `## Development` and its subsections). It is a table with one row per internal type (or
per package where a family of types is used together):

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.util.ClockUtil` | reads the engine clock so tests can freeze time | none: `ProcessEngineConfiguration` exposes no clock | no (not yet asked) |

A plugin that uses no internal type in `src/main` says so in one sentence ("The plugin uses public
API only."). The section is checked against the code with
`grep -rnE "import (static )?org\.operaton\.[a-z.]*\.impl\." <plugin>/*/src/main --include='*.java'`
— this catches an `import` only. An inline fully-qualified reference with no `import` line, or a
class name given as a string to `Class.forName` or matched against a command's name, is not caught
by the grep; the reviewer checks for these by eye (grep the plugin's source for the bare package
prefix, e.g. `org.operaton.*.impl`, without the `import` anchor, and read what each hit does) and
adds a row for any genuine use the import-only grep missed.

## Whitelist

Types the maintainer approved for use by every plugin without asking. Add a row only after the
maintainer said yes, in the same pull request that first needs the type.

| Type | Why it is allowed | Approved |
|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | `CODE-6` requires every plugin class to extend it; there is no public base class to extend instead | pre-approved: no alternative, mandated by `CODE-6` |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the plugin interface registered through `processEnginePlugins` (`CODE-6`); there is no public interface to register instead | pre-approved: no alternative, mandated by `CODE-6` |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | the parameter type of the plugin lifecycle hooks (`preInit`, `postInit`, `postProcessEngineBuild`), and general use by the plugin from then on (stored as a field and read or called later: command executor, history level, managers and other configuration it exposes) — this is the established, repository-wide pattern, not a one-off | pre-approved: no alternative, mandated by `CODE-6` |
| `org.operaton.bpm.engine.impl.el.ExpressionManager` | registering an expression function (`addFunction`) | Approved: maintainer, 2026-12-23, #267, scope: registering expression functions (feature-flags) |
| `org.operaton.bpm.engine.impl.context.Context` | a static expression function reaches the engine configuration and the current execution of the running command | Approved: maintainer, 2026-12-23, #267, scope: registering expression functions (feature-flags) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | the current execution handed to the function, to read the business key, ids, tenant and variables | Approved: maintainer, 2026-12-23, #267, scope: registering expression functions (feature-flags) |
| `org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin` | finding a plugin instance in the engine's plugin list: the Spring Boot starter registers plugin beans inside it, so a lookup unwraps `getPlugins()` | Approved: maintainer, 2026-12-23, #267, scope: finding a plugin instance in the engine's plugin list (feature-flags) |
| any type under `org.operaton.bpm.**.impl` | `*-bridge` plugins only: a bridge backs the mirrored platform's internal types, which extensions subclass, with Operaton's | Approved: maintainer, 2026-12-23, #377, scope: `*-bridge` plugins only, each use listed per package in the bridge README |

The first three are the mechanism `CODE-6` itself requires, not a discretionary choice between
internal and public API, so they needed no separate maintainer sign-off. The `*-bridge` row is a
scoped, maintainer-approved exception: only the `*-bridge` plugins (for example
`plugins/cibseven-bridge`) may use any Operaton `impl` type, and each one is still listed per package
in the bridge README's `## Internal API`.

Every other `impl` type used by one of the 26 plugins in the repository at the time of writing
(`ClockUtil`, `CommandContext`, `JobHandler`, `HistoryEventHandler`, the business-calendar types and
others — 24 of the 26 plugins import at least one) is **not** whitelisted yet. Per "Existing use"
above, these are grandfathered: the next change to one of those plugins that touches such a use
asks the maintainer about it then.

## Declined

Types the maintainer refused. A plugin does not use them; the public alternative named in the
refusal is used instead.

| Type | Reason | Public alternative |
|---|---|---|
| `org.operaton.bpm.engine.impl.scripting.engine.ScriptingEngines` | script engines are registered declaratively, not by driving the engine's internal registry | `META-INF/services/javax.script.ScriptEngineFactory` (`ServiceLoader`) |

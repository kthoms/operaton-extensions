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

**Scope: production code only.** These rules, `CODE-13` and `DOC-15`, cover `src/main`. Test code
commonly needs `ProcessEngineConfigurationImpl` and similar types to assemble an embedded engine for
testing; that is normal test-harness code, not the plugin's shipped behaviour, and is out of scope
here. A type used only in `src/test` is not listed in the README's `### Internal API` section and
is not covered by the `CODE-13` grep.

**Existing use, at the time of writing.** `CODE-13` and `DOC-15` are enforced going forward: the
next PR that touches a plugin's existing internal-API use asks about it then. They are not applied
retroactively to the 26 plugins in the repository today — see [Whitelist](#whitelist) for which of
their existing non-whitelisted uses that leaves open.

Requirement IDs: `CODE-13` and `DOC-15` in [extension-guidelines.md](extension-guidelines.md).

## Documenting

The plugin README has a subsection `### Internal API` under `## Compatibility`. It is a table with
one row per internal type (or per package where a family of types is used together):

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.util.ClockUtil` | reads the engine clock so tests can freeze time | none: `ProcessEngineConfiguration` exposes no clock | no (not yet asked) |

A plugin that uses no internal type in `src/main` says so in one sentence ("The plugin uses public
API only."). The section is checked against the code with
`grep -rnE "import (static )?org\.operaton\.[a-z.]*\.impl\." <plugin>/*/src/main --include='*.java'`
(an import only: a fully qualified inline reference with no `import` line is not caught and is
checked by eye).

## Whitelist

Types the maintainer approved for use by every plugin without asking. Add a row only after the
maintainer said yes, in the same pull request that first needs the type.

| Type | Why it is allowed | Approved |
|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | `CODE-6` requires every plugin class to extend it; there is no public base class to extend instead | pre-approved: no alternative, mandated by `CODE-6` |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the plugin interface registered through `processEnginePlugins` (`CODE-6`); there is no public interface to register instead | pre-approved: no alternative, mandated by `CODE-6` |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | the parameter type of the plugin lifecycle hooks (`preInit`, `postInit`, `postProcessEngineBuild`); scoped to reading/writing those hooks' parameter, not a general license to use the type elsewhere | pre-approved: no alternative, mandated by `CODE-6` |

These three are the mechanism `CODE-6` itself requires, not a discretionary choice between
internal and public API, so they needed no separate maintainer sign-off.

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

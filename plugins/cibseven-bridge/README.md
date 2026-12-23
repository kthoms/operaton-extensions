# Bridge for CIB seven extensions

Lets the released Java extensions of the CIB seven Community Hub run unchanged on Operaton 2.x: the bridge
jars contain the CIB seven engine API, implemented over Operaton, and a process engine plugin that runs the
foreign plugins and delegates.

> **Under construction** (issue [#377](https://github.com/kthoms/operaton-extensions/issues/377)): the module
> skeleton exists, the runtime does not. Nothing is verified yet and no compatibility is claimed.

Not affiliated with, endorsed or sponsored by CIB software GmbH. CIB seven and Camunda are trademarks of their
respective owners, named only to describe compatibility.

## When to use

Under construction. Planned: when a process application depends on a CIB seven Community Hub extension
(mail, keycloak, reactor, bpm-data, mockito, process-test-coverage, platform-scenario, jgiven) that has no
Operaton counterpart. Where an Operaton extension of this repository covers the need, use that one instead.

## Installation

Under construction: no artifact is released yet. The coordinates will be:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.cibseven-bridge</groupId>
  <artifactId>cibseven-bridge-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

The Spring Boot starter is `cibseven-bridge-plugin-spring-boot-starter`, with the same groupId.

## Usage

Under construction.

## Configuration

Under construction: the properties arrive with the runtime.

## Compatibility

Under construction. No CIB seven extension and no Operaton minor is verified yet; the claim, with the
extension versions and the check date, is written here when the verification modules pass on every declared
minor (2.0, 2.1, 2.2).

## Example

[`example/`](example/): under construction.

## Development

```bash
cd plugins/cibseven-bridge   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

Modules (the folder is the artifactId):

| Module | Released | Contains |
|---|---|---|
| `cibseven-bridge-plugin` | yes | the CIB seven engine API over Operaton, the engine plugin |
| `cibseven-bridge-plugin-connect` | yes | CIB seven connect support |
| `cibseven-bridge-plugin-spring` | yes | Spring support |
| `cibseven-bridge-plugin-spring-boot-starter` | yes | auto-configuration and property binding only |
| `cibseven-bridge-plugin-test` | yes | CIB seven test helper support |
| `cibseven-bridge-plugin-verification`, `-verification-mail`, `-data`, `-scenario`, `-reactor`, `-coverage`, `-keycloak` | no | test-only: one module per extension family, so their auto-configurations, service entries and static registries never share a classpath |
| `example` | no | runnable example |

The foreign engine (`org.cibseven.bpm:cibseven-engine*`, `cibseven-bpm-junit5`, `org.cibseven.bpm.springboot:*`)
is banned from every module but the verification modules by the Enforcer rule `ban-foreign-engine`, and
each released module's `NoForeignEngineOnClasspathTest` checks the test classpath on every build.

The `## Internal API` list below is derived mechanically: a `grep` for `org.operaton.**.impl.*` type names over the
core module's `src/main/java` and `src/main/generated` (the command is in that section).

### Sources and attribution

The API declarations derive from CIB seven 2.2.0 (tag `v2.2.0`, Apache-2.0); see [NOTICE](NOTICE). The CIB seven
version is mirrored in `cibseven.version` of the aggregator POM; Dependabot ignores `org.cibseven.*` because
the mirrored and the verified versions are pinned facts, changed only by regenerating and re-verifying.

### Convention exceptions

Facade types live in the foreign packages (`org.cibseven.**`) inside the bridge jars, a second package root
beside `io.github.kthoms.operaton.plugin.cibsevenbridge`
([module-structure.md](../../docs/conventions/module-structure.md)). Any Operaton `impl` type may be used, as
whitelisted for `*-bridge` plugins in [internal-api.md](../../docs/conventions/internal-api.md).

## Internal API

The Operaton `impl` types production code uses (hand-written and generated, in `cibseven-bridge-plugin`), per
package. Almost all appear because the CIB seven API itself declares them (callbacks such as `ProcessEnginePlugin`,
`BpmnParseListener`, `CommandContext`, the parse model): the bridge pairs each with Operaton's. The hand-written
code adds `BuiltinExceptionCode` (the default error code), `EnsureUtil` (the `BpmnError` setters) and the typed value
implementations (file and object values keep their state).

- `org.operaton.bpm.engine.impl.bpmn.parser`: `BpmnParseListener`
- `org.operaton.bpm.engine.impl.cfg`: `ProcessEngineConfigurationImpl`, `ProcessEnginePlugin`
- `org.operaton.bpm.engine.impl.cmmn.model`: `CmmnActivity`, `CmmnCaseDefinition`, `CmmnSentryDeclaration`
- `org.operaton.bpm.engine.impl.cmmn.transformer`: `CmmnTransformListener`
- `org.operaton.bpm.engine.impl.core.variable.mapping`: `IoMapping`
- `org.operaton.bpm.engine.impl.errorcode`: `BuiltinExceptionCode`
- `org.operaton.bpm.engine.impl.event`: `EventHandler`
- `org.operaton.bpm.engine.impl.identity`: `Authentication`, `ReadOnlyIdentityProvider`
- `org.operaton.bpm.engine.impl.interceptor`: `Command`, `CommandContext`, `Session`, `SessionFactory`
- `org.operaton.bpm.engine.impl.persistence.entity`: `EventSubscriptionEntity`, `ProcessDefinitionEntity`
- `org.operaton.bpm.engine.impl.pvm.process`: `ActivityImpl`, `ScopeImpl`, `TransitionImpl`
- `org.operaton.bpm.engine.impl.util`: `EnsureUtil`
- `org.operaton.bpm.engine.impl.util.xml`: `Element`
- `org.operaton.bpm.engine.impl.variable`: `VariableDeclaration`
- `org.operaton.bpm.engine.variable.impl.value`: `FileValueImpl`, `ObjectValueImpl`
- `org.operaton.bpm.model.cmmn.impl.instance`: `CasePlanModel`

The list is derived from the code, not kept by hand: from `plugins/cibseven-bridge`, run

```bash
grep -rhoE "org\.operaton\.[a-z0-9_.]*\.impl(\.[a-z0-9_]+)*\.[A-Z][A-Za-z0-9_]*" \
  cibseven-bridge-plugin/src/main/java cibseven-bridge-plugin/src/main/generated | sort -u
```

and update this section when its output changes (after regenerating, or when hand-written code uses a new type).

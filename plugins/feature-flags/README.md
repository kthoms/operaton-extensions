# Feature flags plugin

Adds a flag() expression function backed by OpenFeature so process models can branch on feature flags.

## When to use

You roll out a change gradually (a new pricing model, a new approval path) and want the process model to follow your flag service instead of a redeployment: `${flag('new-pricing', false)}` in a gateway condition routes by the flag, per process instance. The plugin speaks the vendor-neutral [OpenFeature](https://openfeature.dev) API, so flagd, LaunchDarkly, Unleash, Flagsmith and any other OpenFeature provider work unchanged.

- The type of the default selects the flag type: boolean, string, number, or object (a map or list).
- Targeting: the business key is the targeting key; process definition key and id, process instance id, tenant id and the process variables you name are attributes of the evaluation context.
- Each engine has its own OpenFeature client in its own domain, so engines of one JVM can use different providers; nothing is set on the global default provider.
- Installing the plugin changes nothing until a model calls `flag()`.

Not covered: flag management and the providers themselves (use your flag service); evaluating a flag outside an engine command (it fails); caching (the provider decides); updates of a flag while an expression is being evaluated are the provider's concern.

**Deliberate exception to "fail loudly".** A flag that cannot be evaluated (unknown key, value of another type, provider error, provider not ready) returns the default you wrote in the model and logs one `WARN` with the cause (logger `io.github.kthoms.operaton.plugin.featureflags.FlagLogHook`). This is what the use case asks for: a flag service that is down must not stop your processes. Everything that is a mistake in the model or the configuration still fails: a blank key, a missing or unsupported default, a context variable OpenFeature cannot carry, no provider at engine start, an engine without the plugin.

## Installation

Plain engine (Operaton stays `provided`; the artifact brings the OpenFeature SDK, `dev.openfeature:sdk`, Apache-2.0):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.feature-flags</groupId>
  <artifactId>feature-flags-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
FeatureFlagsPlugin plugin = new FeatureFlagsPlugin();
plugin.setProvider(myFeatureProvider);            // or bind it yourself, see below
plugin.setContextVariables(List.of("country"));   // optional
configuration.getProcessEnginePlugins().add(plugin);
```

Provider selection belongs to the application. Either hand a provider to the plugin (`setProvider`, bound to the plugin's domain when the engine starts) or bind one to the domain yourself before the engine starts:

```java
OpenFeatureAPI.getInstance().setProviderAndWait("operaton", myFeatureProvider);   // the plugin's default domain
```

Without a provider for the domain the engine refuses to start.

Spring Boot (off by default, set `operaton.extensions.plugin.feature-flags.enabled=true`; a single `FeatureProvider` bean is bound to the plugin's domain):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.feature-flags</groupId>
  <artifactId>feature-flags-plugin-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

The auto-configuration is opt-in because the engine refuses to start without a provider, and a plugin that evaluates expressions should not appear by classpath accident (`SEC-7`).

Shared engine or distribution: put `feature-flags-plugin-VERSION.jar`, the `sdk` jar and your provider's jar into the container's `lib/` and add to `bpm-platform.xml`:

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.featureflags.FeatureFlagsPlugin</class>
  <properties>
    <property name="domain">operaton</property>
    <property name="providerClass">com.example.MyFeatureProvider</property>
    <property name="contextVariablesText">country,customerTier</property>
  </properties>
</plugin>
```

`providerClass` names a `FeatureProvider` with a public no-argument constructor.

## Usage

```xml
<exclusiveGateway id="newPricingEnabled" default="legacyFlow"/>
<sequenceFlow id="newFlow" sourceRef="newPricingEnabled" targetRef="priceWithNewModel">
  <conditionExpression xsi:type="tFormalExpression">${flag('new-pricing', false)}</conditionExpression>
</sequenceFlow>
```

`flag(key, default)` works in every expression: conditions, `operaton:assignee`, input/output mappings, listeners.

| Default | Flag type | Result |
|---|---|---|
| `true`, `false` | boolean | `Boolean` |
| `'text'` | string | `String` |
| `10`, `0` (an integer) | number (32-bit integer; the JUEL literal is a `Long`, so is the result) | `Long` |
| `0.25` | number (double) | `Double` |
| a `Map` or `List` | object | `Map` or `List` of the nested values |

JUEL has no map or list literals: an object default comes from a variable or a bean (`${flag('rollout', defaults).percent}`).

An integer default outside the 32-bit range is refused; write it with a decimal (`5000000000.0`). The default may not be `null`.

### Evaluation context

| Attribute | Value |
|---|---|
| targeting key | the process business key (none when the instance has none) |
| `businessKey`, `processDefinitionKey`, `processDefinitionId`, `processInstanceId`, `tenantId` | of the current execution, when set |
| each name in `contextVariables` | the process variable of that name, when it exists; unset variables are left out of the context (the provider's rule decides what a missing attribute means) |

A variable can carry boolean, string, integer, long, decimal, date, map or list values (maps with text keys); any other type fails the command with the variable named. Variables are read from the execution the expression runs in, including parent scopes. Outside an execution (no process instance) the context is empty.

## Configuration

Plugin properties (setters of `FeatureFlagsPlugin`; text-only variants for `bpm-platform.xml`):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `domain` | text | `operaton` | OpenFeature domain of the engine's client. Engines that use different providers need different domains; binding another provider to a domain that has one fails the engine start. |
| `provider` | `FeatureProvider` | none | Provider to bind to the domain at engine start. |
| `providerClass` | class name | none | Same, instantiated with the no-argument constructor; not together with `provider`. |
| `contextVariables` / `contextVariablesText` | list / comma separated text | none | Process variables that become context attributes. Names must not be blank or one of the attributes above. |

Spring Boot (`operaton.extensions.plugin.feature-flags.*`):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `false` | Registers the plugin; only the value `true` switches it on. |
| `domain` | text | `operaton` | Same as `domain`. |
| `context-variables` | list | none | Same as `contextVariables`. |

The provider is the single `FeatureProvider` bean, if there is one; several beans fail the context start.

Lifecycle: the provider belongs to the application. The plugin never shuts it down; call `OpenFeatureAPI.getInstance().shutdown()` when the application ends.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a shop prices orders with a new model for customers in Germany first; the gateway follows the OpenFeature flag `new-pricing`, targeted by the process variable `country`, configured through the Spring Boot starter and run against PostgreSQL. From the extension's root: `cd plugins/feature-flags`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify`.

## Development

```bash
cd plugins/feature-flags   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl feature-flags-plugin,feature-flags-plugin-spring-boot-starter -am verify -Doperaton.version=2.1.6   # another minor
```

The engine tests (`FlagFunctionTest`, `FlagContextTest`, `FlagFailureTest`) run embedded engines on H2 with OpenFeature's `InMemoryProvider`: a gateway routed by every flag type, targeting by business key, tenant, process attributes and variables, provider errors, unknown flags and type mismatches (default plus `WARN` with the cause), two engines in one JVM with different providers, an engine without the plugin, and invalid configuration.

### Design notes and best-guess decisions

- **Registration.** `flag` is added to the engine's expression manager in `postInit`: the engine creates its expression manager in `init()`, which runs between `preInit` and `postInit` (`ProcessEngineConfigurationImpl#init`, checked in the sources of 2.0.0 and 2.2.2).
- **One static function, one engine each.** A JUEL function is a static method, so it cannot hold per-engine state. It takes the engine configuration that the engine puts on the thread while a command runs (`Context`), scans its plugin list for the `FeatureFlagsPlugin` (unwrapping `CompositeProcessEnginePlugin`, in which the Spring Boot starter's registration arrives) and uses the evaluator that plugin instance holds. There is no static state and nothing is cached; the scan of a short list is cheap. A plugin instance serves one engine, and registering it twice in one configuration fails the engine start.
- **Domain, not the global provider.** The client comes from `OpenFeatureAPI.getClient(domain)`; the global default provider is never set. If the application bound no provider to the domain, a global default provider is used by OpenFeature's own rules, so the engine starts only when some provider is reachable for the domain.
- **Fallback.** The OpenFeature SDK returns the default on every failure. An error hook logs one `WARN` per failed evaluation with the cause; `ERROR` is not used because the engine continues by design.
- **Number flags** use OpenFeature's 32-bit integer and double evaluations; the type of the default picks one.
- **Unset context variables** are omitted, not sent as null.
- **Opt-in starter**, see Installation.
- **Provider bound by the plugin** stays bound after the engine closes; the application owns it.

### Sources and attribution

Fresh implementation; no code is ported. Dependencies: `dev.openfeature:sdk` 1.23.0 (Apache-2.0).

### Limitations

- `flag()` needs a running engine command (any process start, job or task call); in a unit test of an expression without an engine it fails with a message that says so. Mitigation: test with an embedded engine as the plugin's own tests do.
- JUEL has no map or list literals, so an object flag's default comes from a variable or a bean.
- Long integer flags beyond 32 bits are not supported by OpenFeature's integer evaluation; use a double flag.

## Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `FeatureFlagsPlugin` | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the `preInit` and `postInit` hooks; `EngineBinding` reads its expression manager and its plugin list | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | element type of the engine's plugin list that `EngineBinding` scans | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.el.ExpressionManager` | `EngineBinding` registers the function `flag` with `addFunction` | none: the public API cannot register an expression function | yes (#267, scope: registering expression functions) |
| `org.operaton.bpm.engine.impl.context.Context` | `EngineBinding.flag` reads the engine configuration and the execution of the running command; it also calls `getCoreExecutionContext().getExecution()`, which return types of the engine's execution-context classes that the code never names | none: a static function has no other way to reach the engine and the execution | yes (#267, scope: registering expression functions) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | `EngineBinding` narrows the current execution to it (`instanceof`) and hands it on as a `DelegateExecution` | none: the public API does not expose the executing execution to a function | yes (#267, scope: registering expression functions) |
| `org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin` | `EngineBinding` unwraps it (`getPlugins()`) to find the `FeatureFlagsPlugin` in the engine's plugin list | none: the public API has no plugin list accessor | yes (#267, scope: finding a plugin instance in the engine's plugin list) |

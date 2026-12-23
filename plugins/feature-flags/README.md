# Feature flags plugin

Adds a flag() expression function backed by OpenFeature so process models can branch on feature flags.

## When to use

You roll out a change gradually (a new pricing model, a new approval path) and want the process model to follow your flag service instead of a redeployment: `${flag('new-pricing', false)}` in a gateway condition routes by the flag, per process instance. The plugin speaks the vendor-neutral [OpenFeature](https://openfeature.dev) API, so flagd, LaunchDarkly, Unleash, Flagsmith and any other OpenFeature provider work unchanged (the tests use the SDK's `InMemoryProvider`).

- The type of the default selects the flag type: boolean, string, number, or object (a map or list).
- Targeting: the business key is the targeting key; process definition key and id, process instance id, tenant id and the process variables you name are attributes of the evaluation context.
- Each engine has its own OpenFeature client in its own domain, so engines of one JVM can use different providers; the plugin never sets the global default provider.
- Installing the plugin changes nothing until a model calls `flag()`.

Not covered: flag management and the providers themselves (use your flag service); evaluating a flag outside an engine command (it fails); caching (the provider decides); updates of a flag while an expression is being evaluated are the provider's concern.

**Start time.** A provider handed to the plugin (`setProvider`, `providerClass`, the Spring Boot starter's bean) is awaited with `setProviderAndWait` and must initialize at engine start, or the engine refuses to start (`feature-flags: the OpenFeature provider for domain '<domain>' failed to initialize`). A provider the application binds itself (`OpenFeatureAPI.setProvider(domain, provider)` in its own code) is not awaited by the plugin: the engine starts, and evaluations fall back to the default with a `WARN` (cause: "provider not yet initialized") until the provider is ready; a provider whose initialization fails stays in that state, so its evaluations keep falling back with the same `WARN` (both tested in `FlagFailureTest`). That is the remedy for "start even when the flag service is down".

**Deliberate exception to "fail loudly".** A flag that cannot be evaluated (unknown key, value of another type, provider error, provider not yet initialized or failed to initialize) returns the default you wrote in the model and logs one `WARN` with the cause (logger `io.github.kthoms.operaton.plugin.featureflags.FlagLogHook`). This is what the use case asks for: a flag service that is down must not stop your processes while they run (evaluation time). Everything that is a mistake in the model or the configuration still fails: a blank key, a missing or unsupported default, a context variable OpenFeature cannot carry, no provider at engine start, an engine without the plugin.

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

If neither the plugin nor the application binds a provider to the domain, OpenFeature's own rule applies: the domain uses the global default provider (`OpenFeatureAPI.getInstance().setProviderAndWait(provider)`), if the application has set one. The engine refuses to start only when neither the domain nor the global default has a provider.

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

Limits and failures: a map or list (a default, a context variable, a value the provider returns) may be nested at most 64 levels deep; a self-containing map is refused the same way. Your own default or variable beyond the limit fails the command with a `ProcessEngineException` naming it. A value the *provider* returns beyond the limit is a provider error: the default is used and one WARN is logged. The WARN of any failed evaluation names the flag key, the error code and the cause's class and message, never the default or a variable value; the stack trace is logged at DEBUG. The provider of one JVM is bound under a lock: two engines that bind different providers to one domain at the same time cannot both succeed, the later one fails to start. `providerClass` is loaded without initializing it and initialized only once it is a `FeatureProvider`.

An integer default outside the 32-bit range is refused; write it with a decimal (`5000000000.0`). The default may not be `null`.

### Evaluation context

| Attribute | Value |
|---|---|
| targeting key | the process business key (none when the instance has none) |
| `businessKey`, `processDefinitionKey`, `processDefinitionId`, `processInstanceId`, `tenantId` | of the current execution, when set |
| each name in `contextVariables` | the process variable of that name, when it exists; unset variables are left out of the context (the provider's rule decides what a missing attribute means) |

> **Data protection.** The evaluation context leaves the engine: the provider receives it, and a SaaS provider (LaunchDarkly, Flagsmith, Unleash Cloud and the like) stores or processes it outside your infrastructure. By default it contains the targeting key and `businessKey` (the process business key, often a customer or order number, sometimes an e-mail address), `processDefinitionKey`, `processDefinitionId`, `processInstanceId` and `tenantId`. Every variable named in `contextVariables` sends its **value** to the provider as well, in every mode; never list a variable that holds personal data, a secret (a resolved `secret()` value included) or anything the provider may not see. The setting `contextAttributes` limits the built-in part: `all` (default, clear text), `hashed` (targeting key and built-in attributes as the lower case hex SHA-256 of their text, unsalted: the provider can still bucket by the targeting key but cannot read it; a guessable value such as a numeric order number can be recomputed, so this is pseudonymisation, not anonymisation) or `none` (no targeting key and no built-in attribute; percentage rollouts by targeting key then have nothing to bucket by). Flag values are trusted input from whoever edits flags in the flag service: do not let them drive URLs, scripts, class names or authorisation-relevant fields without validation.

A variable can carry boolean, string, integer, long, decimal (`Double`, `Float`, `BigDecimal`; sent as a double), date (sent as an instant), map or list values; maps and lists must reach the plugin as `java.util.Map` and `java.util.List` objects (for example a transient variable), their entries follow the same rules. A map key must be text: a map with any other key fails the command (`process variable 'v' is a map with a key that is not text: 1`), and so does any other type, with the variable named. Variables are read from the execution the expression runs in, including parent scopes. Outside an execution (no process instance) and in a CMMN case execution the context is empty (no targeting key).

## Configuration

Plugin properties (setters of `FeatureFlagsPlugin`; text-only variants for `bpm-platform.xml`):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `domain` | text | `operaton` | OpenFeature domain of the engine's client. Engines that use different providers need different domains; binding another provider to a domain that has one fails the engine start. |
| `provider` | `FeatureProvider` | none | Provider to bind to the domain at engine start. |
| `providerClass` | class name | none | Same, instantiated with the no-argument constructor; not together with `provider`. |
| `contextVariables` / `contextVariablesText` | list / comma separated text | none | Process variables that become context attributes. Names must not be blank or one of the attributes above. Their values are sent to the provider as they are. |
| `contextAttributes` / `contextAttributesText` | `ContextAttributes` / text | `all` | What of the built-in attributes (targeting key, `businessKey`, `processDefinitionKey`, `processDefinitionId`, `processInstanceId`, `tenantId`) goes to the provider: `all` (clear text), `hashed` (SHA-256, see the data protection note above) or `none`. Other text fails the engine start. |

Spring Boot (`operaton.extensions.plugin.feature-flags.*`):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `false` | Registers the plugin; only the value `true` switches it on. |
| `domain` | text | `operaton` | Same as `domain`. |
| `context-variables` | list | none | Same as `contextVariables`. |
| `context-attributes` | `all`, `hashed`, `none` | `all` | Same as `contextAttributes`. |

The provider is the single `FeatureProvider` bean, if there is one. Among several beans the `@Primary` one is chosen; several beans without a primary one fail the context start (`NoUniqueBeanDefinitionException`).

Lifecycle: the provider belongs to the application. The plugin never shuts it down and does not unbind it when its engine closes (the engine offers plugins no close hook); call `OpenFeatureAPI.getInstance().shutdown()` when the application ends. A provider bound by a closed engine therefore stays bound to its domain: a new engine (or a new Spring context) in the same JVM that binds another provider instance to that domain fails to start, with a message that names the remedies. Give each engine its own domain, reuse the bound provider instance, or call `OpenFeatureAPI.getInstance().shutdown()` (it shuts down and unbinds every provider of the JVM) before the new engine starts.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run with the OpenFeature Java SDK 1.23 and its `InMemoryProvider`.

## Example

[`example/`](example/): a shop prices orders with a new model for customers in Germany first; the gateway follows the OpenFeature flag `new-pricing`, targeted by the process variable `country`, configured through the Spring Boot starter and run against PostgreSQL. From the extension's root: `cd plugins/feature-flags`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify`.

## Development

```bash
cd plugins/feature-flags   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl feature-flags-plugin,feature-flags-plugin-spring-boot-starter -am verify -Doperaton.version=2.1.6   # another minor
```

The engine tests run embedded engines on H2 with OpenFeature's `InMemoryProvider`; none mocks an engine API:

| Test class | Covers |
|---|---|
| `FlagFunctionTest` | the happy path per flag type: a gateway routed by boolean, string, integer, decimal, map and list flags, `flag()` in an assignee expression, an unknown flag's default; a blank key, a missing default, an integer default beyond 32 bits and a context variable of an unsupported type fail the command; the exact 32-bit boundaries (both ends legal, one past either end refused) |
| `FlagContextTest` | the evaluation context: business key as targeting key, process definition key and id, process instance id, tenant, configured variables (others left out), a table of every promised variable type (boolean, string, integer, long, decimal, date, map, list) and a map with a non-text key failing; with authorization on for custom code, a user without READ on the definition still evaluates flags |
| `FlagFailureTest` | provider errors, unknown flags and type mismatches (default plus `WARN` with the cause); two engines with different providers; an engine without the plugin refusing the deployment (`Could not resolve function 'flag'`); no provider anywhere; a global default provider serving the domain; a domain bound to another provider, also after its engine closed (and starting again after OpenFeature's shutdown); `providerClass` instantiated and evaluating, and a bad one failing; invalid configuration; the plugin registered twice, inside a composite plugin, and one instance for two engines; `flag()` outside an engine command failing with the plugin's own message; a provider instance reused by a new engine of the same domain; the properties of a `bpm-platform.xml` configuring a working plugin; a provider handed to the plugin that fails to initialize refusing the engine start, with the provider's exception as cause; an application-bound provider (`setProvider(domain, provider)`, not awaited) still initializing, or failing to initialize: the engine starts, the default is used with one `WARN` ("provider not yet initialized"), and once the slow provider is ready its value is used |
| `FlagJobAndConcurrencyTest` | `flag()` inside a job command with a `Long` default and a date variable; 40 parallel instance starts on two engines with different providers, none seeing the other's provider |
| `FeatureFlagsAutoConfigurationTest` (starter) | off by default and opt-in only with `true`, property binding, the provider bean handed to the plugin, two provider beans failing the context start and a `@Primary` one chosen, a user plugin bean replacing the default, the auto-configured plugin evaluating a flag in an engine |
| `ExampleApplicationIT` (example) | the example application through the Spring Boot starter on PostgreSQL (Testcontainers): an order from Germany takes the new pricing path and one from another country the legacy path (each with the assignee the path sets, and the instance finishes); an order without a country takes the legacy path; a transient non-serializable country fails the start (`process variable 'country'`) and leaves no instance; the demo users alice and bob exist |

### Design notes and best-guess decisions

- **Context attributes mapping is a list of variable names.** The issue's "context attributes mapping" is read as `contextVariables`, a list of process variable names; the attribute name is the variable name, with no renaming (`FeatureFlagsPlugin.contextVariables`). A name list covers the need (hand variables to the flag service for targeting) without a second naming scheme to learn and document; a differently named attribute is done in the process, with a script task or an expression that copies the variable to a variable of the wanted name.
- **Registration.** `flag` is added to the engine's expression manager in `postInit`: the engine creates its expression manager in `init()`, which runs between `preInit` and `postInit` (`ProcessEngineConfigurationImpl#init`, checked in the sources of 2.0.0 and 2.2.2).
- **One static function, one engine each.** A JUEL function is a static method, so it cannot hold per-engine state. It takes the engine configuration that the engine puts on the thread while a command runs (`Context`), scans its plugin list for the `FeatureFlagsPlugin` (unwrapping `CompositeProcessEnginePlugin`, in which the Spring Boot starter's registration arrives) and uses the evaluator that plugin instance holds. There is no static state and nothing is cached; the scan of a short list is cheap. A plugin instance serves one engine, and registering it twice in one configuration fails the engine start.
- **Domain, not the global provider.** The client comes from `OpenFeatureAPI.getClient(domain)`; the plugin never sets the global default provider. If nobody bound a provider to the domain, a global default provider the application set is used by OpenFeature's own rules, so the engine starts when some provider is reachable for the domain and refuses to start when none is.
- **Fallback.** The OpenFeature SDK returns the default on every failure. An error hook logs one `WARN` per failed evaluation with the cause; `ERROR` is not used because the engine continues by design.
- **The fallback also covers an unknown flag and a type mismatch.** The issue names provider errors; OpenFeature's own semantics return the default with an error code (`FLAG_NOT_FOUND`, `TYPE_MISMATCH`) for these too, and the plugin follows them (best guess beyond the issue). The `WARN` with the cause is the signal that a flag silently fell back.
- **Number flags** use OpenFeature's 32-bit integer and double evaluations; the type of the default picks one.
- **Unset context variables** are omitted, not sent as null.
- **Opt-in starter**, see Installation.
- **Provider bound by the plugin** stays bound after the engine closes; the application owns it. Neither the public engine API nor the whitelisted internal types offer a plugin a hook when its engine closes, and the alternative (a static registry of live engines, keyed by engine name) cannot tell two engines of the same name apart and would unbind a provider a running engine still uses. So the plugin refuses to replace a bound provider and its message names the remedies (see Configuration).
- **Process definition key** comes from the definition the current execution already holds (the deployment cache), not from `RepositoryService.getProcessDefinition`: that runs a nested command with a READ authorization check, so with `authorizationEnabledForCustomCode` every `flag()` call of a user without READ on the definition would fail.

### Sources and attribution

Fresh implementation; no code is ported. Dependencies: `dev.openfeature:sdk` 1.23.0 (Apache-2.0).

### Limitations

- `flag()` needs a running engine command (any process start, job or task call); in a unit test of an expression without an engine it fails with a message that says so. Mitigation: test with an embedded engine as the plugin's own tests do.
- JUEL has no map or list literals, so an object flag's default comes from a variable or a bean.
- Long integer flags beyond 32 bits are not supported by OpenFeature's integer evaluation; use a double flag.
- The refusal of a domain that is already bound to another provider cannot see one case: the application bound the same provider instance to the domain and as the global default. OpenFeature's public API (`getProvider(domain)`, `getProvider()`) answers the same for that and for a domain that merely inherits the default, and the second case must start. The plugin then binds its provider to the domain and leaves the global default alone (`aProviderBoundToTheDomainAndAsDefaultIsReplacedInTheDomainOnly`). Mitigation: give each engine its own domain, as the refusal message says.

## Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `FeatureFlagsPlugin` | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the `preInit` and `postInit` hooks; `EngineBinding` reads its expression manager and its plugin list | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | element type of the engine's plugin list that `EngineBinding` scans | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.el.ExpressionManager` | `EngineBinding` registers the function `flag` with `addFunction` | none: the public API cannot register an expression function | yes (#267, scope: registering expression functions) |
| `org.operaton.bpm.engine.impl.context.Context` | `EngineBinding.flag` reads the engine configuration and the execution of the running command; it also calls `getCoreExecutionContext().getExecution()`, which return types of the engine's execution-context classes that the code never names | none: a static function has no other way to reach the engine and the execution | yes (#267, scope: registering expression functions) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | `EngineBinding` narrows the current execution to it (`instanceof`), hands it on as a `DelegateExecution` and reads the key of its process definition through `getProcessDefinition()` (whose return type, `ProcessDefinitionEntity`, the code never names: it holds the result as the public `ProcessDefinition` interface) | none: the public API does not expose the executing execution to a function | yes (#267, scope: registering expression functions) |
| `org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin` | `EngineBinding` unwraps it (`getPlugins()`) to find the `FeatureFlagsPlugin` in the engine's plugin list | none: the public API has no plugin list accessor | yes (#267, scope: finding a plugin instance in the engine's plugin list) |

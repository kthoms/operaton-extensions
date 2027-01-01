# Secrets Provider

Resolves secrets in engine expressions with a secret() function backed by environment variables, a mounted secrets directory or HashiCorp Vault, and keeps their values out of variables and history.

## When to use

Use it when a process step needs a credential (an API token, a password, a webhook signing key) and the
credential must not be written into the BPMN model, a process variable, the history or the logs. An input
parameter of the activity that needs it reads the secret by a literal name, `${secret('crm/api-token')}`; the
value is read when the activity runs, from:

* **environment variables** with a fixed prefix (`OPERATON_SECRET_CRM_API_TOKEN`),
* a **mounted secrets directory** (a Kubernetes secret volume, Docker secrets, a Vault Agent template),
* **HashiCorp Vault**, the KV version 2 secrets engine, with token or Kubernetes auth.

The plugin also guards the engine's variable store: a variable that would be stored with the value of a secret
fails the command with a `SecretLeakException` before anything reaches the database. A job then retries and ends
in an incident that names the variable, never the secret or its value.

Choose something else when:

* the credential belongs to a connector or plugin that reads it from its own configuration (most connectors of
  this repository do: `token: env:NAME` or a Spring property); this plugin is for values that the *process model*
  hands to a delegate or a bean method;
* external task workers need the secret: they run outside the engine and read it from their own secret store;
  `secret()` runs only inside the engine;
* you need dynamic credentials (Vault database secrets, leases, revocation): the plugin reads static KV version 2
  values only.

### Where secret() works

In exactly one place: as the **whole value of an input parameter of a BPMN activity** (or of an entry or value of
its map or list), written as `${secret('<name>')}` with a **literal** name. Everything that needs the secret then
uses that variable: the activity's delegate, its expression (`${crmClient.send(apiToken, customerId)}`), its
connector's inputs (`${'Bearer '.concat(apiToken)}`), its decision.

This is enforced twice:

* **At runtime**, the function resolves only during the evaluation of one such `${secret('<name>')}` expression, and
  only for its own literal name: the plugin marks that name around that one evaluation (sibling entries of the same
  map or list run unmarked). The only other code that runs in that window is a custom `DelegateInterceptor`, if the
  engine is configured with one, since the engine routes every expression evaluation through it. Every other call gets one fixed refusal, decided before any lookup, the same for a
  secret that exists and one that does not: other expressions (listeners, conditions, task names, form properties,
  scripts), stored task filters and other queries (anyone who may create a filter writes their expressions;
  `AbstractQuery.evaluateExpressions` evaluates them without an execution in 2.0.0, 2.1.6 and 2.2.2), decisions,
  condition evaluation through the API, CMMN case executions, and Java code that calls
  `SecretFunctions.secret(...)`. A name cannot come from a variable, so whoever controls the data of a running
  instance cannot choose which secret a model reads.
* **At deployment**, as an early, friendly error: a BPMN file that calls `secret(` in an expression anywhere else
  (an attribute, a listener, a script, a connector input, an output parameter), with a computed name, or with more
  than the call itself in the input parameter (`${'Bearer '.concat(secret('x'))}`) is refused with a message that
  names the element and the place. Text without `${` or `#{` (a task called "Rotate the secret (yearly)",
  documentation) is not an expression and is not checked.

### What is protected, and what cannot be detected

| Where a secret could end up | Protection |
|---|---|
| The input parameter that reads it | The local variable is **transient**: never stored, no history, not in the engine's debug log of mapped values. It exists only in the running transaction: a later step after a wait state reads the secret again in its own input parameter. |
| Expressions, delegates and connectors of that activity that use the variable | The value is passed on in memory. |
| A variable stored in the same command that resolved the secret: output parameters, `resultVariable`, `execution.setVariable(...)`, the decision history of a business rule task, Spin JSON and JSON object values, byte arrays, files | Refused when the stored text or bytes **equal** the value, or **contain** it for secrets of 8 or more characters (`"Bearer " + token`, JSON, XML, serialized objects). The refusal names the variable, not the secret. |
| Exception messages, job exception stack traces, incidents, the history job log and the engine's logs of a failed command | A value resolved in the command is replaced by `***` in every message, localized message, `toString()`, cause, suppressed exception and `SQLException.getNextException()` of the chain before the engine logs or stores it (a type error such as `Cannot coerce '<value>' to class java.lang.Double`, a client exception that echoes the token). Each exception keeps its class where it can be rebuilt (see the limits). |
| A transient variable a delegate sets on purpose (`Variables.stringValue(token, true)`) | Allowed: it is never stored. |

**Only the values resolved in the running command are compared**, never the cache. A command that resolved no
secret (a REST call, a form submit, a message correlation, an external task completion, a filter) stores and reports
everything as it would without the plugin, so it cannot learn from a refusal or a scrubbed message whether its
input matches a secret. What remains, each with its mitigation:

* **One bit per request in a command that does resolve a secret.** When an API call (completing a task, correlating
  a message) carries user data into a command that then reaches an activity whose input parameter resolves a secret,
  and a later step of the same command stores that user data (an output parameter, a `resultVariable`, a delegate),
  the store is refused exactly when the user data equals or contains the secret, and a scrubbed exception message
  shows `***` where the user's text matched. The caller learns whether a guess matches, one guess per request, only
  for that model and only for that secret. Mitigation: do not copy user-supplied variables in an activity that reads
  a secret, or put that activity behind an asynchronous continuation (`asyncBefore`), so that it runs in a job, a
  command of its own that the caller's request does not see.

* A value that code keeps beyond its command (a delegate that stores the token in a field and writes it later, or
  hands it to another thread) is not compared in the later command. Mitigation: do not keep credentials in
  delegates; read the secret in the input parameter of each activity that needs it.
* A caller who already knows a secret's value can store it through the API (message payloads, external task results,
  variable updates): the engine did not hand it out in that command, and refusing it would make every write a
  guessing oracle. Mitigation: the authorizations of those APIs.
* A secret that was transformed (Base64, hashed, encrypted, split) is not recognized. Mitigation: do not transform
  secrets in the process; review code that does like any code that handles credentials.
* Within its command, a secret shorter than 8 characters is matched only as the whole value, and a variable that
  contains a longer secret by coincidence is refused (a false alarm that fails loudly). Mitigation: use long,
  random secrets.
* Logs of your own code, and the engine's debug log of **connector inputs**: an input of `operaton:connector` that
  uses the transient variable (`${'Bearer '.concat(apiToken)}`) is mapped by the connect plugin, and the engine logs
  each mapped value at `DEBUG` on `org.operaton.bpm.engine.core`. Mitigation: keep that logger at `INFO` or above in
  production; never log credentials in delegates. Connector inputs are not stored.
* Exceptions are scrubbed when they leave a command through the engine's command executor. Failures raised later,
  while the command context closes (flush, commit, command context listeners), are logged by the engine after the
  scrubbing, and a nested command with its own context (a delegate that starts a "requires new" command) knows only
  the values it resolved itself; an exception your own code catches and logs is not scrubbed. A value that appears
  only in an encoded form (JSON-escaped, URL-encoded, Base64) is not recognized. Mitigation: these failures carry a
  secret only when code puts it into a message; do not build messages from credentials.
* A scrubbed exception keeps its class when the class has a public `(String, Throwable)` or `(String)`
  constructor (`OptimisticLockingException`, `NotFoundException`, `NullValueException`, `BadUserRequestException`,
  `AuthorizationException` and most others), so the job executor and the REST status mapping treat it as before;
  its message ends with `[secret value redacted]`, and fields beyond the message (the missing authorizations of an
  `AuthorizationException`) are not carried over. A class without such a constructor becomes a
  `RedactedException` (a `ProcessEngineException`, answered by the REST API with 500).
* A process application that registers its own variable serializers replaces the engine's for that application;
  its values are not checked (the same limit as the [Variable Encryption Plugin](../variable-encryption/README.md)).
  With the Variable Encryption Plugin installed as well, register this plugin **before** it in the plugin list, so
  that the leak check sees a value before it is encrypted (in Spring Boot the order of the plugin beans decides).

### Who can read which secret

Anyone who can deploy a process model can read every secret the configured providers reach, by writing
`${secret('...')}` into a model and sending the value somewhere. Nobody else can (see "Where secret() works"): not
the owner of a filter, not a caller of the API, and not whoever starts, modifies or updates the variables of an
instance, since the name is a literal of the model. A model that sends the secret to an address taken from instance
data (a URL variable) lets whoever sets that data redirect the secret; take such addresses from configuration.
Scope the providers to what processes need: the environment provider reads only variables with its prefix (default
`OPERATON_SECRET_`; it never sees the engine's own database password), the directory provider only files below its
directory (links that leave it are refused), and the Vault token or role should have a policy that allows reading
only the paths meant for processes. Secret names are restricted to `A-Z a-z 0-9 _ . -` segments separated by `/`
(no `.` or `..` segment), so a name cannot leave the directory or change the Vault request path.

## Installation

**Spring Boot** (Operaton Spring Boot starter 2.x):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.secrets-provider</groupId>
  <artifactId>secrets-provider-plugin-spring-boot-starter</artifactId>
  <version>0.1.1</version>
</dependency>
```

then set the properties under `operaton.extensions.plugin.secrets-provider`, see [Configuration](#configuration).
Without properties the environment provider is active. Invalid settings stop the application at startup.

**Plain engine**: add the artifact and register the plugin:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.secrets-provider</groupId>
  <artifactId>secrets-provider-plugin</artifactId>
  <version>0.1.1</version>
</dependency>
```

```java
SecretsProviderPlugin secrets = new SecretsProviderPlugin();
secrets.setProviders(List.of("vault", "environment"));
secrets.setVaultAddress("https://vault.example.org:8200");
secrets.setVaultToken("env:VAULT_TOKEN");
configuration.getProcessEnginePlugins().add(secrets);
```

**Shared engine / distribution**: put `secrets-provider-plugin-0.1.1.jar` into the server's `lib/` folder (with
`jackson-databind` 2.x, if the distribution does not have it there already) and add the plugin to the
`process-engine` element of `bpm-platform.xml`. Every setting has a text or number form there; the token is read
from the environment, so the file holds no secret:

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderPlugin</class>
  <properties>
    <property name="providersText">vault, environment</property>
    <property name="cacheTtlSeconds">300</property>
    <property name="vaultAddress">https://vault.example.org:8200</property>
    <property name="vaultToken">env:VAULT_TOKEN</property>
    <property name="vaultRequestTimeoutMillis">10000</property>
  </properties>
</plugin>
```

## Usage

Read the secret in an input parameter of the activity that needs it; the function returns the value as a `String`,
and the activity uses the variable:

```xml
<bpmn:serviceTask id="register-customer" name="Register customer in CRM"
                  operaton:delegateExpression="${crmRegistration}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="crmApiToken">${secret('crm/api-token')}</operaton:inputParameter>
      <operaton:outputParameter name="crmCustomerId">${crmCustomerId}</operaton:outputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>

<bpmn:serviceTask id="notify-crm" operaton:expression="${crmClient.send(apiToken, customerId)}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="apiToken">${secret('crm/api-token')}</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The delegate reads the input parameter like any variable; it is transient and exists only in the running
transaction (a listener or delegate after a wait state sees `null`; read the secret again in its own input
parameter):

```java
String token = (String) execution.getVariable("crmApiToken");
```

Java code cannot call `SecretFunctions.secret(...)` itself (it is refused): give the delegate the variable.

### Names and providers

The providers are asked in the configured order; the first that holds the name answers. A provider that does not
hold the name passes on to the next one; a provider that **fails** (Vault unreachable, permission denied, an
unreadable file) fails the call at once, so a broken source is never hidden by another one.

| Provider | `crm/api-token` is read from | Not held when |
|---|---|---|
| `environment` | the environment variable `<prefix>CRM_API_TOKEN` (the name in upper case; `/`, `.` and `-` become `_`, so `crm/api-token`, `crm.api_token` and `CRM/API-TOKEN` read the same variable, while the directory and Vault providers tell them apart) | the variable is not set |
| `directory` | the file `<directory>/crm/api-token`: UTF-8, at most 64 KiB, one trailing line break removed | the file does not exist (a file whose existence cannot be determined, and a link to a missing file, fail) |
| `vault` | the key `api-token` of the secret at `crm` in the KV version 2 mount: `GET /v1/<kv-mount>/data/crm` (latest version) | Vault answers 404 without errors (no secret, or its latest version is deleted), the secret has no such key, or the name has a single segment |

An empty value, a Vault value that is not a string, a file that is not valid UTF-8 or larger than 64 KiB, a link
out of the secrets directory and a Vault 404 with errors (an unknown mount) fail loudly. When no provider holds the
name, the call fails with a `SecretNotFoundException` that lists where the name was looked for:

```
Secret 'crm/api-token' was not found (vault: vault has no secret at 'secret/crm'; environment: environment variable OPERATON_SECRET_CRM_API_TOKEN is not set)
```

In a job (an asynchronous continuation) the job executor retries the failure, and it ends in an incident with this
message; once the secret is in place, retry the job (Cockpit: "Retry", or `ManagementService.setJobRetries`).

### Cache and invalidation

Found values are cached for `cache-ttl` (default 5 minutes; `0` disables the cache); missing secrets are not
cached. After rotating a secret, drop it from the cache, so that the next use reads the new value:

```java
@Autowired SecretsProviderPlugin secrets;          // the starter's bean, or your plugin instance

secrets.invalidate("crm/api-token");               // returns whether it was cached
secrets.invalidateAll();
```

### Vault authentication

* **Token** (`auth-method: token`): `vault.token` is the token itself, `env:NAME` (read from an environment
  variable at startup) or `file:PATH` (read at the first use and again whenever Vault answers 403, so a token file
  that a Vault Agent rotates is picked up without a restart). The plugin does not renew tokens itself: use a
  periodic or long-lived token, a Vault Agent sink, or Kubernetes auth.
* **Kubernetes** (`auth-method: kubernetes`): the plugin logs in at `POST /v1/auth/<auth-mount>/login` with the
  `role` and the pod's service account token (`jwt-path`, read again at every login, so rotated projected tokens
  work), keeps the client token, logs in again after four fifths of its lease, and once more when Vault answers
  403. Concurrent lookups share one login; a lookup that waits for the login of another thread waits at most
  `request-timeout` and then fails (it starts no login of its own; nothing is retried, and the login it waits for is
  bounded by the same timeout, so the wait can end just before that login completes). API: [Kubernetes auth method](https://developer.hashicorp.com/vault/api-docs/auth/kubernetes#login).

Every request has a deadline (`request-timeout`, default 10 seconds) that covers the whole answer; answers are read
up to 1 MiB and parsed with a nesting limit of 64; redirects are not followed. An address with a path
(`https://gateway.example.org/vault`) keeps it: requests go to `https://gateway.example.org/vault/v1/...`. Plain `http://` is accepted for a
loopback address only, unless `allow-insecure-http` is set (a warning is then logged at startup). TLS uses the
JVM's trust store (`javax.net.ssl.trustStore` for a private CA). Vault is contacted by the first `secret(...)` call
that reaches it, not at startup.

## Configuration

Spring Boot prefix `operaton.extensions.plugin.secrets-provider.`; the plugin's setters (plain and shared engine)
are in the second column. Invalid values stop the engine or the application at startup with a message that names
the setting.

| Property | Plugin setter | Type | Default | Meaning |
|---|---|---|---|---|
| `enabled` | (Spring Boot only) | boolean | `true` | Register the plugin. |
| `providers` | `setProviders(List)`, `setProvidersText("a, b")` | list | `[environment]` | Providers in lookup order: `environment`, `directory`, `vault`; each at most once. |
| `cache-ttl` | `setCacheTtl(Duration)`, `setCacheTtlSeconds(long)` | duration | `5m` | How long a found value is cached; `0` disables the cache; at most `1d`. At most 10,000 entries (the oldest is dropped first). |
| `environment.prefix` | `setEnvironmentPrefix` | text | `OPERATON_SECRET_` | Prefix of the environment variables; must not be blank. |
| `directory.path` | `setDirectoryPath` | path | none, **required** with `directory` | The secrets directory; must exist at startup. |
| `vault.address` | `setVaultAddress` | URL | none, **required** with `vault` | `https://host:port`; `http://` only for a loopback host or with `allow-insecure-http`; no user info, query or fragment. |
| `vault.kv-mount` | `setVaultKvMount` | path | `secret` | Mount path of the KV version 2 secrets engine. |
| `vault.auth-method` | `setVaultAuthMethod` | text | `token` | `token` or `kubernetes`. |
| `vault.token` | `setVaultToken` | text | none, **required** with `token` | The Vault token, `env:NAME` or `file:PATH` (read again after a 403); must be unset with `kubernetes`. |
| `vault.kubernetes.role` | `setVaultKubernetesRole` | text | none, **required** with `kubernetes` | The Vault role to log in with; must be unset with `token`. |
| `vault.kubernetes.auth-mount` | `setVaultKubernetesAuthMount` | path | `kubernetes` | Mount path of the Kubernetes auth method. |
| `vault.kubernetes.jwt-path` | `setVaultKubernetesJwtPath` | path | `/var/run/secrets/kubernetes.io/serviceaccount/token` | The service account token file. |
| `vault.request-timeout` | `setVaultRequestTimeout(Duration)`, `setVaultRequestTimeoutMillis(long)` | duration | `10s` | Deadline of one request, answer included; from `100ms` to `5m`. A Kubernetes login and the repeated read after a 403 are separate requests. |
| `vault.allow-insecure-http` | `setVaultAllowInsecureHttp` | boolean | `false` | Allow `http://` to a host that is not loopback. **Risk**: tokens and secret values travel unencrypted. |

Plugin API: `validate()` checks the settings without contacting Vault (the starter calls it at startup);
`invalidate(name)` and `invalidateAll()` drop cached values. One plugin instance serves one engine: registering it
with a second engine, or two instances with one engine, stops that engine.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The Vault tests run against HashiCorp Vault 2.2 (`hashicorp/vault:2.2.2`, KV version 2, token auth); Kubernetes auth
is tested against a protocol-level stub of the documented API.

## Example

[`example/`](example/): customer onboarding that registers each new customer in a CRM with an API token stored in
Vault. The Testcontainers integration test runs the process on PostgreSQL with a real Vault and a CRM stub, checks
that the token reached the CRM and is in no table, and walks the error path of a token missing from Vault (incident,
then retry). Run it from the extension's root (it has its own Maven Wrapper) with `cd plugins/secrets-provider`,
`docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`,
`./mvnw -pl example spring-boot:run`, and `./mvnw verify` for the tests.

## Development

```bash
cd plugins/secrets-provider   # the extension's root, with its own Maven Wrapper
./mvnw -B verify              # the Vault and example tests need Docker (Colima: export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock)
./mvnw -B -pl secrets-provider-plugin,secrets-provider-plugin-spring-boot-starter -am verify -Doperaton.version=2.0.0
```

Tests: engine tests on an embedded engine with H2 (the issue's scenario, every leak path, jobs and incidents,
unknown and invalid names, transient values, the absence of the token in every table and in the logs at TRACE
level, refusal in saved filters, queries, API decisions, API conditions, CMMN, Java code and runtime-built
expressions, the placement rule with its known bypasses, scrubbed exceptions (message, cause, suppressed) in
incidents, stack traces, the job log and the logs, no oracle for commands that resolved nothing, decision history,
Spin and JSON object values, the install order, provider order, cache and invalidation, configuration, `bpm-platform.xml` properties); unit tests of names,
cache, providers and the matching rule; the Vault provider against a real Vault container (`VaultSecretsIT`);
Kubernetes auth and malformed or stalled answers against WireMock; the starter with `ApplicationContextRunner`.
The tests read `OPERATON_SECRET_CRM_API_TOKEN` and `TEST_VAULT_TOKEN`, throwaway values that the Surefire and
Failsafe configuration of the plugin module sets.

Design notes and best-guess decisions:

* **Function registration.** `postInit` calls `ExpressionManager.addFunction("secret", SecretFunctions#secret)`, the
  hook the engine itself uses for `now()` and `currentUser()` (`ProcessEngineConfigurationImpl.initExpressionManager`;
  `JuelExpressionManager.addFunction` and `createFunctionMapper`; the same in 2.0.0, 2.1.6 and 2.2.2). JUEL functions
  are static methods, so the function finds the resolver of its engine through the running command: the plugin
  registers a custom session factory, and `secret()` calls `CommandContext.getSession(SecretsSession.class)`. No
  static state; every engine of a JVM uses its own plugin. `Context.getCommandContext()` returns `null` outside a
  command in 2.0 and 2.1 and throws in 2.2; that difference is handled in one class, `CommandContexts`.
* **Allow-list at runtime.** The expression manager is shared by every engine expression, stored filter queries
  included (`AbstractQuery.evaluateExpressions` calls `getExpressionManager().createExpression(...).getValue(null)`,
  and `enableExpressionsInStoredQueries` is on by default). A deny-list of places can be bypassed (method calls with
  side effects, string literals that confuse a pattern, form properties, scripts), so the function resolves only while
  the plugin evaluates one exact `${secret('<name>')}` expression: a wrapper around that one expression marks its
  one literal name in the command's session for that one evaluation, and the function refuses every name that is
  not marked, with one fixed message before any lookup. It also requires an active BPMN execution context (`Context.getCoreExecutionContext()`, the same
  API in 2.0.0, 2.1.6 and 2.2.2).
* **Placement rule.** A parse listener (`parseRootElement`) walks the whole BPMN file and refuses every `secret(` in an
  expression except the exact `${secret('<literal name>')}` form as an input parameter's value, and checks the name.
  It is the early error; the runtime rule is the guarantee.
* **Scrubbed exceptions.** A post command interceptor (inside the command context, so it knows the values resolved
  in the command) replaces an exception whose chain shows such a value by a copy of the chain, each exception
  rebuilt as its own class where a message constructor exists (otherwise `RedactedException`s naming them),
  with the stack traces kept and `***` in place of the value. Only the command's own values are compared, so commands
  that resolved nothing are untouched and cannot probe for secrets. The engine logs the failure when the command context closes, and the job executor stores the exception it receives: both see the
  scrubbed chain. Exceptions without a secret value keep their type.
* **Installed before jobs can run.** The leak check wraps the serializers in `postInit`, before
  `buildProcessEngine` creates the engine object, whose constructor registers it with the job executor. A plugin
  that registers serializers in its own `postInit` after this one gets them wrapped in `postProcessEngineBuild`, with
  a warning that they were unchecked until then.
* **Input parameters become transient.** The issue's scenario puts the secret into an input parameter, which is a
  local variable. A BPMN parse listener (`parseProcess`) replaces every input parameter whose expression calls
  `secret(` (also inside lists and maps) with one that sets a transient value, does not log it, and enables the
  function for its literal names while it evaluates.
* **Leak check by value, against the command's own values.** `secret()` returns a plain `String`, so that string
  operations work where the variable is used. The check compares stored values with the values resolved in the
  same command, never with the cache: comparing every write with cached secrets made each API write a guessing
  oracle. It wraps every variable serializer (the shape of the Variable Encryption Plugin's wrapper,
  copied, not shared), writes into a scratch record first and writes the real variable only when the value is
  clean, so a refused value never reaches an entity that could be flushed by code that catches the exception.
  Containment for secrets of 8 or more characters, equality below: a best guess between catching
  `"Bearer " + token` and false alarms.
* **Cost of the check.** Only commands that resolved a secret compare, each stored value with the few values of
  that command; all other commands pay nothing.
* **Unknown names fall through, failures do not.** A provider that does not hold a name passes on to the next one;
  any failure stops the lookup, so a Vault outage never silently switches to another source.
* **Vault name mapping.** The last segment is the key, the rest the path (`crm/api-token` is the key `api-token` of
  `secret/crm`): the shape of a Kubernetes secret volume (`<dir>/crm/api-token`), so one name works with every
  provider. Latest version only; a value must be a non-empty string.
* **No retries in the plugin.** A failed Vault request fails the command and the job executor's retries apply, so a
  job thread never sleeps waiting for Vault. A Kubernetes login is repeated once after a 403.
* **Environment prefix required.** Without a prefix a model could read the engine's own environment (a database
  password); the prefix cannot be blank.
* **One trailing line break is removed** from directory secrets (files written with `echo`); a secret that must end
  with a line break cannot be read from a file.
* **Token file read again on 403.** A `file:` token is read at the first use and again when Vault refuses it, like
  the Kubernetes login; only the thread whose token was refused drops it, so a token another thread just read stays.
* **One lookup per name at a time.** Concurrent misses of one name share one provider call (a waiting thread gives up
  after two minutes and gets its own exception), and a value read while the name is invalidated is returned but not
  cached.
* Not done, as the issue does not ask for it: other Vault auth methods (AppRole, JWT/OIDC), KV version 1, reading a
  given version, Vault namespaces, cloud secret managers, a public provider SPI. Operaton 1.x is out of scope.
* Sources: written for this repository. `CappedBody` is copied from `connectors/pagerduty` of this repository (as
  `plugins/identity-scim` does), changed to complete the body before cancelling the rest. The Vault API usage
  follows the HashiCorp documentation
  ([KV version 2](https://developer.hashicorp.com/vault/api-docs/secret/kv/kv-v2),
  [Kubernetes auth](https://developer.hashicorp.com/vault/api-docs/auth/kubernetes)); no Vault code is used.

## Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener` | Interface of `SecretPlacementRule` (refuses `secret(...)` outside its one accepted form) and `SecretInputParameters` (rewrites the input parameters that use it), both registered through `getCustomPostBPMNParseListeners()`. | None found: parse listeners are the engine's only hook at deployment, and the public API has no registration for them. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | Base class of `SecretsProviderPlugin`. | `CODE-6` requires every plugin class to extend it; there is no public base class to extend instead. | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | The `preInit` and `postInit` parameters, where the plugin adds its session factory and interceptor and wraps the variable serializers (`LeakGuard.install`). `postProcessEngineBuild` casts the engine's configuration for `LeakGuard.installLate`. | For the hook parameters: pre-approved, no alternative, mandated by `CODE-6`. For the `postProcessEngineBuild` cast: none found, the public `ProcessEngineConfiguration` exposes none of the registries used. | yes |
| `org.operaton.bpm.engine.impl.context.BpmnExecutionContext` | `CommandContexts.bpmnExecutionActive()` checks that the running execution is a BPMN one, so `secret(...)` is refused in other contexts. | None found: `DelegateExecutionContext` (public) returns the delegate execution only, with no check of the context type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `CommandContexts` is the one class that reads the thread-bound engine contexts (`getCommandContext()`, `getCoreExecutionContext()`), because their behaviour differs across minors. | None found: `ProcessEngineContext` (public) controls the entity cache and does not expose the current context. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.core.variable.mapping.InputParameter` | Base class of `SecretInputParameter`, which replaces the engine's input parameter of a `secret(...)` expression. | None found: the input-parameter mapping is engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping` | `SecretInputParameters` reads the parsed input mapping of each activity and replaces its parameters. | None found: the public API offers the BPMN model (`RepositoryService.getBpmnModelInstance`), not the parsed mapping the engine executes. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.core.variable.mapping.value.ListValueProvider` | Value provider of a list-valued input parameter, wrapped so that each entry using `secret(...)` is guarded. | None found: value providers are engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.core.variable.mapping.value.MapValueProvider` | Value provider of a map-valued input parameter, wrapped so that each entry using `secret(...)` is guarded. | None found: value providers are engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.core.variable.mapping.value.ParameterValueProvider` | Interface implemented by the value providers above; `SecretValueProvider` wraps one. | None found: value providers are engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.core.variable.scope.AbstractVariableScope` | Parameter of `SecretInputParameter.execute`: the inner and outer scope of the mapping. | None found: the scope type is engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.el.ElValueProvider` | The provider of a `${...}` expression; the plugin reads its expression text to find the literal secret names. | None found: the public API does not expose the parsed expression. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Command` | Parameter of `SecretRedactingInterceptor.execute`. | None found: the parameter type is fixed by `CommandInterceptor`. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | The per-command context: `CommandContexts.current()`, `SecretFunctions` (the `secret(...)` function), `LeakGuard` and `SecretValueProvider` reach the command's session through it. | None found: the public API exposes no command context (checked `ManagementService` and `ProcessEngineConfiguration`). | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandInterceptor` | Base class of `SecretRedactingInterceptor`, appended to the engine's post interceptors. It removes secret values from exceptions before they are logged or stored. | None found: custom interceptors are registered only on the engine's internal configuration. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Session` | Interface of `SecretsSession`, which holds the secret values resolved in one command. | None found: the public API has no session extension point. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.SessionFactory` | `SecretsSessionFactory` implements it, registered in `preInit` through `getCustomSessionFactories()`, so `secret(...)` finds the engine's resolver. | None found: `ProcessEngineConfiguration` (public) has no session-factory registration. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity` | Parameter of the parse callbacks `parseRootElement` and `parseProcess`. | None found: the parse callbacks pass the engine's type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.pvm.process.ActivityImpl` | `SecretInputParameters` walks each activity of a scope to rewrite its input parameters. | None found: the activity type is engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.pvm.process.ScopeImpl` | The scope whose activities are walked, nested ones included. | None found: the scope type is engine-internal. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.xml.Element` | The BPMN XML element that `SecretPlacementRule` checks for `secret(...)` calls and their placement. | None found: the parse callback passes the engine's type. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.variable.serializer.NullValueSerializer` | Serializer kind that `LeakGuard` leaves unwrapped. | None found: the public API exposes no serializer extension point. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.variable.serializer.TypedValueSerializer` | Serializers that `LeakGuard` wraps; `LeakGuardSerializer` implements it with the same name and type. | None found: the public API exposes no serializer extension point. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.variable.serializer.ValueFields` | The scratch record that the leak check writes a value into (`ScratchFields`), and the `writeValue` parameter. | None found: the public API exposes no serializer extension point. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.variable.serializer.VariableSerializerFactory` | `LeakGuardSerializerFactory` implements it and wraps the serializers of the Spin plugin's fallback factory. | None found: the public API exposes no serializer extension point. | no (grandfathered) |
| `org.operaton.bpm.engine.impl.variable.serializer.VariableSerializers` | The engine's serializer registry, read and replaced by `LeakGuard.install` and `installLate`. | None found: the public `ProcessEngineConfiguration` exposes no serializer registry. | no (grandfathered) |
| `org.operaton.bpm.engine.variable.impl.value.PrimitiveTypeValueImpl` | Base of `RedactedStringValue`, the value that a secret input parameter shows instead of the secret. | None found among the public engine types checked: the redacted value has to extend a concrete engine value class. | no (grandfathered) |
| `org.operaton.bpm.engine.variable.impl.value.UntypedValueImpl` | Parameter of `LeakGuardSerializer.convertToTypedValue`. | None found: the parameter type is fixed by the serializer contract. | no (grandfathered) |

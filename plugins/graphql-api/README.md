# GraphQL API

Exposes the Operaton engine as a GraphQL API: queries for process definitions, instances, tasks, variables, incidents, identities and history, and mutations to start processes, work on tasks and correlate messages.

## When to use

Use it when a front end or another service wants to fetch exactly the process data it needs in one round trip (a task list with its process instance and variables, a process instance with its history) and does not want to chain several REST calls. Every operation runs as the authenticated user, so the engine's authorization decides what is visible.

- Not a replacement for the Operaton REST API: it has no deployment, job, batch, decision or message-event-subscription operations, no file or binary variable upload, and no external task API (use the external task clients for that).
- Variable values are strings with a type (`valueType`); objects are returned serialized and never deserialized, so their classes need not be on the classpath. Objects as input are rejected unless their class is on the `allowedObjectTypes` list (see Securing the endpoint).
- No subscriptions; list queries are paged (`firstResult`, `maxResults`).

### Concepts

| Term | Meaning |
|---|---|
| Authenticated user | The user id, groups and tenants an operation runs as. Set on the engine's `IdentityService` around every data fetcher, so the engine's authorization and tenant checks apply to every engine call. |
| Page | List queries return at most `maxResults` rows (default and limit are settings). Asking for more is an error, never silently cut. A nested list field (`ProcessInstance.tasks`, `ProcessInstance.incidents`, `HistoricProcessInstance.activityInstances`/`incidents`/`variables`, `User.groups`, `Group.members`) has no paging arguments: it returns all rows, and fails the operation with a `BAD_REQUEST` error when there are more than `maxPageSize`; use the top-level query with its paging arguments then. |
| Query limits | An operation deeper than `maxQueryDepth`, or whose estimated cost exceeds `maxQueryComplexity`, is rejected before any engine query runs. Cost: every field counts 1, a list field multiplies the cost of its selection by its `maxResults` (the default page size when absent; a nested list field counts 10 rows). Aliases add up. |
| Variable | `{key, value, valueType}`; as input `{key, value, valueType, serializationDataFormat, objectTypeName}` with `valueType` defaulting to `STRING`. |

## Installation

Spring Boot (Spring for GraphQL, the Operaton Spring Boot starter picks up the plugin bean):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.graphql-api</groupId>
  <artifactId>graphql-api-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
<!-- the web stack of your application, for example -->
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-webmvc</artifactId>
</dependency>
```

The endpoint exists only while the starter is on the classpath. Without Spring Boot (plain engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.graphql-api</groupId>
  <artifactId>graphql-api-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

```java
GraphQlApiPlugin plugin = new GraphQlApiPlugin();
configuration.getProcessEnginePlugins().add(plugin);   // or <plugin> in bpm-platform.xml
// ... build the engine, then, per request, after YOU authenticated the caller:
ExecutionResult result = plugin.execute(query, variables, operationName,
        AuthenticatedUser.forUser(engine, "alice"));
```

In a host with its own GraphQL server take `GraphQlApiPlugin.schemaResources()` (the `graphql/*.graphqls` files) and `plugin.configureWiring(RuntimeWiring.Builder)`; put an `AuthenticatedUser` into the GraphQL context under `GraphQlContextKeys.AUTHENTICATED_USER` for every operation.

Shared engine / distribution: put the plugin jar and `graphql-java` into the engine's `lib/` and register `io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiPlugin` in `bpm-platform.xml`; serving HTTP is then the host's job.

## Usage

Enable the engine's authorization and send operations to `POST /graphql` (path configurable):

```graphql
{
  tasks(candidateGroup: "underwriters") {
    id name createTime
    processInstance { businessKey }
    variables(names: ["applicant", "amount"]) { key value valueType }
  }
}
```

```graphql
mutation {
  startProcessInstance(processDefinitionKey: "loan-application", businessKey: "loan-4711",
      variables: [{key: "amount", value: "25000", valueType: INTEGER}]) { id }
}
```

```graphql
mutation { correlateMessage(messageName: "documents-received", businessKey: "loan-4711") { resultType } }
mutation($t: ID!) { claimTask(taskId: $t) { assignee } }
mutation($t: ID!) { completeTask(taskId: $t, variables: [{key: "approved", value: "true", valueType: BOOLEAN}]) { id } }
```

The complete schema is in [`graphql-api-plugin/src/main/resources/graphql/`](graphql-api-plugin/src/main/resources/graphql/) (documented with descriptions; enable `spring.graphql.graphiql.enabled=true` and `spring.graphql.schema.introspection.enabled=true` in development for an explorer).

| Query | Purpose |
|---|---|
| `processDefinitions`, `processDefinition(id)` | definitions, filter by key, name, latest, suspended, tenant |
| `processInstances`, `processInstance(id)` | instances with `processDefinition`, `variables(names)`, `tasks`, `incidents` |
| `tasks`, `task(id)` | tasks by assignee, candidate user/group, name, instance, definition; with `variables`, `processInstance`, `assigneeUser` |
| `incidents` | runtime incidents |
| `historicProcessInstances`, `historicActivityInstances`, `historicTaskInstances`, `historicIncidents`, `historicVariables` | history (needs the engine's history level) |
| `users`, `user`, `groups`, `group` | identities the user may read |

| Mutation | Result |
|---|---|
| `startProcessInstance`, `startProcessInstanceByMessage` | the new instance |
| `correlateMessage` | `resultType` (`Execution` or `ProcessDefinition`) and ids; fails when no or several receivers match |
| `claimTask` (defaults to the caller), `unclaimTask`, `setAssignee` | the task |
| `completeTask` | the process instance, or `null` when it ended with the task |

Errors are GraphQL errors with a type (`ErrorType` under Spring for GraphQL, `GraphQlApiErrorType` in the plain plugin): `UNAUTHORIZED` (no authenticated user), `FORBIDDEN` (engine authorization), `BAD_REQUEST` (invalid argument or variable value, or one of the engine's user errors: `BadUserRequestException` with `NotFoundException` and `NotValidException`, `NullValueException`, `MismatchingMessageCorrelationException`, for example "no process definition found"), `CONFLICT` (`OptimisticLockingException`: the data was changed concurrently, retry; the message is generic). Only these carry their message. Every other exception (a failing delegate or script, a persistence error with its SQL, a bug) is logged with a random error id and the client receives `INTERNAL_ERROR` with that id only, never the exception message. The plain plugin's `execute` applies the same mapping (it installs a `DataFetcherExceptionHandler`); a host with its own GraphQL server uses `GraphQlApiErrors.classify`/`logUnexpected`. A lookup by id that finds nothing visible returns `null`.

### Securing the endpoint

The API acts as whoever the host says the caller is. Whoever can reach the endpoint with a user id can act as that user, so authentication is mandatory and happens before GraphQL:

1. **Enable engine authorization** (`operaton.bpm.authorization.enabled=true`, `authorizationEnabled` on a plain engine) and grant per group or user. Without it every authenticated user could read and change everything, so the engine **refuses to start** with the plugin registered. Only if the API is reachable by fully trusted callers, set `allowWithoutAuthorization` (`operaton.extensions.plugin.graphql-api.allow-without-authorization=true`); the plugin then logs a warning at startup.
2. **Spring Security on the classpath:** the request's Spring Security principal name is the engine user id (groups and tenants are looked up in the engine's identity service). Secure the path in your `SecurityFilterChain` as you like (Basic, JWT, OAuth2). The principal name must be an engine user id.
3. **No Spring Security:** the starter protects the path with HTTP Basic, checked against the engine's identity service (`IdentityService.checkPassword`, including the engine's brute-force lock). Missing or wrong credentials get HTTP 401. Use TLS: Basic sends the password with every request.
4. **Anything else (API gateway headers, custom tokens):** declare a `GraphQlAuthenticator` bean; your beans are always asked before the built-in ones (whatever their `@Order`), the first that returns a user wins. Set `...authentication.basic.enabled=false` to switch the Basic filter off.

A request nobody authenticated is answered with `UNAUTHORIZED` without being parsed, validated or executed (introspection included); there is no anonymous mode.
5. **Schema introspection is off by default** in the starter (`spring.graphql.schema.introspection.enabled=false` as a default; set it to `true` explicitly, for example for GraphiQL in development).
6. **OBJECT variables as input are rejected** unless the class is listed in `allowedObjectTypes` (`allowed-object-types`, matched exactly against `objectTypeName`); Java serialization (`application/x-java-serialized-object`) is never accepted, even for a listed class. Any delegate, script or expression that reads a stored object deserializes it, so list only types that are safe to instantiate from client-supplied JSON/XML.

## Configuration

Plugin property (Java / `bpm-platform.xml`) and Spring Boot property (prefix `operaton.extensions.plugin.graphql-api.`):

| Plugin property | Spring Boot property | Default | Meaning |
|---|---|---|---|
| | `enabled` | `true` | Register the plugin and the endpoint. |
| | `path` | `/graphql` | HTTP path. Sets `spring.graphql.http.path` as a default; an explicitly set `spring.graphql.http.path` wins. |
| `defaultPageSize` | `default-page-size` | `100` | Page size of a list query without `maxResults`. |
| `maxPageSize` | `max-page-size` | `1000` | Largest `maxResults` and largest nested list; must be at least the default, else the engine refuses to start. |
| `maxQueryDepth` | `max-query-depth` | `15` | Deepest selection nesting; deeper operations are rejected before they run. Raise it if a client sends deeper operations. |
| `maxQueryComplexity` | `max-query-complexity` | `5000` | Highest estimated cost of an operation (see Concepts). |
| `allowedObjectTypes` (`allowedObjectTypesCsv` in `bpm-platform.xml`) | `allowed-object-types` | empty | Class names an OBJECT variable may be set with; empty rejects OBJECT input. |
| `allowWithoutAuthorization` | `allow-without-authorization` | `false` | Start although the engine has authorization disabled. |
| | `authentication.basic.enabled` | `true` | HTTP Basic filter, used only when Spring Security is not on the classpath. |
| | `authentication.basic.realm` | `Operaton GraphQL` | Realm of the `WWW-Authenticate` challenge. |

In `bpm-platform.xml` the engine converts a plugin property only to `int`, `long`, `float` or `boolean` and otherwise passes the text on; the set of class names therefore has the text property `allowedObjectTypesCsv`, a comma-separated list (a malformed list stops startup with a message that names the property and the element, never the value). The engine reads each `<property>` text as written, so it is not trimmed (`<property name="maxAttempts"> 5 </property>` fails with a number format error; the text setters below strip their own elements), and it resolves `${name}` against the JVM's system properties (an undefined name becomes the empty string); this was checked in the engine sources of 2.0, 2.1 and 2.2.

All other `spring.graphql.*` properties (GraphiQL, introspection, CORS, WebSocket) apply as in Spring for GraphQL; `spring.graphql.schema.introspection.enabled` defaults to `false` here. A host with its own GraphQL server registers `plugin.instrumentation()` (the depth and complexity limits) with its `GraphQL` instance.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `GraphQlApiPlugin` | CODE-6 requires every plugin class to extend it; there is no public base class to extend instead | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | `preInit` parameter; reads `isAuthorizationEnabled()` and refuses to start without engine authorization | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.identity.Authentication` | `Fetchers.runAs`: saves the identity in place, sets the GraphQL caller's identity for one field fetch, then restores the saved identity | `IdentityService.setAuthentication(userId, groups, tenantIds)` and `clearAuthentication()` are public and set the identity, but the identity in place is only readable as this type (`getCurrentAuthentication()`), so a nested identity cannot be restored through public API alone | no (grandfathered) |

## Example

[`example/`](example/): a loan desk. A clerk starts loan applications and reports documents, an underwriter claims the review task and approves, all through GraphQL over HTTP with HTTP Basic and the engine's authorization. From the extension's root: `cd plugins/graphql-api`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (see its README).

## Development

```bash
cd plugins/graphql-api   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl graphql-api-plugin,plugins/graphql-api/graphql-api-plugin-spring-boot-starter -am verify -Doperaton.version=2.0.0
```

Modules: `graphql-api-plugin` (graphql-java 26.1, no Spring; the plugin, schema, data fetchers), `graphql-api-plugin-spring-boot-starter` (auto-configuration, authentication, error mapping), `example/`.

### Design decisions

- **graphql-java in the artifact, Spring for GraphQL in the starter.** The artifact stays usable with a plain engine and never depends on Spring (module rules); Spring for GraphQL 2.1 (Spring Boot 4.2) supplies HTTP transport, GraphiQL and error handling in the starter. Both use the same schema files and `RuntimeWiring`, so there is one implementation of the API. graphql-java is pinned to the version Spring Boot 4.2 manages.
- **Schema-first** (`graphql/*.graphqls`), data fetchers wired explicitly; the engine's entities are not exposed: each fetch is copied into an immutable record named like the GraphQL type. `WiringContractTest` fails when a schema field has neither a record component nor a data fetcher.
- **Authorization:** every data fetcher is wrapped; it sets the `AuthenticatedUser` of the operation on the `IdentityService` for the duration of the fetch and restores a previous authentication afterwards, so it is independent of the thread graphql-java uses. No user in the context fails the operation.
- **Variables** are read without deserialization; objects are returned in their serialized form. Objects as input are an allowlist (`allowedObjectTypes`), because a stored object is deserialized by whatever reads it later. The original's `FLOAT` type is gone (the engine has none); `INTEGER`, `SHORT`, `DATE`, `BYTES`, `JSON`, `XML`, `FILE`, `NULL` were added for output.
- **Paging** is mandatory (settings), because an unbounded list of all instances is a denial of service waiting to happen.
- Best guesses made without asking: the Basic fallback for applications without Spring Security; `claimTask` defaulting to the caller; `completeTask` returning the instance or `null`; time stamps as ISO-8601 instants (`DateTime`), `Long` for durations.

### Sources and attribution

The schema files (types, queries, mutations, variable representation) are ported from [camunda-platform-7-graphql](https://github.com/camunda-community-hub/camunda-platform-7-graphql) (Apache-2.0) and changed for Operaton (see Design decisions). Its Java code is not copied: it targets graphql-java-kickstart, Camunda 7.12 and Spring Boot 2.2; the implementation here is written for this repository. Each schema file carries a `Ported from` line; see [NOTICE](NOTICE).

### Known limitations

No subscriptions, deployments, jobs, batches, decisions, external tasks, case management or process-application context switching (variables are read serialized, so none is needed). Dates inside object variables are not interpreted. Task `formKey` follows the engine's form-key initialisation (`initializeFormKeys`) and is not resolved for Operaton Forms references.

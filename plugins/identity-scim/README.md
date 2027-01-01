# Identity SCIM Plugin

Resolves Operaton users, groups and group membership from a SCIM 2.0 server (Microsoft Entra ID, Okta, Keycloak and others) as a read-only identity provider.

## When to use

Use it when your people and teams are managed in an identity platform that speaks SCIM 2.0 and the
engine should follow it: candidate groups of user tasks, task assignment, authorizations granted to
groups, and the Cockpit/Tasklist user and group pickers all read the SCIM service on demand. Nothing
is copied into the engine's tables, so a leaver or a group change is effective as soon as the
server reports it (and the cache, 60 seconds by default, expires).

Not for:

- creating users, groups or memberships through the engine: the provider is read-only (`identityService.saveUser` fails with `UnsupportedOperationException`);
- tenants: SCIM has none, the provider reports no tenants (`createTenantQuery()` is always empty, tenant criteria on user and group queries fail with `BadUserRequestException`);
- verifying passwords with SCIM: the protocol has no credential check, see [Password check](#password-check);
- LDAP or Active Directory servers (use the engine's LDAP plugin) and SSO login (use the Spring Security / OIDC integration, which can run next to this plugin for authorization).

### How queries are answered

| Engine query | SCIM request |
|---|---|
| users by id, name, email (exact or like), `userIdIn` | `GET /Users?filter=…&startIndex=…&count=…` |
| users, ordered by one attribute | the same with `sortBy`/`sortOrder` |
| user count | the same with `count=1`, the answer's `totalResults` |
| groups by id, name, `groupIdIn` | `GET /Groups?filter=…` |
| groups of a user (`groupMember`) | `GET /Groups?filter=members[value eq "<scim id>"]` (default), or the user's `groups` claim (`membership-source: user-groups`) |
| members of a group (`memberOfGroup`) | `GET /Groups/<id>`, then `GET /Users/<member id>` per member; the other criteria and the ordering are applied by the plugin |

Like patterns: `%x%` (co), `x%` (sw), `%x` (ew), `x` (eq), `%` (pr); a `%` inside the pattern fails
with `BadUserRequestException`. Queries ordered by more than one attribute, and queries when the
engine's authorization is on, read the matching resources completely and order, filter and page them
in the plugin (SCIM sorts by one attribute, and paging must follow the authorization filter).

Not supported, and failing with a `BadUserRequestException` instead of returning something wrong:
native user queries, `potentialStarter` and tenant criteria.

## Installation

**Spring Boot** (Operaton Spring Boot starter 2.x):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.identity-scim</groupId>
  <artifactId>identity-scim-plugin-spring-boot-starter</artifactId>
  <version>0.2.1</version>
</dependency>
```

and set at least `operaton.extensions.plugin.identity-scim.base-url` and the credentials. The
starter registers the plugin as a `ProcessEnginePlugin` bean; invalid configuration fails the
application at startup.

**Plain engine**: add `identity-scim-plugin` and register the plugin:

```java
ScimIdentityProviderPlugin plugin = new ScimIdentityProviderPlugin();
plugin.setBaseUrl("https://scim.example.com/v2");
plugin.setBearerToken(System.getenv("SCIM_TOKEN"));
configuration.getProcessEnginePlugins().add(plugin);
```

or in `operaton.cfg.xml`:

```xml
<property name="processEnginePlugins"><list>
  <bean class="io.github.kthoms.operaton.plugin.identityscim.ScimIdentityProviderPlugin">
    <property name="baseUrl" value="https://scim.example.com/v2"/>
    <property name="bearerToken" value="${scim.token}"/>
  </bean>
</list></property>
```

**Shared engine / distribution**: put the jar into the container's `lib/` and add the plugin class
and its properties to the `process-engine` element of `bpm-platform.xml`. The engine converts a plugin
property only to `int`, `long`, `float` or `boolean` and otherwise passes the text on, which covers every
setting except `customHeaders`: there the property is `customHeadersLines`, one `Name=value` per line (blank
lines and `#` lines are ignored; a malformed text stops startup with a message naming the property and the
line, never the value). The engine reads each `<property>` text as written, so it is not trimmed (`<property name="maxAttempts"> 5 </property>` fails with a number format error; the text setters below strip their own elements), and it resolves `${name}` against the JVM's system properties (an undefined name becomes the empty string); this was checked in the engine sources of 2.0, 2.1 and 2.2. Jackson comes
from the engine (the dependency is `provided`); there are no other dependencies. Use one plugin
instance per engine.

## Usage

Once registered, the engine's identity service reads from SCIM:

```java
identityService.createUserQuery().memberOfGroup("approvers").list();
identityService.createGroupQuery().groupMember("alice").list();
```

```xml
<userTask id="approve" name="Approve expense" operaton:candidateGroups="approvers"/>
```

`approvers` is the group id: by default the SCIM `displayName` of the group. Whoever the server lists
as a member of that group is a candidate; `taskService.createTaskQuery().taskCandidateUser("alice")`
resolves it. Authorizations can be granted to the group ids as usual and apply to the members; set
`operaton-admin` (the engine's administrator group) as a SCIM group for administrators (register
`AdministratorAuthorizationPlugin` so it gets its authorizations, as the example does).

### Authorization of directory reads

With the engine's authorization enabled and a user authenticated, user queries return the
authenticated user itself plus every user the user has the READ permission on (resource `USER`);
group queries return the groups with READ permission (resource `GROUP`). Counts and pages follow
this filter. Set `authorization-check-enabled: false` to make the directory readable to everyone.

### Password check

`identityService.checkPassword` (used by the webapps' login) is answered by `password-check`:

- `unsupported` (default): throws an `IdentityProviderException` saying so. SCIM defines no credential check, so nothing is guessed.
- `oauth-password`: verifies the password at an OAuth 2.0 token endpoint with the resource owner password credentials grant (RFC 6749, 4.3). The user must exist in SCIM first; the SCIM user id is sent as `username`. A `200` answer means valid; `invalid_grant` (status 400 or 401) means wrong; any other answer (a misconfigured client, a server error, no connection) throws. Passwords are never logged, cached or stored. The grant is deprecated by OAuth 2.1 and unsupported by some identity providers: prefer SSO.

The source plugin's optional `/Users/.search` password filter is not ported: it sends the password to the SCIM server in a non-standard request.

### Failures

Every unexpected answer fails the query with an `IdentityProviderException` that names the request
and the server's `detail`: a status other than 200 (401, 403, 404, 429, 5xx), a body that is not a JSON
object, a list response without `totalResults`, a user without a value for the id attribute,
ambiguous ids, timeouts, connection errors. Nothing is retried except one renewal of an expired OAuth2
token. Where the failure happens inside a task query's parameters the engine wraps it in a
`ProcessEnginePersistenceException`; the `IdentityProviderException` is its root cause.
A member or group reference that points to a resource the server no longer has (404) is skipped with a
`WARN` log.

## Configuration

Plugin properties (setters on `ScimIdentityProviderPlugin`; enumerations as strings, case-insensitive,
`-` or `_`). Spring Boot: `operaton.extensions.plugin.identity-scim.<name>` in kebab-case; durations
(`connect-timeout`, `request-timeout`, `cache.ttl`) as `10s`; the groups below are nested (`oauth2.token-url`,
`user.id-attribute`, `group.base-filter`, `cache.max-entries`, `password-check.mode`, …). Secrets are never defaulted and never logged.

| Plugin property (Spring Boot) | Default | Meaning |
|---|---|---|
| `baseUrl` (`base-url`) | required | Base URL of the SCIM service, e.g. `https://scim.example.com/v2`. Plain `http` to a non-loopback host needs `allow-insecure-http`. |
| `allowInsecureHttp` (`allow-insecure-http`) | `false` | Allows `http://` URLs (base URL and token URLs) for a host that is not a loopback address, and logs a warning at startup. Without it, plain http is accepted for `localhost`, `127.x.x.x`, `::1` and `0:0:0:0:0:0:0:1` only, so credentials and directory data do not travel in clear text. Only `http` and `https` are accepted either way. Upgrading from earlier versions: a plain `http://` URL to a non-loopback host (for example a Docker service name such as `http://minio:9000`) is now refused at startup; set `allow-insecure-http=true` for it, or use `https`. |
| `usersEndpoint`, `groupsEndpoint` (`users-endpoint`, `groups-endpoint`) | `/Users`, `/Groups` | Resource paths below the base URL. |
| `authenticationType` (`authentication-type`) | `bearer` | `none`, `bearer`, `basic` or `oauth2` (client credentials). |
| `bearerToken` (`bearer-token`) | | Token for `bearer`. |
| `username`, `password` | | Service account for `basic`. |
| `oauth2TokenUrl`, `oauth2ClientId`, `oauth2ClientSecret`, `oauth2Scope` (`oauth2.token-url`, …) | | Client credentials for `oauth2`. The token is fetched on first use, reused, renewed 30 s (at most half its lifetime) before it expires, and once after a 401. Concurrent queries share one token request; a query that waits for the token request of another thread waits at most `request-timeout` and then fails. |
| `userIdAttribute` (`user.id-attribute`) | `userName` | SCIM attribute that becomes the user id. |
| `userFirstNameAttribute`, `userLastNameAttribute` | `name.givenName`, `name.familyName` | First and last name. |
| `userEmailAttribute` | `emails.value` | Email. Multi-valued attributes on the path select the `primary` element, else `type=work`, else the first; `emails[type eq "work"].value` selects by a sub-attribute (filters are rewritten to `emails[type eq "work" and value eq "…"]`). Dotted URNs of extension schemas are not supported in paths. |
| `userGroupsAttribute` (`user.groups-attribute`) | `groups` | The user's group claim, for `membership-source: user-groups`. |
| `userBaseFilter` (`user.base-filter`) | none | SCIM filter every user request is restricted to, e.g. `active eq true`. |
| `groupIdAttribute` | `displayName` | SCIM attribute that becomes the group id (the value used in `candidateGroups` and authorizations). A group without a value for it fails the query. |
| `groupNameAttribute` | `displayName` | Group name. |
| `groupMembersAttribute` | `members` | Group attribute that lists members (`value`, optional `type`; only `User` members count). |
| `groupBaseFilter` (`group.base-filter`) | none | SCIM filter every group request is restricted to. |
| `membershipSource` (`membership-source`) | `group-members` | `group-members`: filter groups by `members[value eq "<id>"]`; `user-groups`: read the user's `groups` claim and fetch each group (for servers that cannot filter by member, e.g. Entra ID). |
| `pageSize` (`page-size`) | `100` | `count` per request when walking result sets. Servers that return fewer resources are followed. |
| `maxResponseBytes` (`max-response-bytes`) | `16777216` (16 MiB) | Most bytes read from one SCIM answer, long, 1 to 2147483638; other values stop the engine at startup. A larger answer, announced by `Content-Length` or read, fails the call with an `IdentityProviderException`; a non-2xx answer over the cap fails with its status (a `401` still renews the OAuth2 token first) and is not quoted. A large `pageSize` may need a higher value. |
| `connectTimeoutMillis`, `requestTimeoutMillis` (`connect-timeout`, `request-timeout`) | 10 s, 30 s | HTTP timeouts; `request-timeout` covers the whole exchange: the response headers and the complete body. |
| `cacheTtlMillis` (`cache.ttl`) | 60 s | Time to live of cached GET responses; `0` disables the cache. |
| `cacheMaxEntries` (`cache.max-entries`) | `500` | Maximum cached responses; the oldest is evicted. |
| `authorizationCheckEnabled` (`authorization-check-enabled`) | `true` | Filter user and group queries by READ permission when the engine's authorization is on. |
| `customHeaders` (`custom-headers.<name>`; `customHeadersLines` in `bpm-platform.xml`) | none | Extra headers on every SCIM request. `Authorization` is rejected unless `authenticationType=none`. |
| `passwordCheck` (`password-check.mode`) | `unsupported` | `unsupported` or `oauth-password`. |
| `passwordTokenUrl`, `passwordClientId`, `passwordClientSecret`, `passwordScope` (`password-check.*`) | | Token endpoint and client of `oauth-password` (token URL and client id required). |
| (`enabled`) | `true` | Spring Boot only: register the plugin. |

### Limits

An answer of an OAuth 2.0 token endpoint (client credentials and `oauth-password`) is read size-bounded: at most 64 KiB (`TokenEndpoint.MAX_BODY_BYTES`, a constant, not a property). An answer over it, announced by `Content-Length` or read, fails the call with an `IdentityProviderException` naming the endpoint and the cap; a non-2xx answer over it is not read and is classified by its status alone (a `401` or `400` over the cap is never taken for `invalid_grant`, so the password check fails with the status).

### Mapping to other servers

| Server | Typical settings |
|---|---|
| Keycloak (SCIM extension) | defaults |
| Okta | defaults; bearer token of an API service app |
| Microsoft Entra ID | `membership-source: user-groups` if the groups endpoint cannot filter by member; `authentication-type: oauth2` |

These are starting points, not verified against the products: the tests run against a SCIM stub
(in-JVM and WireMock), not against Entra ID, Okta or Keycloak.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): an expense approval process whose approvers and finance clerks come from a
SCIM server (a WireMock container with mappings). A user task is assigned to the SCIM group
`approvers`, the SCIM group `operaton-admin` administers the engine, and Cockpit/Tasklist login checks
passwords at a stand-in token endpoint. Run it from the extension's root with `cd plugins/identity-scim`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`;
`./mvnw verify` runs it end to end with Testcontainers.

## Development

```bash
cd plugins/identity-scim   # the extension's root, with its own Maven Wrapper
./mvnw -B verify          # whole extension incl. the example (Docker needed)
./mvnw -B -pl identity-scim-plugin -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

### Tests

- Unit tests of the filter translation, attribute paths, cache, HTTP client (authentication types, errors, timeouts, caching, OAuth2 renewal) and directory (paging, filters, membership strategies) against `FakeScimServer`, a SCIM server in the test JVM that evaluates real SCIM filters, so a malformed filter fails the test.
- Engine tests with `ProcessEngineExtension` and H2: user and group queries, task candidates, read-only behaviour, unsupported queries, authorization (READ grants to SCIM users and groups, administrator group), OAuth2 access with `user-groups` membership and the password check.
- `ScimWireMockIT`: the same plugin against the `wiremock/wiremock` container, asserting path, filter, paging and header on the wire.

### Design decisions (best guesses)

- **Port, not a copy.** The source ([cibseven engine-plugins/identity-scim](https://github.com/cibseven/cibseven/tree/main/engine-plugins/identity-scim), Apache-2.0) was adapted to Operaton packages and APIs; ported files keep the CIB header with a "Ported from" line and a list of changes, see [NOTICE](NOTICE). Changed on purpose: the JDK `HttpClient` replaces the shaded Apache HttpClient 5; one client and cache per plugin instead of per session (the original opened a connection pool per command); authorization filtering happens before paging so pages and counts agree; the other criteria of a member-of-group query are applied (the original ignored them); a missing id attribute and every malformed answer fail instead of falling back or being logged; `checkPassword` no longer answers `true` for every existing user when authentication is off; the write mode, basic-auth-only password protocol (`/Users/.search`), the trust-all TLS option and the cached password hash are not ported (use the JVM trust store for private CAs).
- **Group id default `displayName`** (the source used `externalId`, which most servers leave empty); so `candidateGroups="approvers"` works with names.
- **No retry/backoff** for 429 and 5xx: they fail the engine command loudly; put a gateway in front if you need it.
- **Group-claim mapping** means the choice of membership source and the claim attribute; renaming groups (SCIM name to a different engine group id) is done with `group-id-attribute`.
- **Tenants** are reported as none rather than failing, because the engine asks for them on authentication; tenant criteria fail.
- **Group members** are resolved with one request per member (cached); very large groups are slow when listed as users.

### Known limitations

- Read-only; no tenants; no native or `potentialStarter` queries; one engine per plugin instance.
- SCIM servers differ: the plugin needs `filter` on users and groups, `startIndex`/`count`, `totalResults`, and (for `group-members`) a filter on `members[value eq …]`. Sorting is optional on the server side; `sortBy` is only sent for a single ordering attribute.
- Not verified against Entra ID, Okta or Keycloak themselves, only against the stubs.

## Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of the plugin | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of `preInit`, where the plugin sets the identity provider session factory | pre-approved: no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.identity.ReadOnlyIdentityProvider` | the provider contract `ScimIdentityProviderSession` implements; the engine calls it for user, group and tenant lookups | none found: the public identity package has the consumer side (`IdentityService`, `UserQuery`), no provider interface | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.Session`, `org.operaton.bpm.engine.impl.interceptor.SessionFactory` | `ScimIdentityProviderFactory` creates the session for each engine call | none: the identity provider session factory is set on the impl configuration only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.identity.IdentityProviderException` | thrown for every SCIM failure (`ScimHttpException` extends it), so the engine reports it as an identity failure | none: the provider contract declares this exception | no (grandfathered) |
| `org.operaton.bpm.engine.impl.Page`, `org.operaton.bpm.engine.impl.Direction`, `org.operaton.bpm.engine.impl.QueryOrderingProperty`, `org.operaton.bpm.engine.impl.UserQueryProperty`, `org.operaton.bpm.engine.impl.GroupQueryProperty` | paging and sort mapping of `ScimUserQuery` and `ScimGroupQuery`, so SCIM results follow the engine query contract | none found: the provider's query contract is typed on these (not checked against the public `UserQuery` and `GroupQuery` interfaces) | no (grandfathered) |
| `org.operaton.bpm.engine.impl.UserQueryImpl`, `org.operaton.bpm.engine.impl.GroupQueryImpl`, `org.operaton.bpm.engine.impl.TenantQueryImpl` | base classes of `ScimUserQuery`, `ScimGroupQuery` and `ScimTenantQuery` | none found: same reason as the query contract above | no (grandfathered) |
| `org.operaton.bpm.engine.impl.interceptor.CommandExecutor`, `org.operaton.bpm.engine.impl.interceptor.CommandContext` | the executor the SCIM queries are built on, and the command context used for the per-user and per-group authorization check | none found: the public API exposes no command context | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `ScimIdentityProviderSession` reads the current engine configuration and command context | none found: `ProcessEngineContext` manages the context lifecycle only | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.UserEntity`, `org.operaton.bpm.engine.impl.persistence.entity.GroupEntity` | the user and group objects the provider returns, built from the SCIM resources | none found: the provider contract returns these entities (not checked against the public `User` and `Group` interfaces) | no (grandfathered) |
| `org.operaton.bpm.engine.impl.plugin.AdministratorAuthorizationPlugin` (`example/src/main` only) | the example grants the administrator group full rights through the engine's built-in plugin | partial: the public `AuthorizationService` can create the same grants per resource; not used in the example | no (grandfathered) |

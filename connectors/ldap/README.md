# LDAP connector

Search, read, add, modify, delete and authenticate entries in an LDAP directory from BPMN service tasks.

## When to use

Use it when a process has to work with directory data: look up a user or a group, create an account for a new
employee, change group membership, remove an account when someone leaves, or check a user's password. It talks
to any LDAPv3 server (OpenLDAP, Active Directory, 389 Directory Server, ApacheDS, ...).

Connector ids and what they do:

| Connector id | Operation |
|---|---|
| `ldap-search` | Search below a base with a filter; returns the entries (a list, or at most one) |
| `ldap-read` | Read one entry by DN |
| `ldap-add` | Create an entry |
| `ldap-modify` | Add, replace or remove attribute values of an entry |
| `ldap-delete` | Delete an entry, optionally with its whole subtree |
| `ldap-authenticate` | Check a user's password with a bind (by DN, or by finding the user with a filter first) |

**This is not an identity provider.** Operaton core has an LDAP identity plugin
(`LdapIdentityProviderPlugin`) that lets the engine and its web applications authenticate users and read
users, groups and group membership from a directory. Use that to log into Cockpit and Tasklist and for
candidate users and groups of user tasks. Use this connector for the directory operations a *process* performs
as part of its work.

Do not use it for bulk exports (results become process variables; a search returns at most 1000 entries by
default), for paged or very large searches, or to check passwords of your application's end users on every
request (use your application's identity provider; the connector is for process steps).

### Filter and DN injection

A value that reaches a filter or a DN as plain text can change what is searched or which entry is addressed
(`*)(uid=*` in a login name, `x,ou=admins` in a DN). The connector closes both:

- **Filters** are templates with `{name}` placeholders. Each value is escaped per RFC 4515 (`*`, `(`, `)`, `\`
  and NUL become hex escapes), so a value is always matched as literal text. Escaping is on by default;
  `escapeFilterValues=false` inserts values verbatim and is only for trusted input. Never concatenate a
  process variable into the `filter` text itself with `${...}`.
- **DNs** that contain process data are built with `LdapDns.child(parentDn, "uid", value)` (escapes per
  RFC 4514), not by string concatenation. Expose it to the model through a bean, as the example does
  (`${directory.userDn(uid)}`). A `dn` input is parsed and rejected when it is not a valid DN.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.ldap</groupId>
  <artifactId>ldap-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

You also need the Operaton Connect plugin (`operaton-engine-plugin-connect`). Register the plugins in the engine
configuration:

```java
LdapConnectionProperties directory = new LdapConnectionProperties();
directory.setUrl("ldaps://ldap.example.org");
directory.setBindDn("cn=svc-operaton,ou=services,dc=example,dc=org");
directory.setBindPassword(password);
directory.setBaseDn("dc=example,dc=org");

LdapConnectorPlugin ldap = new LdapConnectorPlugin();
ldap.setConnections(Map.of("default", directory));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(ldap);
// after engine.close(): ldap.close()
```

The engine never closes the plugin: with the plain engine **you must call `ldap.close()` after closing the engine**,
or the pools' threads and sockets stay behind. The Spring Boot starter closes them when the application context closes.

Outside a process engine command (a Java bean or a delegate that calls `LdapOperations.current()` from a thread that
is not running a command) there is no engine to find the connections by. Register a registry for such calls with
`LdapConnectors.setShared(registry)` (and `clearShared(registry)` when you close it); without one the call fails with a
message that says so. Inside a command the registry of the running engine is always used.

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.ldap</groupId>
  <artifactId>ldap-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      ldap:
        connections:
          default:
            url: ldaps://ldap.example.org
            bind-dn: cn=svc-operaton,ou=services,dc=example,dc=org
            bind-password: ${LDAP_PASSWORD:}
            base-dn: dc=example,dc=org
```

Shared engine / distribution: put `ldap-connector-0.1.0.jar` and its dependency `unboundid-ldapsdk` into the
engine's `lib/` folder, add `operaton-engine-plugin-connect` if it is not there yet, and register
`io.github.kthoms.operaton.connector.ldap.LdapConnectorPlugin` as a process engine plugin in `bpm-platform.xml`.
The plugin has a `connections` map property, which a plugin entry in XML cannot fill; configure it from a small
subclass or from the Spring Boot starter.

## Usage

Inputs are given as `operaton:inputParameter`s of the connector; outputs are mapped with
`operaton:outputParameter`. Every connector takes `connection` (name of a configured connection, default
`default`).

```xml
<bpmn:serviceTask id="find-user" name="Find user">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>ldap-search</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="filter">(&amp;(objectClass=inetOrgPerson)(uid={uid}))</operaton:inputParameter>
        <operaton:inputParameter name="uid">${uid}</operaton:inputParameter>
        <operaton:inputParameter name="attributes">uid,cn,mail</operaton:inputParameter>
        <operaton:inputParameter name="resultFormat">SINGLE_ENTRY</operaton:inputParameter>
        <operaton:inputParameter name="singleValues">true</operaton:inputParameter>
        <operaton:outputParameter name="user">${result}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

`${user.cn}` and `${user.mail}` are now available. An entry is a map: `dn` plus one key per attribute.

### ldap-search

| Input | Default | Meaning |
|---|---|---|
| `filter` | required | Filter template, for example `(&(objectClass=person)(uid={uid}))` |
| `uid`, or any other name; or `parameters` (a map) | | Values of the `{name}` placeholders. Every input that is not one of the connector's own inputs is a candidate; `parameters` entries win. A placeholder without a value fails the task. |
| `escapeFilterValues` | `true` | Escape values per RFC 4515. `false` inserts them verbatim (unsafe for untrusted input). |
| `base` | the connection's `base-dn` | Search base DN |
| `scope` | `sub` | `base`, `one` or `sub` |
| `attributes` | all user attributes, except credentials | List or comma-separated names to return. Without it, credential attributes (`userPassword`, `unicodePwd`, `authPassword`, `sambaNTPassword`, `sambaLMPassword`) are left out of the result, so password hashes do not end up in process variables and history; list one explicitly (`attributes: uid,userPassword`) to get it. Prefer a service account that cannot read credentials at all. |
| `singleValues` | `false` | `true`: an attribute with exactly one value is a string instead of a one-element list |
| `sizeLimit` | the connection's `default-size-limit` (1000) | Maximum entries; 0 is unlimited (the server may still impose its own limit) |
| `timeLimit` | the connection's `default-time-limit` | Server-side time limit in seconds |
| `truncate` | `false` | `true`: return the entries found when the size limit is hit and set `truncated`; `false`: fail |
| `resultFormat` | `LIST` | `LIST`: a list of entries; `SINGLE_ENTRY`: one entry or `null`, fails if several match |
| `allowEmpty` | `true` | `false`: fail when nothing matches |
| `emptyResultErrorCode` | | Throw a BPMN error with this code when nothing matches (catch it with an error boundary event) |

Outputs: `result`, `entryCount`, `truncated`, `referenceCount` (search result references to other servers, which are not
followed and are not part of `result`; `0` unless the directory returns continuation references).

### ldap-read

Inputs: `dn` (required), `attributes` (credential attributes are left out unless listed, as for `ldap-search`), `singleValues`, `allowMissing` (default `false`: a missing entry fails the
task), `notFoundErrorCode` (BPMN error instead of a failure). Outputs: `result` (the entry or `null`), `found`.

### ldap-add

Inputs: `dn` (required), `attributes` (a map of attribute name to a value or a list of values; include
`objectClass`), `secretAttributes` (a map of attribute name to the *name of a transient variable* holding the value,
for `userPassword` and the like, see [Passing secrets](#passing-secrets); an attribute is in `attributes` or in
`secretAttributes`, not both), `alreadyExistsErrorCode` (BPMN error if the entry exists; otherwise the task fails). Output: `dn`.

```xml
<operaton:inputParameter name="attributes">
  <operaton:map>
    <operaton:entry key="objectClass"><operaton:list><operaton:value>top</operaton:value><operaton:value>inetOrgPerson</operaton:value></operaton:list></operaton:entry>
    <operaton:entry key="uid">${uid}</operaton:entry>
    <operaton:entry key="cn">${givenName} ${surname}</operaton:entry>
    <operaton:entry key="sn">${surname}</operaton:entry>
  </operaton:map>
</operaton:inputParameter>
```

### ldap-modify

Inputs: `dn` (required) and at least one of:

| Input | Meaning |
|---|---|
| `add` | Map of attribute to value(s) to add (at least one value) |
| `replace` | Map of attribute to value(s); replaces all values of the attribute |
| `remove` | A list of attribute names to remove completely, or a map of attribute to the value(s) to remove |
| `replaceSecrets` | Map of attribute to the *name of a transient variable*; replaces the attribute with the secret, see [Passing secrets](#passing-secrets) |
| `modifications` | A list of maps `{operation: add\|replace\|remove, attribute: ..., values: ...}`, applied first, in order |

A `null` value never changes anything silently: `replace: {mail: ${mail}}` with `mail` null **fails** instead of deleting
the attribute. To delete the values of an attribute with `replace`, give an explicit empty list; `remove` without
values (a name in the list form, or a `modifications` element with `operation: remove` and no `values` key) removes
the whole attribute. A `modifications` element for `add` or `replace` without `values` fails.

The changes are one atomic LDAP modify operation. Also `allowMissing` and `notFoundErrorCode` as for `ldap-read`.
Output: `modified` (`false` only when the entry is missing and `allowMissing` is set).

### ldap-delete

Inputs: `dn` (required), `recursive` (default `false`: an entry with children fails with a hint; `true` deletes the
entry and everything below it, deepest first, one delete per entry, **not atomic**), `allowMissing`,
`notFoundErrorCode`. Output: `deleted`.

### ldap-authenticate

Checks a password with a simple bind on a pooled connection that is bound as the service account again
afterwards. Inputs: `passwordVariable` (the name of a transient variable holding the password, see
[Passing secrets](#passing-secrets); or `password` for a value that is not a secret in your setup), never empty: an
empty password would be an anonymous bind, which succeeds on most servers, so it fails the task. Give exactly one of the
two, and either `dn`, or `filter` (as for `ldap-search`, with
`base`, `scope` and the placeholder values) that must match exactly one entry. Outputs: `authenticated`
(`false` for a wrong password or an unknown user; any other failure, for example an unreachable server, fails the
task), `dn` (the user's DN, `null` if not found; it is returned for a wrong password too, so a model that shows
`authenticated=false` to an end user must not also show `dn`).

### Passing secrets

A password should never be stored in the engine's tables. Start the instance with a **transient** variable
(`Variables.stringValue(secret, true)`): it exists only in the transaction of the call that set it and is never
persisted nor historised. The input parameters of a connector are evaluated into the connector's own scope and are not
variables of the instance, so `<operaton:inputParameter name="password">${pw}</operaton:inputParameter>` with a
transient `pw` leaves no trace either (the tests scan all runtime variables, historic variables and variable updates
for the value). That form cannot tell a transient source from a persistent one, though. Therefore the connector
accepts the *name* of the variable and reads it itself, and **refuses a variable that is not transient** (and a missing
one): this is the recommended way to pass secrets.

```xml
<operaton:inputParameter name="passwordVariable">initialPassword</operaton:inputParameter>          <!-- ldap-authenticate -->
<operaton:inputParameter name="secretAttributes"><operaton:map>                                      <!-- ldap-add -->
  <operaton:entry key="userPassword">initialPassword</operaton:entry>
</operaton:map></operaton:inputParameter>
<operaton:inputParameter name="replaceSecrets"><operaton:map>                                        <!-- ldap-modify -->
  <operaton:entry key="userPassword">newPassword</operaton:entry>
</operaton:map></operaton:inputParameter>
```

and start the instance with a transient variable (`Variables.stringValue(secret, true)`). The connector fails the task
if the named variable is missing or **not transient**, so a persistent copy is never used by accident. A transient
variable exists only until the end of the transaction that created it, so everything that needs the secret must run in
that transaction (before the first wait state or asynchronous continuation). Secrets are kept out of exception
messages. Do not map a secret to an *output* variable of any task: output mappings are persisted. The connector does not
modify what the directory stores: use a server-side password-hashing overlay.

### Retries, idempotency and transactions

- A failed task is retried by the job executor. Directory writes are **not idempotent**: after a lost reply, a retried
  `ldap-add` fails with entryAlreadyExists (an incident, or the BPMN error if `alreadyExistsErrorCode` is set), a
  retried `ldap-delete` with noSuchObject (`deleted=false` with `allowMissing`, or the `notFoundErrorCode` error), and a
  retried `ldap-modify` that adds an existing value with attributeOrValueExists. `replace` and `remove` of a whole
  attribute can be repeated. Model the outcomes you can tolerate (`allowMissing`, the error codes) or make the step
  safe to repeat (`ldap-read` first).
- A **write is sent at most once per call**; the connector never resends it. After the server dropped a connection the
  call can fail with `server down` (result code 81) and the pool replaces the connection; the next call, for example
  the job retry, succeeds. A retry therefore cannot be mistaken for a business outcome. Reads (`ldap-search`,
  `ldap-read`, the bind of `ldap-authenticate`) are idempotent: the pool may resend one once when it finds its
  connection invalid before using it. A read that fails on a connection the server dropped is not resent; the task
  fails and the job retry succeeds.
- `ldap-delete` with `recursive` deletes entry by entry, deepest first, and is not atomic: a failure in the middle
  leaves the rest of the subtree. An entry that disappears during the deletion (deleted concurrently) is skipped.
- **LDAP writes are not part of the engine transaction.** If a later task in the same transaction fails and the engine
  rolls back, the entry that `ldap-add` created stays in the directory. Put a wait state or `asyncBefore` after a
  directory write, or model the compensation.

### Errors

A failed call throws `LdapConnectorException` (the task fails, the job retries and creates an incident). Its
message names the operation, the LDAP result code and the server's message, never a password;
`getResultCode()` returns the numeric LDAP result code (RFC 4511). Cases you can model are mapped to BPMN
errors through the `...ErrorCode` inputs above.

## Configuration

Under `operaton.extensions.connector.ldap.*` with the Spring Boot starter; the same names are setters of
`LdapConnectionProperties` (camelCase) for the plain plugin.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Enables the auto-configuration (starter only) |
| `connections.<name>.url` | required | `ldap://host[:389]` or `ldaps://host[:636]` |
| `connections.<name>.bind-dn` | | Service account DN; empty for an anonymous connection |
| `connections.<name>.bind-password` | | Password of the service account; required with `bind-dn`, never logged |
| `connections.<name>.base-dn` | | Search base for calls without `base` |
| `connections.<name>.start-tls` | `false` | Upgrade `ldap://` with StartTLS (not with `ldaps://`) |
| `connections.<name>.trust-store` | JVM default trust | Trust store file with the server's CA certificate |
| `connections.<name>.trust-store-password` | | Required with `trust-store` |
| `connections.<name>.trust-store-type` | `PKCS12` | Trust store type |
| `connections.<name>.verify-hostname` | `true` | Check the server certificate against the host name of the URL |
| `connections.<name>.connect-timeout` | `10s` | Connect timeout |
| `connections.<name>.response-timeout` | `30s` | Wait for the directory's reply; `0` waits forever |
| `connections.<name>.max-connections` | `4` | Pool size |
| `connections.<name>.verify-on-startup` | `true` | Connect and bind when the engine starts, so a wrong URL, certificate or password stops the start; `false` connects on first use |
| `connections.<name>.default-size-limit` | `1000` | Entries a search may return; 0 unlimited |
| `connections.<name>.default-time-limit` | `0s` | Server-side search time limit; 0 is the server default |

Connections are named; a call selects one with `connection` (default `default`). Plain `ldap://` sends the
bind password in clear text (a warning is logged at startup for a `bind-dn` on plain `ldap://`): use `ldaps://` or
`start-tls` outside a trusted network. The `url` holds scheme, host and port only: credentials in the URL
(`ldaps://user:pw@host`) and a path or query (a base DN) are rejected. Referrals are not followed; search result
references are counted in `referenceCount`.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): employee onboarding: check that the username is free, create the directory account, add it
to the staff group and verify the first login, against an OpenLDAP server.

## Development

```bash
cd connectors/ldap   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl ldap-connector -am verify -Doperaton.version=2.0.0   # another Operaton version
```

Docker is needed for the integration tests (`OpenLdapIT`, the example's `ExampleApplicationIT`).

Tests: unit tests of the filter escaping, DNs and settings; engine tests that run every connector from BPMN in an
embedded engine against UnboundID's in-memory directory server (including LDAPS and StartTLS with a generated
certificate); `OpenLdapIT` runs every operation against a real OpenLDAP server (Testcontainers,
`bitnamilegacy/openldap`, seeded from an LDIF).

Design notes and best guesses:

- **Test image:** `bitnamilegacy/openldap` is the only OpenLDAP image found that initialises on both amd64 and arm64
  (`osixia/openldap` fails during setup on arm64). The namespace is a frozen copy and gets no fixes; it is used only in
  tests and the example's `compose.yaml`, so a replacement is a test-only change.
- **Library:** UnboundID LDAP SDK 7.x (`com.unboundid:unboundid-ldapsdk`). It is offered under Apache-2.0, GPLv2
  and LGPLv2.1; this extension uses it under Apache-2.0. It provides connection pooling, TLS and a
  standards-conform filter and DN model. Plain JNDI was not chosen: no pooling, awkward error handling.
- **One connector id per operation** (`ldap-search`, ...) so the BPMN reads like the intent; they share one
  request/response class and the operations in `LdapOperations`.
- **Entry shape:** attribute values are lists of strings (a stable type regardless of how many values an entry
  has); `singleValues=true` flattens one-element lists. Values that are not valid UTF-8 are Base64 encoded.
- **No Java delegates** (unlike the JDBC connector): the six operations take structured inputs (maps, lists) that
  `operaton:field` expressions express poorly, and the connector covers them. `LdapOperations` is public, so a
  delegate can call it directly.
- **Authentication** is a bind on a pooled connection followed by the SDK's revert to the service account, so
  user binds never leave a pooled connection with the user's identity.
- **Not done:** paged results, modify-DN (rename/move), SASL mechanisms other than simple bind, referral
  chasing, LDAP controls and extended operations. Each fails loudly by not being offered; none is silently ignored.
- **Process engine plugin and static registry:** the Operaton Connect SPI instantiates connectors through
  `ServiceLoader`, so the connections are found through `LdapConnectors` by engine name, exactly as in the JDBC
  connector.
- **Dependency license:** `unboundid-ldapsdk` Apache-2.0 (see above). No code is ported from another project.

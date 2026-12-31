# Keycloak Admin connector

Creates, updates, disables, deletes and finds Keycloak users, manages their group memberships and realm and client roles, sends required-action emails and logs out their sessions through the Keycloak Admin REST API from BPMN service tasks.

## When to use

Use it when a process manages people's accounts in Keycloak. Typical cases:

- the onboarding of an employee: create the user, add them to the department group, grant the roles, and send the "verify your email and set a password" email
- the offboarding of an employee: disable the account, end every session, revoke roles, and delete the account after a retention period
- account requests with an approval step
- contractor accounts with an end date

The connector calls the [Keycloak Admin REST API](https://www.keycloak.org/docs-api/latest/rest-api/index.html) directly with the JDK HTTP client, without the Keycloak admin client library. It signs in as a confidential client's service account (OAuth 2.0 client credentials) and caches the access token until shortly before it expires.

**What to expect from a change in Keycloak.** Keycloak is not part of the engine's transaction. When a later step fails and the engine rolls back, the users, groups, roles and emails already created or sent stay as they are. A failed job is run again by the engine's retry cycle, so every operation runs *at least once*:

- **Same result when run again:** update, disable, find, groups add and remove, realm and client roles add and remove, and logout.
- **Different result when run again:**
  - create answers 409 `CONFLICT` once the user exists
  - delete answers 404 `NOT_FOUND` once the user is gone
  - the execute-actions email sends a second email

Mark every service task `operaton:asyncBefore="true"` and model the 409 and 404 answers. [Repeated service tasks and duplicate side effects](#repeated-service-tasks-and-duplicate-side-effects) has the details.

The connector does not cover the other direction:

- Keycloak as the engine's identity provider (users logging in to Cockpit and Tasklist) is [operaton/operaton-keycloak](https://github.com/operaton/operaton-keycloak).
- Keycloak events that should start processes need a Keycloak event listener SPI.

It also does not cover the whole Admin API. There are no realm, client or identity-provider changes, no password setting, no group or role creation, and no user search beyond an exact user name or email. Call those through the Operaton HTTP connector if you need them.

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`). It is `provided` here, so add it yourself if your application does not have it. The only runtime dependency is `jackson-databind` 2.x.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.keycloak-admin</groupId>
  <artifactId>keycloak-admin-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one connection (see [Configuration](#configuration)). The application refuses to start without one, so a project that has the starter on its classpath but no Keycloak must set `operaton.extensions.connector.keycloak-admin.enabled=false`.

The starter also registers one delegate bean per operation:

- `userCreateDelegate`
- `userUpdateDelegate`
- `userDisableDelegate`
- `userDeleteDelegate`
- `userFindDelegate`
- `userGroupsAddDelegate`
- `userGroupsRemoveDelegate`
- `userRealmRolesAddDelegate`
- `userRealmRolesRemoveDelegate`
- `userClientRolesAddDelegate`
- `userClientRolesRemoveDelegate`
- `userExecuteActionsEmailDelegate`
- `userLogoutDelegate`

The registry bean is closed by Spring when the application stops.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.keycloak-admin</groupId>
  <artifactId>keycloak-admin-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
KeycloakAdminConnectionConfig acme = new KeycloakAdminConnectionConfig();
acme.setServerUrl("https://sso.acme.example");
acme.setRealm("acme");
acme.setClientId("operaton-provisioning");
acme.setClientSecret(System.getenv("KEYCLOAK_CLIENT_SECRET"));
// what processes may grant; empty lists refuse every role and group change, List.of("*") allows all
// (in a YAML or properties file write the single entry quoted: allowed-roles: ["*"])
acme.setAllowedRoles(List.of("employee", "intranet/reader"));
acme.setAllowedGroupPaths(List.of("/departments/engineering", "/departments/sales"));
KeycloakAdminPlugin keycloak = new KeycloakAdminPlugin();
keycloak.setConnections(Map.of("acme", acme));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(keycloak);
// after processEngine.close():
keycloak.close();
```

A plugin instance belongs to one engine: registering it with a second engine fails. `close()` closes the registry that the plugin built, so later calls fail instead of reaching Keycloak. A registry passed to the plugin's constructor stays open for its owner. `close()` is idempotent.

**Shared engine / distribution**: put these jars into the engine's `lib/`:

- `keycloak-admin-connector-VERSION.jar`
- `jackson-databind`, `jackson-core` and `jackson-annotations` 2.x, unless the engine already has them

The plugin's `connections` are objects. The `bpm-platform.xml` property mapping can only set text, int, long, float and boolean values, so it cannot set them. A shared engine therefore needs a small subclass of `KeycloakAdminPlugin` that builds its connection in the constructor from environment variables. Register it in `bpm-platform.xml` by its class name:

```java
public class EnvKeycloakAdminPlugin extends KeycloakAdminPlugin {
    public EnvKeycloakAdminPlugin() {
        this(System::getenv);
    }

    EnvKeycloakAdminPlugin(UnaryOperator<String> env) {
        KeycloakAdminConnectionConfig config = new KeycloakAdminConnectionConfig();
        config.setServerUrl(env.apply("KEYCLOAK_URL"));
        config.setRealm(env.apply("KEYCLOAK_REALM"));
        config.setClientId(env.apply("KEYCLOAK_CLIENT_ID"));
        config.setClientSecret(env.apply("KEYCLOAK_CLIENT_SECRET"));
        setConnections(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvKeycloakAdminPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine. This connection sets no `allowed-roles` and no `allowed-group-paths`, so it refuses every role and group change; call `config.setAllowedRoles(...)` and `config.setAllowedGroupPaths(...)` in the constructor for the processes that need them. The test `SharedEnginePluginTest` registers exactly this class.

**Keycloak side**:

1. In the realm whose users the processes manage, create a client, for example `operaton-provisioning`. Turn *Client authentication* and *Service accounts roles* on, and turn *Standard flow* and *Direct access grants* off.
2. Copy the client's secret from the *Credentials* tab into the connection's `client-secret`.
3. Under *Service accounts roles*, assign the roles of the client `realm-management` that the processes need, and only those. Never assign `realm-admin`.

| Operations | `realm-management` roles |
|---|---|
| user create, update, disable and delete; groups add and remove; realm and client roles add and remove; execute-actions email; logout | `manage-users` (with `view-users` for the reads these operations make) |
| `keycloak-admin-user-find`, and look-ups by `username` | `view-users` (or `query-users`) |
| groups given as a path (`/departments/engineering`) | `query-groups` |
| realm roles | `view-realm` |
| client roles (look-up of the client by its client id) | `view-clients` (or `query-clients`) |

The realm also needs some settings for the operations to work:

- **Service account in another realm.** The service account may live in another realm than the users, when that realm grants it access. Set `auth-realm` to the realm of the client, for example `master`.
- **Email.** Sending emails needs the realm's SMTP server (*Realm settings → Email*).
- **Free user attributes.** `attributes` only work when the realm's user profile allows them. Either declare each attribute in *Realm settings → User profile*, or set *Unmanaged attributes* to *Enabled*. Otherwise Keycloak 24 and newer silently drop undeclared attributes.

## Usage

### Parameters

Every parameter, for the connectors and the delegates:

| Parameter | Type | Default | Meaning |
|---|---|---|---|
| `connection` | text | `default-connection`, or the only connection | The name of a configured connection. Every process model can name every configured connection, so give the engine only connections that all deployed models may use. |
| `bpmnErrorOn` | list of `BAD_REQUEST`, `NOT_FOUND`, `CONFLICT` | none | Failures thrown as the BPMN error `KEYCLOAK_<KIND>`; see [Errors](#errors). |
| `resultPrefix` | text | `keycloak` | Delegates only: the prefix of the result variables (`keycloakUserId`, ...). |
| `userId` | text | | Keycloak's internal id of the user. Every operation except create and find takes exactly one of `userId` and `username`. |
| `username` | text | | The user name. In create, the new user's name (required). In find, the name to match. Elsewhere, the user is looked up with an exact match, and a name that matches nobody fails with `NOT_FOUND`. |
| `email` | text | | Create and update: the user's email. Find: the email to match (ignores case). |
| `firstName`, `lastName` | text | | Create and update. On update, an empty or blank text clears the field and `null` (or an absent parameter) leaves it unchanged. The same holds for `email`. |
| `enabled` | boolean | `true` on create | Create and update. |
| `emailVerified` | boolean | `false` on create | Create and update. `true` is refused unless the connection sets `allow-email-verified=true`; see [Security](#security). An update that changes `email` and does not give `emailVerified` sets it to `false`: the verification belongs to the old address. |
| `attributes` | map or JSON object; values text or list of text | | Create and update. On update, the given attributes replace those of the same name, `null` or an empty list removes one, and the others stay. Free attributes can include ones that other systems use for authorization; see [Security](#security). |
| `requiredActions` | list | | Create and update: actions the user must complete at the next login (`VERIFY_EMAIL`, `UPDATE_PASSWORD`, ...). Update replaces all. |
| `groups` | list, or one text | | Groups add and remove: group paths (`/departments/engineering`) or group ids. A text is one group, never split at commas. |
| `roles` | list, or one text | | Roles add and remove: role names, of the realm or of `client`. A text is one role, never split at commas. |
| `client` | text | | The client id (such as `intranet`). Client roles: the client of the roles. Execute-actions email: the client the user returns to. |
| `actions` | list or comma-separated text | | Execute-actions email (required): `VERIFY_EMAIL`, `UPDATE_PASSWORD`, `CONFIGURE_TOTP`, `UPDATE_PROFILE`, ... |
| `lifespan` | number (seconds) | Keycloak's default, 12 hours | Execute-actions email: how long the link is valid, 1 to 604800 (seven days). |
| `redirectUri` | text | | Execute-actions email: where the user lands afterwards. Needs `client`, and must be a valid redirect URI of that client. Do not register a wildcard redirect URI on that client; see [Security](#security). |

**Lists.** `groups` and `roles` hold names, and a name may contain a comma. They accept a list or a JSON array (`["a","b"]`), and a text is **one** name, taken whole and never split at commas. A value from process data therefore cannot add a second group or role: `engineering,/admins` is one (unknown) name. `requiredActions`, `actions` and `bpmnErrorOn` hold fixed keywords, which the connector validates, and accept a list, a JSON array or a text separated by `,`.

**Names that are `.` or `..`.** A user id, a role name, a client or any segment of a group path that is `.` or `..` is refused before any request, because a server resolves such a segment as a dot segment and the request would reach another resource (`DELETE /users/../groups/{id}`). Every other value, including `/`, `?`, `&`, `%2e%2e` and non-ASCII text, is percent-encoded and can only ever be a name.

A parameter name that the operation does not know (a typo such as `usrname`) makes a connector call fail with the list of known names, instead of being ignored. A delegate reads all local variables of its task, which include what the engine adds (in a multi-instance activity `loopCounter`, `nrOfInstances`, ... and the loop's element variable), so a delegate ignores names it does not know.

For both, a name that looks like a credential or an endpoint fails the call. Examples are `password`, `secret`, `clientSecret`, `clientId`, `token`, `authorization`, `apiKey`, `url`, `serverUrl`, `realm` and `authRealm`. Credentials, the server and the realm are connection configuration, never call input. This is also why the client of a client role is named `client` and not `clientId`.

### Security

What a process author can reach: only the Keycloak realm of the connections configured by name (the model cannot choose the host or the realm), with the rights of that connection's service account, restricted further by `allowed-roles` and `allowed-group-paths`. Both lists deny by default: a connection without `allowed-roles` refuses every role add and remove, and one without `allowed-group-paths` refuses every group membership change, each before any request and with a message naming the property. The single entry `*` allows every role, or every group; it must be the only entry, otherwise the engine does not start.

- **Names built from process data.** A model that builds a group path or role name from a variable (`/departments/${department}`) lets whoever sets the variable choose among all groups and roles the service account may grant. Validate the variable in the model, and list in `allowed-group-paths` and `allowed-roles` only the groups and roles the models may grant, whatever the variable holds; `*` gives that choice back to the variable. In `allowed-roles`, a realm role is listed by its name (`employee`) and a client role as `<clientId>/<roleName>` (`intranet/reader`), which matches the role of that client only, never a realm role or another client's role of the same name. The entry is split at its last `/`, so a client id may contain `/` (SAML clients often use a URL), but a role name containing `/` cannot be listed: such a role is refused unless the list is `*`. A composite role on the list also grants the roles it contains; the connector does not expand composites, so list a composite only when every role it contains may be granted. While `allowed-group-paths` lists paths, groups must be given as paths, not ids; with `*`, ids are accepted too.
- **`emailVerified`.** Other systems trust a verified email to link or sign in an account. Setting it to `true` from process data is refused unless the connection sets `allow-email-verified=true`. Leave it off unless the model's authors are trusted with that.
- **Free attributes.** `attributes` on create and update can set any attribute the realm's user profile allows, including ones that applications use for authorization. The guard is Keycloak's user profile: declare the attributes with the permissions you intend (administrator-only for the sensitive ones) and keep *Unmanaged attributes* disabled where you can.
- **Which user.** Every operation on an existing user (update, disable, delete, groups add and remove, realm and client roles add and remove, execute-actions email, logout) first reads the user with `GET /users/{id}`, inside the same `max-call-duration`, and refuses a service-account user: one whose user name starts with `service-account-` (Keycloak names it `service-account-<clientId>` and refuses to rename it), or that the representation links to a client with `serviceAccountClientId`. Keycloak 26.8 leaves that field out of `GET /users/{id}`, so there the name is what identifies the user, and an ordinary user created with that prefix is refused too. That covers the connection's own service account and every other client's, so a model cannot lock the connector or another client out; the refusal fails the job and names neither the user nor the client. Other users of the realm are accepted, including administrators when `realm` is `master`; validate the user in the model, and give the service account only the realm-management roles the models need.
- **Redirect URIs.** The actions email's `redirectUri` is passed on unchanged; Keycloak checks it against the valid redirect URIs of `client` and answers 400 when it does not match. A wildcard such as `https://*` or `https://app.example.com/*` lets a process (or an attacker who controls the variable) send the user's one-time link to another page; register exact URIs.
- **Link lifetime.** `lifespan` is capped at seven days.
- **Personal data in variables.** `keycloak-admin-user-find` returns the whole user record as `userJson`, and the other results hold user ids. These are personal data in a process variable and the history. Map only what a later step needs, and use a transient variable or a short history time to live for the rest.

### Operations

Parameters marked \* are required. "The user\*" means exactly one of `userId` and `username`.

| Connector id | Parameters | Response parameters |
|---|---|---|
| `keycloak-admin-user-create` | `username`\*, `email`, `firstName`, `lastName`, `enabled`, `emailVerified`, `attributes`, `requiredActions` | `userId` |
| `keycloak-admin-user-update` | the user\*, and at least one of `email`, `firstName`, `lastName`, `enabled`, `emailVerified`, `attributes`, `requiredActions` | `userId` |
| `keycloak-admin-user-disable` | the user\* | `userId` |
| `keycloak-admin-user-delete` | the user\* | `userId` |
| `keycloak-admin-user-find` | exactly one of `username` and `email` | `found`, and when found also `userId`, `username`, `email`, `firstName`, `lastName`, `enabled`, `emailVerified`, `userJson` |
| `keycloak-admin-user-groups-add` | the user\*, `groups`\* | `userId`, `groupCount` |
| `keycloak-admin-user-groups-remove` | the user\*, `groups`\* | `userId`, `groupCount` |
| `keycloak-admin-user-realm-roles-add` | the user\*, `roles`\* | `userId`, `roleCount` |
| `keycloak-admin-user-realm-roles-remove` | the user\*, `roles`\* | `userId`, `roleCount` |
| `keycloak-admin-user-client-roles-add` | the user\*, `client`\*, `roles`\* | `userId`, `roleCount` |
| `keycloak-admin-user-client-roles-remove` | the user\*, `client`\*, `roles`\* | `userId`, `roleCount` |
| `keycloak-admin-user-execute-actions-email` | the user\*, `actions`\*, `lifespan`, `client`, `redirectUri` | `userId` |
| `keycloak-admin-user-logout` | the user\* | `userId` |

**Update and disable** read the user, change the named fields and write the whole user back. Keycloak has no conditional update, so a change that someone else makes to the same user between the read and the write is overwritten.

**Find** answers `found = false` and nothing else when nobody matches, so map the other results only on the `found` path. More than one match fails the call instead of picking one. This can happen for an email in a realm that allows duplicate emails.

```xml
<bpmn:serviceTask id="createUser" name="Create user" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="username">${username}</operaton:inputParameter>
        <operaton:inputParameter name="email">${email}</operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorOn">CONFLICT</operaton:inputParameter>
        <operaton:outputParameter name="userId">${userId}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>keycloak-admin-user-create</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

**Delegates.** Every operation also exists as a `JavaDelegate` (`io.github.kthoms.operaton.connector.keycloakadmin.delegate.*Delegate`), for models that prefer `operaton:delegateExpression="${userCreateDelegate}"` or `operaton:class`. A delegate reads the same parameters from the task's input parameters. It writes the response parameters as process variables named `<resultPrefix><Name>`, for example `keycloakUserId` and `keycloakFound`.

**Long texts and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`, which holds 2000 characters on Oracle and 4000 on the other databases. The only result that can get long is `userJson` of `keycloak-admin-user-find`.

- **Delegates** store every text longer than `string-variable-limit` as an object value in the JSON data format, which reads back as the same `String`. The limit defaults to 2000 and may be 1 to 4000; any other value stops the start. This needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`). Without it, the call fails with an explanation instead of the database error.
- **Refusal before the call.** Create, delete and the execute-actions email give a different result when run again. Such a delegate is refused before the call when a user id (up to 255 characters) might not fit the limit and the engine has no JSON serializer.
- **Connectors** cannot do this conversion. Map `userJson` through Spin (`${S(userJson)}`), or use the delegate.

### Errors

Every failure is an exception whose message names the operation, the realm, the connection and the HTTP status. The message never contains the client secret, an access token or the input values of the call, because the incident message is stored in the engine database and shown in Cockpit. Keycloak's `errorMessage` is quoted only when it is a short sentence of letters and simple punctuation, such as "User exists with same username". That is a character filter: a text with digits or an `@` (an email address, an id) is left out, but a text that echoes a name made of letters only would pass. A failed service task fails its job, and the job retry cycle decides what happens next.

A failure can be handled in the model instead. Set `bpmnErrorOn` to a list of these kinds:

- `BAD_REQUEST` (400): for example an execute-actions email to a user without an email address, or an invalid redirect URI
- `NOT_FOUND` (404): an unknown user, group, role or client
- `CONFLICT` (409): the user name or email exists

A selected failure is thrown as the BPMN error `KEYCLOAK_<KIND>` (`KEYCLOAK_CONFLICT`, ...) and is caught by an error boundary event with that `errorCode`. Use `operaton:errorMessageVariable` to keep the message. A user that already exists is the typical case: the example routes it to a person who chooses another user name.

These failures are never BPMN errors, because they describe the configuration and not the process data:

- a refused token request (wrong client id or secret, or service accounts switched off)
- a missing realm-management role (403)
- a refusal before the call: a role or group outside `allowed-roles` or `allowed-group-paths` (or an empty list), or a service-account user
- rate limits
- server errors

### Repeated service tasks and duplicate side effects

A failed service task fails its job, and the engine's job retry cycle runs the task again. The engine rolls back its own transaction, but Keycloak cannot be rolled back.

| Operation | A repeat after the first call reached Keycloak... |
|---|---|
| `keycloak-admin-user-create` | fails with 409 `CONFLICT`. Route it with `bpmnErrorOn`, or look the user up first with `keycloak-admin-user-find`. |
| `keycloak-admin-user-delete` | fails with 404 `NOT_FOUND`. |
| `keycloak-admin-user-execute-actions-email` | sends a second email. |
| every other operation | has the same effect as the first call. |

The connector itself never repeats create, delete or the execute-actions email after a server error or a lost answer, nor after a 429 without `Retry-After`. Mark every service task `operaton:asyncBefore="true"`, so that a failure of a later step does not roll back to before an earlier one and repeat it.

### Retries and timeouts

**429 answers.** For the operations whose repeat has the same effect, a 429 is retried: the connector waits for the time in `Retry-After`, and without that header it backs off exponentially. Create, delete and the execute-actions email are retried after a 429 only when the answer carries a usable `Retry-After` (seconds or an HTTP date), the server's explicit statement that it refused the request and when to send it again. Without it the call fails at once and the job retry cycle takes over, because a proxy may have forwarded the request before it answered 429, and a repeat could send a second email (a repeated create fails with 409, a repeated delete with 404). Every retry happens at most `max-retries` times, and only when the wait is at most `max-retry-wait` (default 5 seconds); a longer wait fails the call at once, and the job retry cycle takes over.

**Server errors and I/O failures** (502, 503, 504) are retried only for the operations whose repeat has the same effect.

**A rejected access token** (401) is renewed once, and the call is repeated.

**Redirects** are never followed, so that the token does not leave the configured server.

**Timeouts.** `request-timeout` is a deadline for the whole answer, headers and body. `max-call-duration` bounds the whole connector call: the token request, the wait for the token request of another call on the same connection, the API requests, their retries and the waits between them. When `max-call-duration` exceeds the job executor's lock time, the plugin logs a warning at startup, because another node could then run the same job again.

## Configuration

These are the properties of the Spring Boot starter, under `operaton.extensions.connector.keycloak-admin.`. The plugin's `KeycloakAdminConnectionConfig` has setters with the same names. Durations are ISO-8601 (`PT30S`).

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Turns the auto-configuration off. |
| `default-connection` | | The connection used when a call names none. Optional when exactly one connection exists. |
| `string-variable-limit` | `2000` | The longest text a delegate stores as a string variable, 1 to 4000; see [Usage](#usage). Plugin setter `setStringVariableLimit`. With a `KeycloakAdminRegistry` passed to the plugin, it is the registry's third constructor argument. |
| `connections.<name>.server-url` | | The Keycloak base URL, such as `https://sso.acme.example`. For Keycloak 16 or older, include the path prefix (`https://host/auth`). https only: http is accepted only for `localhost`, or with `allow-insecure-http`. |
| `connections.<name>.allow-insecure-http` | `false` | Accepts http to another host. The secret and the tokens then travel unencrypted, and a warning is logged at startup. |
| `connections.<name>.realm` | | The realm whose users are managed. One connection serves one realm. |
| `connections.<name>.auth-realm` | the `realm` | The realm of the service-account client, for example `master`. |
| `connections.<name>.client-id` | | The confidential client whose service account calls the API. |
| `connections.<name>.allowed-roles` | empty (refuses every role) | The roles that processes may add or remove through this connection: a realm role by its name (`employee`), a client role as `<clientId>/<roleName>` (`intranet/reader`, that client's role only). `*` as the only entry allows every role. Compared exactly, checked before the call; an empty list fails every role add and remove naming this property. A composite role on the list also grants the roles it contains (see [Security](#security)). A property text separates entries at commas, so a name with a comma needs the plugin setter. |
| `connections.<name>.allowed-group-paths` | empty (refuses every group) | The group paths that processes may add users to or remove them from. `*` as the only entry allows every group, by path or id. Compared exactly, checked before the call; an empty list fails every group membership change naming this property. While the list names paths, group ids are refused. |
| `connections.<name>.allow-email-verified` | `false` | Lets a process set `emailVerified=true` on create and update. See [Security](#security). |
| `connections.<name>.client-secret` | | The client's secret. Keep it in the environment (`client-secret: ${KEYCLOAK_CLIENT_SECRET}`), never in the model or a process variable. |
| `connections.<name>.connect-timeout` | `PT10S` | At most `PT10M`. |
| `connections.<name>.request-timeout` | `PT20S` | The limit for one attempt, for the whole answer including its body. At most `PT10M`. |
| `connections.<name>.max-retries` | `2` | 0 to 10. 0 turns retries off. |
| `connections.<name>.retry-delay` | `PT0.5S` | The first wait before a retry. It doubles each time, with up to 25 % jitter. At most `PT1H`. |
| `connections.<name>.max-retry-wait` | `PT5S` | The longest wait a call sits out. A longer `Retry-After` fails the call. At most `PT1H`. |
| `connections.<name>.max-call-duration` | `PT2M` | The longest one connector call may take in all. At least `request-timeout`, at most `PT1H`. |

The connection settings are copied when the engine starts. Changing the configuration objects afterwards, or a property rebind, has no effect until the engine restarts.

Spring Boot's `/actuator/configprops` masks `client-secret` with its default sanitizing keys. A host with a custom sanitizer must mask it too.

The configuration is validated when the engine starts, not when the first process instance runs. A missing setting, a non-https URL or a secret with spaces stops the application.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Keycloak 26.8. Free user attributes need the user-profile setting described under [Installation](#installation), from Keycloak 24 on.

## Example

[`example/`](example/) is the IT service of a company, with two processes.

The **onboarding** process:

1. looks up the new employee's email
2. if there is no account yet, creates the user, with the department and the employee number as attributes; a user name that is taken goes to a person as a task to choose another one
3. adds the user to the department group
4. grants the realm role `employee` and the intranet's `reader` role
5. sends the welcome email, with the "verify email" and "set password" actions

The **offboarding** process disables the account, ends every session, revokes the intranet role, and deletes the account after a retention period.

Run it from `connectors/keycloak-admin`:

```bash
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
./mvnw -pl example spring-boot:run
```

Or run `./mvnw verify` for the integration tests.

## Development

```bash
cd connectors/keycloak-admin   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl keycloak-admin-connector -am verify -Doperaton.version=<x.y.z>   # another Operaton version, for example 2.0.0
```

The engine and operation tests run against a real Keycloak 26.8 and an embedded engine with H2. Keycloak runs in a Testcontainers container next to a Mailpit SMTP server, so Docker is required. The realm in `src/test/resources/keycloak/operaton-test-realm.json` provides the clients, groups and roles.

Some transport behaviour cannot be produced with a real Keycloak: `Retry-After`, a stalled or oversized body, too deeply nested JSON and a revoked token. These cases are tested against a scripted JDK `HttpServer` on a loopback port.

The secrets in the test and example realms are throw-away values.

### Design decisions

These were made without asking and are open to change:

- **One connector per operation**, with ids `keycloak-admin-user-<verb>`, plus one delegate per operation, as in the GitHub connector. All of them run the same `KeycloakAdminAction`, so the parameters and results cannot drift between the two ways of calling.
- **Plain `java.net.http` and Jackson, no `keycloak-admin-client`.** The admin client pulls in RESTEasy and a Jakarta REST stack, and it is tied to the Keycloak release. The connector makes thirteen kinds of REST calls and reads their JSON with Jackson 2. One Jackson version line is pinned through the `jackson-bom`, as in the A2A connector, because the engine's FEEL brings `jackson-module-scala`.
- **Service-account client credentials only.** There is no grant with an admin user name and password: a service account can be limited to `realm-management` roles and needs no person's password. The token is cached and renewed 30 seconds before it expires, or after half its lifetime when it lives shorter than a minute. A 401 renews it once.
- **One connection per realm.** The realm is configuration, never a call parameter, so a process model cannot reach a realm that the engine was not configured for. Several realms are several named connections.
- **No password parameter.** Setting a password from a process would put it into process variables and the history. The execute-actions email with `UPDATE_PASSWORD` lets the user set it instead. `password` is one of the refused parameter names.
- **The client of a client role is the `client` parameter**, because `clientId` is refused as a credential name.
- **Update and disable read, merge and write the user**, because Keycloak's `PUT` replaces the whole representation. Attributes are merged by name.
- **The connector never repeats create, delete or the execute-actions email** after a server error or a lost answer, because their repeat gives a different result (409, 404, a second email).
- **A name is one name.** `groups` and `roles` are never split at commas, and `.` and `..` are refused as path segments, because process data reaches them. `allowed-roles` and `allowed-group-paths` deny by default (an empty list refuses every role or group change, `*` alone allows all), and `allow-email-verified` is off by default.
- **Client roles in `allowed-roles` are `<clientId>/<roleName>`**, split at the last `/`, so that an entry names one client's role and never a realm role or another client's role of the same name. A role name with `/` is refused unless the list is `*`, because it could not be told apart from such an entry.
- **Service-account users are refused** by every operation on an existing user, at the cost of one `GET /users/{id}` per call for the operations that did not read the user already (update and disable did). The user name prefix `service-account-` counts, because Keycloak 26.8 does not return `serviceAccountClientId` in `GET /users/{id}` (the field counts too, should a version return it) and refuses to rename a service-account user; an ordinary user whose name starts with that prefix is refused too, and so is creating one. `keycloak-admin-user-find` still returns such a user (its id changes nothing: every operation that changes a user refuses it). `attributes` may not hold the keys `username`, `email`, `firstName`, `lastName`, `emailVerified` or `enabled` (Keycloak reads the user profile from the attributes too, so such a key could set a field around the checks): use the parameter of that name. A member of a subgroup also inherits the roles of its parent groups, so list a subgroup path in `allowed-group-paths` only when its parents' roles are acceptable. `userId` must be the id of a user: an answer to `GET /users/{id}` with another id (for example `userId=profile`) fails the call before any change.
- **A 429 without `Retry-After` is not retried for create, delete and the execute-actions email**, so that a proxy that forwarded the request before answering 429 cannot cause a second email.
- **403 is never a BPMN error**: it means a missing realm-management role, which is a configuration error.
- **Find answers `found = false` without the other keys**, instead of empty defaults, so a model cannot mistake a missing user for one with empty fields.
- **A create whose answer has no `Location` header** logs a warning and leaves `userId` unset, instead of failing a call that created the user and would then repeat it. Keycloak always sends the header; a proxy might strip it.
- **Long results:** the delegates' text values pass through `internal/LongText.java`. It was copied from the GitHub connector of this repository, which copied it from the AI LLM connector, which ported it from CIB seven (Apache-2.0, see `NOTICE`). It is the only ported code.
- **The job lock time is a startup warning**, not a setting of the connector: the plugin compares `max-call-duration` with the job executor's lock time.
- **Lifecycle:** the HTTP clients cannot be closed on Java 17. `close()` marks the registry closed so that no further call starts, and the clients' threads end when the clients are no longer referenced.
- **Known limitations:**
  - no TLS trust store setting: use the JVM's `javax.net.ssl.trustStore` for a private CA
  - no proxy setting beyond the JVM's
  - no paging: find matches at most one user (an exact lookup by username or email), and group and role lists are not read; for listings call `GET /admin/realms/<realm>/users?first=&max=` through the Operaton HTTP connector with a token of the same service account
  - no setup of fine-grained admin permissions (FGAP v2): configure them in the admin console and grant the service account the matching `realm-management` roles; the connector's calls then follow them
  - no password or credential operations

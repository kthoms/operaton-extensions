# HashiCorp Vault connector

Encrypts, decrypts and signs data with HashiCorp Vault Transit and reads and writes KV v2 secrets from BPMN, with no plaintext in history.

Encrypt, decrypt, rewrap, sign, verify and HMAC data with the Vault **Transit** engine, and read, write and delete
**KV version 2** secrets, from BPMN service tasks. Decrypted plaintext and KV values go into **transient** variables
only: the engine never writes them to its runtime tables or to the history. For process authors who handle personal or
secret data (ID document numbers, IBANs, API keys of partners) and must not keep it in clear text in the engine's
database.

Nine connectors, one per operation: `vault-encrypt`, `vault-decrypt`, `vault-rewrap`, `vault-sign`, `vault-verify`,
`vault-hmac`, `vault-kv-read`, `vault-kv-write`, `vault-kv-delete`. The Vault HTTP API is called with the JDK's HTTP
client and Jackson; no Vault client library is used.

## When to use

- A process must keep a sensitive value, but only needs it in clear text in one step: encrypt it when it arrives
  (`vault-encrypt`, the process keeps the ciphertext), and decrypt it in the step that calls the system that needs it
  (`vault-decrypt` into a transient variable). Example: a KYC process encrypts the customer's ID document number and
  decrypts it only in the task that calls the verification provider.
- A step needs a credential or setting of a partner system that lives in Vault's KV store (`vault-kv-read`, into a
  transient variable), or writes one there (`vault-kv-write`, `vault-kv-delete`, optionally with check-and-set).
- A process signs or verifies a document hash, or needs a keyed fingerprint (HMAC) of a value to find duplicates
  without storing the value (`vault-sign`, `vault-verify`, `vault-hmac`).
- Not for: the engine's own configuration secrets (database password, mail credentials): use the
  [`secrets-provider` plugin](../../plugins/secrets-provider/), which resolves `${secret:...}` placeholders in the engine
  configuration from Vault and other stores. Not for large payloads (each answer is capped at 4 MiB; encrypt a data key
  and the file elsewhere). Not for Vault administration (policies, mounts, auth methods): that is infrastructure code,
  not a process step.

**Transactions and retries.** A Vault call is not part of the engine transaction: if a later step in the same
transaction fails, the engine rolls back, but what Vault did stays, and a retried job runs the call again (at least
once). Per operation:

| Operation | Changes Vault | Run again |
|---|---|---|
| `vault-encrypt`, `vault-rewrap`, `vault-sign`, `vault-hmac`, `vault-verify`, `vault-decrypt`, `vault-kv-read` | no (encrypt can create a missing key, see [Keys](#keys-and-policies)) | safe; encrypt and rewrap return a different ciphertext each time (both decrypt to the same value), HMAC and Ed25519 signatures are the same |
| `vault-kv-write` | yes | writes a new version each time; with `cas` the repeat fails with a check-and-set mismatch instead (also when the first attempt was applied and only its answer was lost: then the mismatch is that attempt's own write) |
| `vault-kv-delete` | yes | deleting the latest version again deletes nothing more (the latest version stays the one already deleted; an earlier version is deleted only with `versions` or `cas`), but without `versions` or `cas` the call deletes whatever is the latest version at that moment, a newer one included; give `versions` or `cas` to delete exactly one version |

Details: [Transient values](#transient-values), [Errors and retries](#errors-and-retries).

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.vault</groupId>
  <artifactId>vault-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

You also need the Operaton Connect plugin (`org.operaton.bpm:operaton-engine-plugin-connect`). Register both plugins:

```java
VaultConnectionProperties vault = new VaultConnectionProperties();
vault.setAddress("https://vault.example.org:8200");
vault.setAuthMethod("approle");
vault.getApprole().setRoleId(System.getenv("VAULT_ROLE_ID"));
vault.getApprole().setSecretId(System.getenv("VAULT_SECRET_ID"));

VaultConnectorPlugin vaultPlugin = new VaultConnectorPlugin();
vaultPlugin.setConnections(Map.of("default", vault));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(vaultPlugin);
// after engine.close(): vaultPlugin.close()
```

The plugin validates every connection when the engine starts and stops the start on an invalid one. A
`VaultRegistry` built by the application can be passed with `new VaultConnectorPlugin(registry)`; the plugin then does not close
it.

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.vault</groupId>
  <artifactId>vault-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Add `operaton-engine-plugin-connect` as well and configure the connections under [Configuration](#configuration). The
starter registers a `VaultRegistry` bean (closed on shutdown) and the `VaultConnectorPlugin` as a `ProcessEnginePlugin` bean,
which the Operaton starter applies; beans of the application replace either. Set
`operaton.extensions.connector.vault.enabled=false` to switch the starter off.

Shared engine / distribution: put `vault-connector` and Jackson (`jackson-databind`, `jackson-core`,
`jackson-annotations`, the version this build pins, 2.23.1) into the shared `lib/`. `bpm-platform.xml` converts plugin properties to text,
numbers and booleans only, so it **cannot set the `connections` map**. Write a small subclass and register it by its
class name with no properties:

```java
public class KycVaultConnectorPlugin extends VaultConnectorPlugin {
    public KycVaultConnectorPlugin() {
        VaultConnectionProperties vault = new VaultConnectionProperties();
        vault.setAddress(System.getenv("VAULT_ADDR"));
        vault.setToken(System.getenv("VAULT_TOKEN"));
        setConnections(Map.of("default", vault));
    }
}
```

```xml
<plugin>
  <class>com.example.KycVaultConnectorPlugin</class>
</plugin>
```

(plus `org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin`). `SharedEnginePluginIT` runs exactly this.

## Usage

Encrypt a value that arrived as a transient start variable, keep only the ciphertext:

```xml
<bpmn:serviceTask id="encrypt" name="Encrypt ID document number">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>vault-encrypt</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="key">kyc-documents</operaton:inputParameter>
        <operaton:inputParameter name="plaintext">${documentNumber}</operaton:inputParameter>
        <operaton:outputParameter name="documentCiphertext">${ciphertext}</operaton:outputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Decrypt it in the step that needs it; the connector sets the transient variable `documentNumber`, which the next
activities of the same transaction read:

```xml
<bpmn:serviceTask id="decrypt" name="Decrypt ID document number" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:connectorId>vault-decrypt</operaton:connectorId>
      <operaton:inputOutput>
        <operaton:inputParameter name="key">kyc-documents</operaton:inputParameter>
        <operaton:inputParameter name="ciphertext">${documentCiphertext}</operaton:inputParameter>
        <operaton:inputParameter name="resultVariable">documentNumber</operaton:inputParameter>
      </operaton:inputOutput>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:serviceTask id="verify" operaton:expression="${documentVerifier.verify(documentNumber)}"
                  operaton:resultVariable="documentValid"/>
```

Read a partner's API token from KV into a transient variable and use it in the next step:

```xml
<operaton:connectorId>vault-kv-read</operaton:connectorId>
<operaton:inputOutput>
  <operaton:inputParameter name="path">partners/acme</operaton:inputParameter>
  <operaton:inputParameter name="field">apiToken</operaton:inputParameter>
  <operaton:inputParameter name="resultVariable">acmeToken</operaton:inputParameter>
</operaton:inputOutput>
```

Write with check-and-set and model the conflict as a BPMN error:

```xml
<operaton:connectorId>vault-kv-write</operaton:connectorId>
<operaton:inputOutput>
  <operaton:inputParameter name="path">customers/${customerId}/payout</operaton:inputParameter>
  <operaton:inputParameter name="data">
    <operaton:map>
      <operaton:entry key="iban">${iban}</operaton:entry>
    </operaton:map>
  </operaton:inputParameter>
  <operaton:inputParameter name="cas">${payoutVersion}</operaton:inputParameter>
  <operaton:inputParameter name="casMismatchErrorCode">CONCURRENT_UPDATE</operaton:inputParameter>
  <operaton:outputParameter name="newPayoutVersion">${version}</operaton:outputParameter>
</operaton:inputOutput>
```

`newPayoutVersion` is a new variable: the input `cas` keeps reading `payoutVersion`, so a failed or unreadable write
cannot overwrite the version the next attempt checks against. When Vault confirms a write with an answer the connector
cannot read, `version` is `null`: gate the next write on `newPayoutVersion != null` (and read the current version with
`vault-kv-read` when it is `null`) before you copy it into `payoutVersion`.

### Inputs

Every connector takes `connection` (text, optional: the configured connection to use; default: `default-connection`,
else the connection named `default`, else the only one). An unknown input name fails the call, and so do inputs named
like credentials or endpoints (`token`, `password`, `secret`, `secret_id`, `role_id`, `url`, `address`, `namespace`,
`headers`, `authorization` and their variants): credentials and the Vault address come from the configuration only.

| Connector | Input | Type | Default | Meaning |
|---|---|---|---|---|
| all | `connection` | text | see above | Which configured connection to use. |
| encrypt, decrypt, rewrap, sign, verify, hmac | `key` | text, required | | Transit key name (letters, digits, `_`, `.`, `-`; at most 128 characters; not `.` or `..`). It is spliced into the request path, so it never contains a `/`. |
| encrypt | `plaintext` | text, required | | The value to encrypt. |
| encrypt, decrypt, sign, verify, hmac | `encoding` | `utf-8` or `base64` | `utf-8` | `utf-8`: `plaintext`/`input` is text and the connector base64-encodes it; `base64`: it already is base64 (binary data). For decrypt: `base64` returns the plaintext as base64 instead of text. |
| encrypt, decrypt, rewrap, sign, verify | `context` | text | | The derivation context of a key created with `derived=true` (text, the connector base64-encodes it). The same context must be given to decrypt. |
| encrypt, rewrap, sign, hmac | `keyVersion` | whole number ≥ 1 | latest | Use this version of the key. |
| decrypt, rewrap | `ciphertext` | text, required | | Vault's `vault:v<n>:<base64>`. |
| decrypt | `resultVariable` | text, required | | Name of the **transient** variable that receives the plaintext. |
| sign, verify, hmac | `input` | text, required | | The data to sign, verify or HMAC. |
| sign, verify, hmac | `hashAlgorithm` | text | Vault's (`sha2-256`) | `sha2-224`, `sha2-256`, `sha2-384`, `sha2-512`, `sha3-*`, or `none` (sign/verify with a pre-hashed input). |
| sign, verify | `signatureAlgorithm` | `pss` or `pkcs1v15` | Vault's (`pss`) | RSA keys only. |
| verify | `signature` | text | | A `vault:v<n>:...` signature to check; give exactly one of `signature` and `hmac`. |
| verify | `hmac` | text | | A `vault:v<n>:...` HMAC to check. |
| kv-read, kv-write, kv-delete | `path` | text, required | | Secret path below the KV mount: segments of letters, digits, `_`, `.`, `-`, separated by `/` (at most 512 characters). A `/` is allowed and is spliced into the request as path segments (`partners/acme` is the secret `acme` below `partners/`); a segment that is `.` or `..` is refused, as is a leading or trailing `/`. |
| kv-read | `version` | whole number ≥ 1 | latest | Read this version. |
| kv-read | `field` | text | | Read one field of the secret instead of the whole secret. Same rules as `key`: letters, digits, `_`, `.`, `-`, at most 128 characters, not `.` or `..` (a field with other characters can only be read as part of the whole secret). A message that names a missing field shows its first 32 characters. |
| kv-read | `resultVariable` | text, required | | Name of the **transient** variable: the secret as a `Map`, or the field's value (text, number, boolean, list or map). |
| kv-write | `data` | map or JSON object text, required | | The secret's fields; values text, numbers, booleans, null, lists, maps. |
| kv-write | `cas` | whole number ≥ 0 | | Check-and-set: write only if the current version is `cas` (`0`: only if the secret does not exist). |
| kv-delete | `cas` | whole number ≥ 1 | | Check-and-set: delete only if the current version is `cas`, and then exactly that version (there is no version 0 to delete). |
| kv-write, kv-delete | `casMismatchErrorCode` | text | | With `cas`: throw a `BpmnError` with this code on a mismatch instead of failing the task. For kv-write a mismatch after a retried job can be the earlier attempt's own write (its answer was lost). |
| kv-delete | `versions` | list or comma-separated whole numbers | latest | Delete (soft) these versions; at most one of `cas` and `versions`. |

An input `cas`, `versions` or `casMismatchErrorCode` that is given but empty or null (an expression that evaluates to nothing) is refused; leave the input out to run without it. A guard is never dropped silently.

### Outputs

Map them with output parameters (`${ciphertext}` and so on); they are never secret. `ciphertext`, `signature` and `hmac` are text that the output mapping stores as a **string variable**, so each of them has at most `string-variable-limit` characters (default 2000, see [Configuration](#configuration)); a longer one fails the call, see [Errors and retries](#errors-and-retries).

| Connector | Outputs |
|---|---|
| encrypt, rewrap | `ciphertext` (text), `keyVersion` (number, the key version used; Vault always returns it, an answer without it fails the call) |
| sign | `signature` (text), `keyVersion` (number; an answer without it fails the call) |
| verify | `valid` (boolean) |
| hmac | `hmac` (text) |
| kv-read | `version` (number, the version read; an answer without it fails the call); the data goes to the transient `resultVariable` |
| kv-write | `version` (number, the new version; `null` if Vault confirmed the write with an unreadable answer, see below) |
| decrypt, kv-delete | none; decrypt's plaintext goes to the transient `resultVariable` |

### Transient values

Decrypted plaintext and KV values are set by the connector itself as transient variables
(`Variables.stringValue(value, true)` and `Variables.untypedValue(value, true)`) with `execution.setVariable`: an
existing variable of that name is overwritten where it lives, a new name is created in the process instance's scope, so
parallel branches of one transaction that use the same `resultVariable` overwrite each other (use one name per branch). A transient variable lives until the end of the current transaction: the
next activities up to the next wait state or asynchronous continuation read it, and then it is gone. It is never written
to `ACT_RU_VARIABLE`, `ACT_HI_VARIABLE`, `ACT_HI_DETAIL` or `ACT_GE_BYTEARRAY`; the engine tests scan every `ACT_`
table and the log for the plaintext and find none.

Consequences for modelling:

- Put the decrypt (or KV read) and the step that uses the value in the **same transaction**: no wait state, no
  `asyncBefore`/`asyncAfter`, no user task between them. Put `asyncBefore` on the decrypt itself, so a failure becomes a
  retryable job.
- Do not map the value with an output parameter, `resultVariable` of a script, or `execution.setVariable` in the
  using step: that stores it. A variable of the same name that is already persisted in the scope makes the connector
  fail (the engine cannot turn it transient).
- Start a process with a sensitive value as a transient variable: `Variables.stringValue(value, true)` in Java, or
  `"valueInfo": {"transient": true}` in the REST API's start request. A plain start variable (a Tasklist start form,
  for example) is stored in the history.
- Connector inputs (such as `plaintext` of encrypt) are evaluated into the connector request only and never stored.
  Inputs are the reason there is **no `JavaDelegate`**: a delegate reads local variables, and an input mapping onto a
  service task stores those (with history level full, in the history too).

### Errors and retries

- Inputs are checked before Vault is called; the message names the operation and the input, never its value.
- A Vault error fails the task (an incident once the job's retries are used up) with a `VaultApiException` that carries
  the HTTP status and Vault's error text (shortened to 300 characters, control characters removed). The plaintext, the
  ciphertext and the token are never part of a message or a log line.
- The connector does not retry. A 429, 5xx or timeout fails the job; the job executor retries it (configure
  `failedJobRetryTimeCycle`). Exception, AppRole only: after a 403 the connector asks Vault whether the token itself is
  still valid (`GET auth/token/lookup-self`). If that is answered with 403 as well (the token expired, was revoked or
  is used up), it logs in again, revokes the old token (`POST auth/token/revoke-self`, a failure of the revocation is
  logged and does not fail the call) and repeats the request once (Vault refused it, so nothing was applied). If the
  token is valid, the 403 is a denial by policy: a new token has the same policy, so the 403 is reported as it is
  and **no new token is minted**; a misconfigured policy therefore does not create a token per job. A second 403 after
  the repeat fails. The scheduled re-login (four fifths of the lease) revokes the token it replaces too.
- The AppRole login and the token check after a 403 are serialized per connection, so concurrent calls share one
  login: the job executor threads wait for it, each no longer than its own `max-call-duration`. A call whose deadline passes while another
  call's login is still running fails with `waiting for the AppRole login of another call would exceed
  max-call-duration <duration>` (or `the token check and re-login`), and the job executor retries it. A call whose
  token has not yet reached its refresh time (four fifths of the lease) never waits for another call's login. A failed
  login is not cached: each call that waited tries its own login, bounded by its own deadline.
- Every AppRole login uses the secret id once. Give the role `secret_id_num_uses=0` (unlimited) or enough uses for the
  logins of all engine nodes over the secret id's lifetime (one per lease, plus one per invalid token); with
  `secret_id_num_uses=1` the connector can log in once only. The token's default policy must allow
  `auth/token/lookup-self` and `auth/token/revoke-self` (Vault's `default` policy does).
- `ciphertext` (encrypt, rewrap), `signature` and `hmac` longer than the connection's `string-variable-limit` fail
  the call with `the result '<name>' has <n> characters, more than the string-variable-limit of <limit>`; the message
  never contains the text. These operations write nothing to Vault (encrypt and rewrap only compute, except that
  encrypt can create a missing key, see [Keys and policies](#keys-and-policies)), so the check runs **after** the
  Vault call and a retry repeats a call that is safe to repeat; the job fails again until the input is shorter or the
  limit is raised. `vault-decrypt` and `vault-kv-read` are not affected: their values are transient and never stored.
- A transport failure of a KV write or delete says that the change "may or may not have been applied".
- After Vault confirmed a KV write (HTTP 2xx) with an answer the connector cannot read, the task completes, `version`
  is `null` and a WARN names the call: failing would make the retry write a second version.
- A check-and-set mismatch throws `VaultCasMismatchException`, or the `BpmnError` `casMismatchErrorCode`.
- A missing KV secret, version or field fails with 404 or a message naming the field.
- A successful answer without the field the connector reports fails the call (`the answer has no data.key_version` for
  encrypt, rewrap and sign, `no data.metadata.version` for kv-read): Vault always sends them, so a missing one is a
  proxy or a wrong mount, not a result to hand on as `null`. The one exception is kv-write's `version`, see above.
- Answers over 4 MiB or nested deeper than 64 levels are refused. Redirects are not followed.

### What a process author can reach

A process author (anyone who can deploy a process or start one with variables) can use any configured connection (the
`connection` input), any Transit key and KV path that the connection's token or AppRole policy allows, and any
`resultVariable` name (a transient variable of the process instance). The Vault address, the namespace, the mounts and
the credentials cannot be chosen from a process: inputs with such names are refused, and the connector follows no
redirects. The policy of the token or AppRole is therefore the limit of what every process on the engine can do with
that connection: give each connection a least-privilege policy (only the Transit keys and KV paths the processes need,
only the capabilities they use), and use separate connections for processes with different trust.

### Keys and policies

- **`vault-encrypt` creates a missing Transit key** (Vault's upsert): a typo in `key` silently creates a new key. Give
  the process's token or AppRole a policy with `update` on `transit/encrypt/<key>` and **without `create`**, and create
  the keys with your infrastructure code. A policy for the KYC example:

  ```hcl
  path "transit/encrypt/kyc-documents" { capabilities = ["update"] }
  path "transit/decrypt/kyc-documents" { capabilities = ["update"] }
  path "transit/hmac/kyc-fingerprint"  { capabilities = ["update"] }
  ```

- KV v2 capabilities (mount `secret`): `vault-kv-read` needs `read` on `secret/data/<path>`; `vault-kv-write` needs
  `create` and `update` on `secret/data/<path>`; `vault-kv-delete` without `versions` or `cas` needs `delete` on
  `secret/data/<path>`, with `versions` `update` on `secret/delete/<path>`, and with `cas` both `read` on
  `secret/metadata/<path>` (to see the current version) and `update` on `secret/delete/<path>`.
- Rotate keys in Vault (`vault write -f transit/keys/<key>/rotate`) and rewrap stored ciphertexts with `vault-rewrap`
  (for example in a maintenance process); set `min_decryption_version` only once no ciphertext of an older version is
  left.
- A ciphertext grows by about a third over the plaintext plus ~30 characters. It reaches the process as a string
  variable through the output mapping, which holds at most `string-variable-limit` characters: 2000 by default (the
  width on Oracle), at most 4000 (the column width on the other supported databases). With the default, a plaintext of
  about 1450 characters is the largest that can be encrypted into a variable. Keep encrypted values below that, raise
  `string-variable-limit` up to what your engine database stores, or encrypt a data key and store the payload
  elsewhere. A longer result fails the call (see [Errors and retries](#errors-and-retries)); it is never cut and never
  stored as a long value.

## Configuration

Spring Boot properties, prefix `operaton.extensions.connector.vault`. The plain engine uses the same fields on
`VaultConnectionProperties` (`setAddress`, `setTlsCaFile`, ...).

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Whether the Spring Boot auto-configuration is active. |
| `default-connection` | | The connection used without a `connection` input; unset: the one named `default`, else the only one. |
| `connections.<name>.address` | required | Vault's base URL, e.g. `https://vault.example.org:8200` (a path such as `/vault` behind a gateway is kept). `http` only for a loopback host unless `allow-insecure-http`. |
| `connections.<name>.namespace` | | Vault Enterprise / OpenBao namespace (`X-Vault-Namespace`), e.g. `team-a/kyc`. |
| `connections.<name>.auth-method` | `token` | `token` or `approle`. |
| `connections.<name>.token` | | The token (auth-method `token`). |
| `connections.<name>.approle.auth-mount` | `approle` | Mount path of the AppRole auth method. |
| `connections.<name>.approle.role-id` | | Role id (auth-method `approle`). |
| `connections.<name>.approle.secret-id` | | Secret id (auth-method `approle`). |
| `connections.<name>.transit-mount` | `transit` | Mount path of the Transit engine. |
| `connections.<name>.kv-mount` | `secret` | Mount path of the KV version 2 engine. |
| `connections.<name>.tls-ca-file` | | PEM file with the CA certificate(s) to trust instead of the JVM's trust store (address must be `https`). |
| `connections.<name>.allow-insecure-http` | `false` | Allow `http` to a host that is not loopback (logs a WARN at startup; token and values travel unencrypted). |
| `connections.<name>.connect-timeout` | `5s` | TCP/TLS connect timeout, 100 ms up to `request-timeout`. |
| `connections.<name>.request-timeout` | `10s` | Deadline of one request including the whole answer body, 100 ms to 2 min. |
| `connections.<name>.string-variable-limit` | `2000` | The longest `ciphertext`, `signature` or `hmac` text a call may return, 1 to 4000 (validated at startup). 2000 is the string variable width on Oracle, 4000 on the other databases; set a larger value only when no engine database is Oracle. |
| `connections.<name>.max-call-duration` | `30s` | Deadline of a whole connector call (AppRole login, re-login with its token check and revocation, the wait for another call's login, metadata read of a check-and-set delete), from `request-timeout` up to 4 min. |

Credentials come from the configuration only (environment variables, a secret store of the platform), never from
process variables. With AppRole the connector logs in at the first call, caches the token and logs in again after four
fifths of its lease or when Vault refuses it because the token is invalid (not when a policy denies the request, see
[Errors and retries](#errors-and-retries)), and revokes the token it replaces. With a token, renewing the token is up
to the deployment (Vault Agent, a periodic token, a token without TTL for the process user).

**Actuator.** The starter binds `token` and `approle.secret-id` as properties, so the Spring Boot actuator endpoints
`/env` and `/configprops` can show them. Spring Boot 4.2 (the version this extension is built against) replaces the
values of `/env`, `/configprops` and `/quartz` with `******` by default (`management.endpoint.env.show-values` and
`management.endpoint.configprops.show-values` are `never`, see the
[Spring Boot reference, "Sanitize Sensitive Values"](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html#actuator.endpoints.sanitization)).
That protection is gone when either property is set to `always` or `when-authorized` (every authenticated user is
authorized by default): then the configured token and secret id are readable unless a `SanitizingFunction` bean masks
them. The documentation does not list a set of keys that Spring masks on its own in that mode, so this extension does
not rely on one: keep `show-values` at `never` for both endpoints, or register a `SanitizingFunction` that masks
`operaton.extensions.connector.vault.connections.*.token` and `*.approle.secret-id`, and do not expose `env` and
`configprops` to users who may not read Vault credentials. Older Spring Boot versions sanitize by key name (`token` and
`secret` among them) through `keys-to-sanitize`; check the setting of the version you run.

```yaml
operaton.extensions.connector.vault:
  connections:
    default:
      address: https://vault.example.org:8200
      auth-method: approle
      approle:
        role-id: ${VAULT_ROLE_ID}
        secret-id: ${VAULT_SECRET_ID}
      tls-ca-file: /etc/ssl/vault-ca.pem
```

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

Vault: tested against HashiCorp Vault 2.2.2 (`hashicorp/vault:2.2.2`, development mode and development TLS mode). The
endpoints used (Transit, KV v2, AppRole login) are documented for earlier Vault versions too, but no earlier version is
tested here; the connector requires the `key_version` that Vault 2.2.2 and OpenBao 2.4.4 return from encrypt, rewrap and
sign, and fails the call on a server that does not send it.

OpenBao: tested against OpenBao 2.4.4 (`openbao/openbao:2.4.4`, `OpenBaoIT`): every Transit and KV operation, AppRole,
and a namespace (OpenBao has namespaces in its open-source edition). Vault Enterprise namespaces are sent the same way
(`X-Vault-Namespace`) but are not tested here (no Enterprise licence).

License of the server: HashiCorp Vault is under the Business Source License 1.1. This extension contains no Vault code
and does not depend on a Vault library; Vault is only used as a test container (and in the example's `compose.yaml`).
Whether your use of the Vault server is allowed is a matter of your Vault licence. OpenBao is under the MPL-2.0.

## Example

[`example/`](example/): a KYC process encrypts the customer's ID document number when the application arrives, keeps a
keyed fingerprint to find duplicates, and decrypts the number only in the task that calls the (stand-in) verification
provider; PostgreSQL holds the engine database, a development Vault the keys.

```bash
cd connectors/vault                                   # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL and a development Vault with the Transit keys
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit http://localhost:8080 (demo / demo)
```

## Development

```bash
cd connectors/vault   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                      # needs Docker for the Vault, OpenBao and PostgreSQL tests
./mvnw -B -pl vault-connector -am verify -Doperaton.version=2.1.6
```

### Tests

Tested against: a real Vault 2.2.2 in development mode (Testcontainers, one container per test class) for every
operation from BPMN in an embedded engine (H2, history level full) with a scan of every `ACT_` table and the log for
the plaintext; token and AppRole authentication (including the re-login after a refused single-use token, a wrong
secret id and a token without permission); TLS with Vault's development CA (`tls-ca-file`, and the handshake failure
without it); OpenBao 2.4.4 including a namespace; the Spring Boot starter in an Operaton Spring Boot engine; the
shared-engine plugin subclass. Protocol cases a real Vault does not produce on demand (a stalled body, answers over the
size cap or nesting limit, unreadable confirmations, proxy error pages, redirects, lease expiry) run against a small
HTTP server of the JDK in the tests. The root token `root-token-for-tests` and the example's `example-root-token` are
throwaways of development servers.

### Design notes and best-guess decisions

- Provenance: everything is new except `LongText`, which is copied from `connectors/notion` and ported there from
  cibseven/cibseven `connect/ai-agent` (Apache-2.0; see `NOTICE` and `origin.yml`). The change against that code:
  over-limit text is refused instead of being stored as a JSON object value. No code comes from
  `plugins/secrets-provider`; naming follows that
  plugin where it overlaps (`address`, `auth-method` with `token`, `token`, `kv-mount` default `secret`,
  `allow-insecure-http` with the same loopback rule, `request-timeout` covering the answer body, the nesting limit of
  64, no redirects). That plugin has no AppRole, namespace or CA file; the names here (`approle.auth-mount`,
  `approle.role-id`, `approle.secret-id`) follow its `kubernetes.*` pattern.
- One connector per operation (`vault-<operation>`), all registered with `ServiceLoader`. The Connect SPI creates
  connectors without configuration, so `VaultConnectorPlugin` builds a `VaultRegistry` per engine and the connector finds it
  through the engine of the running command (`VaultRegistry.current()`).
- Over-limit text is refused, not stored as a JSON object value (as `connectors/notion` and `connectors/ai-llm` do):
  a connector's results reach process variables only through output mappings, which store plain strings, so a JSON
  object value is not possible on the Connect path (the same decision as in `connectors/payments`). The refusal happens
  after the Vault call. That is harmless for encrypt, rewrap, sign and hmac (they compute and write nothing to Vault;
  encrypt can only create a missing key, see [Keys and policies](#keys-and-policies)), and for reads. `vault-kv-write`
  returns only a number, so the check never applies to it.
- No `JavaDelegate`, deliberately: see [Transient values](#transient-values). The connector writes its secret result
  itself as a transient variable instead of returning it as a response parameter, because output mappings store
  variables.
- `context` is text that the connector base64-encodes (Vault wants base64); binary contexts are not supported.
- `vault-kv-delete` with `cas` reads the secret's metadata and deletes exactly the current version if it equals `cas`.
  Between the read and the delete another writer can add a version; the delete then still removes only the version
  that was checked, never a newer one.
- KV `destroy` (permanent deletion) and metadata deletion are not offered: a process should not destroy secret history.
  Use Vault's own tooling for that.
- No in-connector retry (the job executor retries), except the single AppRole re-login after a 403 for a token that
  `auth/token/lookup-self` reports as invalid; a policy denial is never answered with a new token.
- Engine-internal classes used (everything else is the public API): `AbstractProcessEnginePlugin`,
  `CompositeProcessEnginePlugin`, `ProcessEnginePlugin` and `ProcessEngineConfigurationImpl` (to find the plugin of the running engine),
  `Context` with `ExecutionContext`/`BpmnExecutionContext` (`Context.getExecutionContext()`, to set the transient
  variable on the service task's execution), and the Connect SPI base classes `AbstractConnector`,
  `AbstractConnectorRequest`, `AbstractConnectorResponse` and `AbstractRequestInvocation` (`org.operaton.connect.impl`).
  They are the same on 2.0, 2.1 and 2.2, which the matrix verifies.
- Known limits, with mitigations:
  - encrypt creates a missing key: a policy without `create` (see [Keys and policies](#keys-and-policies));
  - a failed revocation of a replaced AppRole token (WARN in the log) leaves that token to expire by its TTL;
  - a token (auth-method `token`) is not renewed by the connector: use AppRole, or renew it outside (Vault Agent);
  - the transient value is lost at a wait state: model the decrypt and its use in one transaction, with
    `asyncBefore` on the decrypt;
  - a timed-out request is abandoned, not cancelled at Vault: Transit operations other than encrypt-with-upsert change
    nothing, and a KV write without `cas` may have created a version (use `cas`).

# JSON Web Token connector

Signs, verifies, encrypts and decrypts JSON Web Tokens (JWS and JWE) in BPMN service tasks with named keys from configuration or a JWKS endpoint, and decodes tokens without verification, flagged as unverified.

## When to use

Use it when a process has to trust, or be trusted by, another system through a signed token: verify the token of an inbound callback or webhook against the partner's JWK set before acting on its claims, issue a short-lived signed token for an outbound call, seal a token for one recipient (JWE), or open a sealed one. It works through five Connect SPI connectors (`jwt-sign`, `jwt-verify`, `jwt-encrypt`, `jwt-decrypt`, `jwt-decode`) or five `JavaDelegate`s, uses [Nimbus JOSE+JWT](https://connect2id.com/products/nimbus-jose-jwt) (Apache-2.0) and supports the algorithm families RS, PS, ES, EdDSA (Ed25519; `EdDSA` and `Ed25519` are both accepted names) and HS for signatures, and RSA-OAEP, ECDH-ES, AES key wrap and `dir` for encryption.

| Connector | What it does | Rejected token |
|---|---|---|
| `jwt-sign` | Issues a signed JWT (JWS) with the claims given, plus `iat`, `exp`, `jti` and the key's `iss`/`aud` | n/a |
| `jwt-verify` | Checks signature, algorithm, `typ`, `exp`/`nbf` with clock skew, `iss`, `aud` and required claims, and returns the claims | BPMN error `JWT_INVALID` |
| `jwt-encrypt` | Encrypts claims, or seals a signed JWT (nested JWT), for the key's recipient (JWE) | n/a |
| `jwt-decrypt` | Decrypts a JWE with the key's private or shared key. A non-nested JWE gets its claims checked like `jwt-verify` (it has no signature, see [Security model](#security-model)); a nested JWE returns the signed JWT as `nestedToken`, for `jwt-verify` next | BPMN error `JWT_INVALID` |
| `jwt-decode` | Reads header and claims **without any check**; every result says `verified = false` | `JWT_INVALID` for a token that cannot be parsed, is longer than 65536 characters, or has malformed claims |

What to expect:

- **No external writes, nothing to roll back.** The operations compute a result from the token and the configured keys; the only network call is the read-only, cached fetch of a configured JWK set (`jwks-url`). A transaction rollback or a retried job (the engine runs a job at least once) therefore has nothing to undo, and every operation can be repeated safely. Repeating `jwt-sign` or `jwt-encrypt` issues a **new** token (new `jti`, new `iat`/`exp`), so a retried job hands a different token to whatever comes next, and a receiver that deduplicates by `jti` sees two tokens. What the process then does with the token (an HTTP call, a message) is a write of its own with that task's semantics: see [Example](#example) and [Security model](#security-model).
- **Verification is strict by default.** Each key lists the algorithms it accepts; `alg: none`, algorithm confusion (an HMAC "signed" with an RSA public key) and tokens without `exp` are rejected.
- **A rejected token is a BPMN error, every other failure is an incident.** A process can model what happens with a forged or expired token; a missing parameter, an unknown key name or an unreachable JWK set stays a technical failure. See [Errors](#errors).

Not for: issuing tokens as an identity provider (no OAuth 2.0 flows, no refresh tokens, no token endpoint: use your IdP), session management, JWS JSON serialization or detached payloads (only the compact form), unencoded payloads (`b64: false`), compressed JWE (`zip`), keys from process variables (keys are configuration only), or trusting tokens you cannot name a key for (`jwt-decode` reads them, but its result proves nothing).

## Installation

`VERSION` in the snippets below is the released version of this extension; the extension is not released yet, and the release replaces `VERSION` in this file.

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.jwt</groupId>
  <artifactId>jwt-connector</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Register the Connect plugin and `JwtPlugin` with the keys:

```java
JwtKeyConfig partner = new JwtKeyConfig();
partner.setJwksUrl("https://partner.example/.well-known/jwks.json");
partner.setAlgorithms(List.of("ES256"));
partner.setIssuer("https://partner.example");
partner.setAudience(List.of("operaton-shop"));

JwtPlugin plugin = new JwtPlugin();
plugin.setKeys(Map.of("partner", partner));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(plugin);
```

**Closing.** `JwtPlugin` implements `AutoCloseable`, but the engine never closes a plugin. With the Spring Boot starter (below) the key registry is a bean and Spring closes it through the bean's `destroyMethod`. On a plain engine the application closes the plugin itself, after `ProcessEngine.close()` (a closed registry refuses every further call, so closing it first would fail the jobs still running):

```java
engine.close();
plugin.close();
```

A plugin closes only a registry it created itself; a registry passed to `new JwtPlugin(registry)` stays its owner's to close.

The delegates store a text longer than `string-variable-limit` (a long token, a large claims JSON) as a JSON object value, which needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); the connectors hand their results to output mappings and need nothing more.

Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.jwt</groupId>
  <artifactId>jwt-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      jwt:
        keys:
          partner:
            jwks-url: https://partner.example/.well-known/jwks.json
            algorithms: ES256
            issuer: https://partner.example
            audience: operaton-shop
          outbound:
            pem: ${OUTBOUND_SIGNING_KEY_PEM}
            algorithms: ES256
            key-id: shop-2026
            issuer: https://shop.example
            audience: partner
```

The starter registers the plugin and the delegate beans `jwtSignDelegate`, `jwtVerifyDelegate`, `jwtEncryptDelegate`, `jwtDecryptDelegate` and `jwtDecodeDelegate`.

**Shared engine / distribution**: put `jwt-connector-VERSION.jar` and `nimbus-jose-jwt-<version>.jar` into the engine's `lib/` folder and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe a map of `JwtKeyConfig`, so register a small subclass of `JwtPlugin` whose constructor sets the keys, reading the key material from the environment:

```java
public class EnvJwtPlugin extends JwtPlugin {
    public EnvJwtPlugin() {
        JwtKeyConfig partner = new JwtKeyConfig();
        partner.setJwksUrl(System.getenv("PARTNER_JWKS_URL"));
        partner.setAlgorithms(List.of("ES256"));
        partner.setIssuer(System.getenv("PARTNER_ISSUER"));
        partner.setAudience(List.of(System.getenv("PARTNER_AUDIENCE")));
        JwtKeyConfig outbound = new JwtKeyConfig();
        outbound.setPem(System.getenv("OUTBOUND_SIGNING_KEY_PEM"));
        outbound.setAlgorithms(List.of("ES256"));
        outbound.setIssuer("https://shop.example");
        setKeys(Map.of("partner", partner, "outbound", outbound));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvJwtPlugin</class>
</plugin>
```

## Usage

Verify the token of an inbound callback and catch a rejected one:

```xml
<bpmn:serviceTask id="verifyCallback" name="Verify partner token">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="key">partner</operaton:inputParameter>
        <operaton:inputParameter name="jwt">${callbackToken}</operaton:inputParameter>
        <operaton:inputParameter name="requiredClaims">sub,status</operaton:inputParameter>
        <operaton:outputParameter name="orderId">${subject}</operaton:outputParameter>
        <operaton:outputParameter name="paymentStatus">${claims.status}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>jwt-verify</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:boundaryEvent id="tokenInvalid" attachedToRef="verifyCallback">
  <bpmn:errorEventDefinition errorRef="Error_jwt_invalid"
      operaton:errorCodeVariable="rejectionCode" operaton:errorMessageVariable="rejectionReason" />
</bpmn:boundaryEvent>
<!-- <bpmn:error id="Error_jwt_invalid" errorCode="JWT_INVALID" /> -->
```

Issue a token for an outbound call:

```xml
<bpmn:serviceTask id="issueToken" name="Issue confirmation token">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="key">outbound</operaton:inputParameter>
        <operaton:inputParameter name="algorithm">ES256</operaton:inputParameter>
        <operaton:inputParameter name="expiresIn">PT5M</operaton:inputParameter>
        <operaton:inputParameter name="claims">
          <operaton:map>
            <operaton:entry key="sub">${orderId}</operaton:entry>
            <operaton:entry key="status">confirmed</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:outputParameter name="confirmationToken">${token}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>jwt-sign</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

As a delegate, the inputs are local variables of the task (`operaton:inputOutput` on the task) and the results become process variables named `<resultPrefix><Name>`, by default `jwtToken`, `jwtSubject`, `jwtClaimsJson` and so on:

```xml
<bpmn:serviceTask id="verify" operaton:delegateExpression="${jwtVerifyDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="key">partner</operaton:inputParameter>
      <operaton:inputParameter name="jwt">${callbackToken}</operaton:inputParameter>
      <operaton:inputParameter name="resultPrefix">partner</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

On a plain engine, use `operaton:class="io.github.kthoms.operaton.connector.jwt.delegate.JwtVerifyDelegate"` (and `JwtSignDelegate`, `JwtEncryptDelegate`, `JwtDecryptDelegate`, `JwtDecodeDelegate`); they find the keys through the engine's `JwtPlugin`.

### Parameters

A connector rejects a parameter it does not know. A delegate reads only the parameters of its operation and leaves the task's other local variables alone, except a local variable named like a credential or endpoint (`token`, `secret`, `password`, `pem`, `jwk`, `jwks`, `jwksUrl`, `privateKey`, `publicKey`, `signingKey`, `apiKey`, `accessToken`, `authorization`, `url`, `secretKey` and their snake-case forms (`jwks-url` too), case-insensitive), which fails the task with a message naming the variable, never its value: keys are configuration. That is why the token parameter is named `jwt`.

| Parameter | Type | Default | Operations | Meaning |
|---|---|---|---|---|
| `key` | text | `default-key`, or the only key | sign, verify, encrypt, decrypt | Name of a configured key (`keys.<name>`) |
| `jwt` | text | | verify, decrypt, decode (required); encrypt | The compact token, at most 65536 characters. For `jwt-encrypt`: a signed JWT to seal (nested JWT); give `claims` or `jwt`, not both |
| `claims` | map, or JSON object text | | sign (required), encrypt | The claims to issue. Values: text, numbers, booleans, lists, maps; at most 64 levels deep and 65536 characters as JSON. `exp`, `iat`, `nbf` are numbers (seconds since the epoch) |
| `algorithm` | text | the key's only algorithm | sign, encrypt | One of the key's `algorithms`; required when the key lists several |
| `encryptionMethod` | text | the key's only method | encrypt | One of the key's `encryption-methods` |
| `expiresIn` | ISO-8601 duration (`PT10M`) or seconds | the key's `token-lifetime` | sign, encrypt | Lifetime of the token; positive, at most `max-token-lifetime`. Not together with an `exp` claim |
| `issuer` | text | the key's `issuer` | verify, decrypt | Expected `iss`; must equal the key's `issuer` when one is configured |
| `audience` | text, comma-separated text or list | the key's `audience` | verify, decrypt | Accepted `aud` values (one must be in the token); when the key configures `audience`, only a subset of it |
| `requiredClaims` | comma-separated text or list | | verify, decrypt | Claims that must be present (`exp` is always required while `require-expiration` is true) |
| `resultPrefix` | text | `jwt`; `jwtUnverified` for `jwt-decode` | delegates only | Prefix of the result variables: `<resultPrefix><Name>` with the result name capitalised |

### Results

The connector hands these names to its output mappings (`${token}`, `${claims.status}`); the delegate stores each as `<resultPrefix><Name>`, except the `claims` map (an untyped map would be stored Java-serialized; use `<prefix>ClaimsJson`). A delegate stores a text longer than `string-variable-limit` (default 2000) as a JSON object value that reads back as the same `String` (needs Spin JSON). A connector output mapping stores a plain string: a JWE or a token with many claims that can exceed the string column (2000 characters on Oracle, 4000 elsewhere) must be produced or read by the delegate, otherwise the task fails when the value does not fit.

| Result | Type | Operations | Meaning |
|---|---|---|---|
| `token` | text | sign, encrypt | The compact JWS (3 parts) or JWE (5 parts) |
| `algorithm` | text | all | The `alg` of the token |
| `encryptionMethod` | text | encrypt, decrypt, decode (JWE) | The `enc` of the token |
| `keyId` | text | all | The `kid` of the header (sign: the key's `key-id`; encrypt to a JWK set: the recipient key's `kid`) |
| `verified` | boolean | verify (`true`), decode (`false`) | Whether the token was checked; a decode result is never verified |
| `encrypted` | boolean | decode | Whether the token is a JWE (then no claims are returned) |
| `issuer`, `subject` | text | verify, decrypt, decode | `iss`, `sub` |
| `jwtId` | text | all with claims | `jti` |
| `expiresAt` | number | all with claims | `exp` in seconds since the epoch, or null |
| `claims` | map | verify, decrypt, decode | All claims; numbers as `Long` or `Double` |
| `claimsJson` | text | verify, decrypt, decode | All claims as JSON (map it with `${S(claimsJson)}` for Spin) |
| `headerJson` | text | verify, decrypt, decode | The protected header as JSON |
| `nested` | boolean | decrypt | Whether the JWE carried a signed JWT (`cty: JWT`) |
| `nestedToken` | text | decrypt | The signed JWT inside a nested JWE: verify it with `jwt-verify` next |

**`jwt-decode` results are named differently, on purpose.** Nobody checked signature, expiry, issuer or audience of a decoded token: anyone can write any claim into it. Its results therefore always carry the prefix `jwtUnverified`: a `jwt-decode` connector hands `jwtUnverifiedSubject`, `jwtUnverifiedClaims`, `jwtUnverifiedClaimsJson`, `jwtUnverifiedVerified` (always `false`) and so on to its output mappings, and `JwtDecodeDelegate` stores them as the process variables `jwtUnverifiedSubject`, ... (its default `resultPrefix` is `jwtUnverified`). A later task that reads `jwtSubject` or `${subject}`, the names a verify writes, can never pick up an unverified value by accident. **Do not base a decision on these variables**; verify the token with `jwt-verify`. Setting `resultPrefix` on the decode delegate overrides this protection and is on you.

**Where results are stored.** Process variables are stored as plain text in the engine's database and history, readable by everyone with access to Cockpit, the REST API or the database, and they stay in history until its time to live ends. This includes a signed token (`token`, a bearer credential until it expires), the decrypted claims (`claims`, `claimsJson`, which may be personal data) and `nestedToken`. If that is not acceptable, make the variable transient (map the connector output to a `transient` variable, or set a transient `Variable` in the delegate's listener chain), keep the token's lifetime short, and set a short `historyTimeToLive` on the process.

### Errors

A token that is rejected throws the BPMN error `JWT_INVALID`; its message is `<reason>: <detail>`, where the reason is one of the fixed codes below and the detail is fixed text naming only configured values (key name, configured algorithms, issuer, audiences). It never contains the token, a claim value, key material, a `kid` from a remote JWK set or the message of the JOSE parser; those details go to the debug log only:

| Reason | When |
|---|---|
| `malformed` | Not a compact JWS or JWE, or unparseable claims |
| `too-long` | Longer than 65536 characters |
| `unsecured` | `alg: none` |
| `wrong-form` | A JWE given to `jwt-verify`, or a JWS given to `jwt-decrypt`; claim checks (`issuer`, `audience`, `requiredClaims`) given to `jwt-decrypt` for a nested JWE, which cannot apply them |
| `algorithm-not-allowed` | `alg` or `enc` is not in the key's lists |
| `type-not-allowed` | `typ` is not accepted, for `jwt-verify` and `jwt-decrypt` alike (see `allowed-types`) |
| `unsupported-header` | `crit` parameters, or `zip` in a JWE |
| `unknown-key` | The `kid` does not match the key, or the JWK set has no fitting key. A token with an unknown `kid` fetches the set again once, at most every `jwks-refresh-min-interval`: inside that interval a token signed with a rotated partner key is rejected with `unknown-key` and not retried, until the interval has passed or the cache TTL expires. A token without `kid` never triggers a fetch (only the TTL does) |
| `bad-signature` | The signature does not verify |
| `decryption-failed` | The token cannot be decrypted with the key |
| `expired`, `not-yet-valid` | `exp` / `nbf` outside the clock skew; `iat` further in the future than the clock skew |
| `issuer-mismatch`, `audience-mismatch`, `missing-claim` | The claims checks |

Everything else fails the task with a `JwtConnectorException`, which the engine turns into an incident (or a failed job with its retries on an asynchronous task): an invalid parameter, an unknown key name, a key that cannot do the operation (a public key asked to sign), a JWK set that cannot be fetched or parsed. An invalid key configuration stops the engine at startup.

### Security model

- **Keys are configuration, never input.** Process variables name a key (`key`), they never carry key material or a JWKS URL; credential-like parameter names are refused.
- **An explicit algorithm list per key** (`algorithms`, required). Refused outright: `none`, `RSA1_5` (padding oracle), `PBES2-*` (password-based), `ES256K`, `Ed448`, and the content encryption `XC20P`. At startup every listed algorithm must fit the key (an HS algorithm needs a shared secret at least as long as the hash, RS/PS an RSA key of at least 2048 bits, ES the matching curve, EdDSA an Ed25519 key, `dir`/AES key wrap a secret of exactly the right length), so an HMAC can never be checked with an RSA public key. A JWK set (`jwks-url`) accepts asymmetric algorithms only.
- **Claims checks:** `exp` required (unless `require-expiration: false`), `exp`, `nbf` and `iat` with `clock-skew` (default 60 s, at most 10 min; an `iat` further in the future than the skew is rejected), `iss` and `aud` when configured or given, `typ` absent or `JWT` unless `allowed-types` says otherwise (verify and decrypt), `crit` refused.
- **An encrypted token is not evidence of its sender unless it is nested.** A non-nested JWE decrypted with an asymmetric algorithm (`RSA-OAEP*`, `ECDH-ES*`) proves confidentiality only: anyone with the recipient's public key can create such a token, so its `iss`, `aud` and `exp` claims, which `jwt-decrypt` checks, do not show that the partner sent it. To authenticate the sender, nest a signed JWT (`cty` `JWT`) and verify `nestedToken` with `jwt-verify`. Symmetric algorithms (`dir`, `A*KW`, `A*GCMKW`) authenticate the holder of the shared secret, and nothing more: anyone holding that secret can create the token. `jwt-decrypt` checks no signature, and it checks no claims of a nested JWE.
- **A JWK set needs `issuer` and `audience`.** The JWK set of an identity provider is usually shared by all its applications and customers: without an issuer and audience check, a token the provider issued for another application verifies. A `jwks-url` key that verifies therefore does not start without `issuer` and a non-empty `audience`. The opt-outs `allow-any-issuer: true` and `allow-any-audience: true` exist for the rare case that really accepts every token of that provider (each logged as a warning at startup, and not combinable with the setting it replaces); **the risk is exactly that tokens meant for other applications are accepted.** A key used only for encryption is exempt. Static keys (`pem`, `jwk`, `secret`) are not forced to configure `audience` at startup, because their holder is usually the only issuer, but a static key without `audience` **refuses a token that carries an `aud` claim** (`audience-mismatch`), as such a token names other recipients (RFC 7519 section 4.1.3): configure `audience`, or `allow-any-audience: true` to accept it. A token without `aud` passes. Set `issuer` and `audience` for static keys too: a shared secret or key pair used for several purposes has the same confusion risk.
- **`jwt-sign` and `jwt-encrypt` only narrow.** A call may leave out `iss` and `aud` (the key's values are used) or name fewer of the key's `audience` values; a call can neither change `iss` nor name an audience the key does not list.
- **JWK sets** are fetched only from the configured `jwks-url`, which must be `https` (plain `http` only with `allow-insecure-http: true`, logged as a warning, for tests), without user info; redirects are not followed; an answer is at most 256 KiB and 100 keys; private members of a published key are ignored; an entry that cannot be read, or that uses a key type or curve the connector does not support (for example secp256k1), is skipped, and a set none of whose entries can be read fails. The set is cached for `jwks-cache-ttl`; an unknown `kid` fetches it once more, at most every `jwks-refresh-min-interval` (at least 1 s) counted from the last fetch **attempt**, successful or not, so forged `kid`s cannot make the engine hammer the partner, not even while its endpoint is down; a failed fetch is also answered from memory for at most 5 s (and at most `jwks-refresh-min-interval`). An expired set is never used: when its refetch fails, the call fails with an incident or a failed job, not with `JWT_INVALID`. Concurrent calls share one fetch and wait for it for at most `request-timeout`; no lock is held during the network call. Each fetch is bounded by `request-timeout`, the body read included.
- **No secrets in messages, logs or `toString()`**: key material and JWKS URLs are masked; exception messages name the key, never the token.
- **PEM certificates** are checked at startup only: a `CERTIFICATE` block that is expired or not yet valid stops the engine; **a certificate that expires while the engine runs is not noticed** until the next start, so rotate the key (or use the `PUBLIC KEY` block) before `notAfter` and restart (configure the current certificate, or the `PUBLIC KEY` block, which has no validity dates). Certificate chains, revocation and the issuer of the certificate are not checked: the certificate is only a container for the public key.
- **Replay** is not detected by the connector (it keeps no state): a verified token can be presented again until it expires. Keep lifetimes short, and if a callback must be processed once, use its `jti` (result `jwtId`) as the business key or a correlation key of the process.

### Limitations

- **No proxy for the JWK set.** The JWK set is fetched with a JDK `HttpClient` built without a proxy, and the connector has no proxy setting. A `jwks-url` key therefore needs a direct route to the endpoint; an engine that reaches the partner only through an egress proxy cannot use it.
- **The JWK set fetch runs inside the engine transaction.** The call that needs a set (verify or encrypt) fetches it synchronously in the engine command that runs the task, so the transaction waits for that fetch for up to `request-timeout` (default 10 s); concurrent calls wait for the same fetch for at most `request-timeout`. An unreachable set therefore holds the transaction for that long before the task fails. The example's `verify` runs in the start transaction, so an unreachable set fails the start.

## Configuration

Spring Boot properties under `operaton.extensions.connector.jwt.` (the setters of `JwtPlugin` and `JwtKeyConfig` for a plain engine; Java names are camel case). `pem`, `jwk` and `secret` are secrets: read from configuration only, never logged, not part of `toString()`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the starter off |
| `default-key` | | Key used when a call names none; optional with exactly one key |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases |
| `keys.<name>.pem` | | PEM text: a PKCS#8 `PRIVATE KEY` (RSA, EC, Ed25519; the RSA public key is derived), a `PUBLIC KEY`, a `CERTIFICATE` (refused when expired or not yet valid), or a private and a public key that belong together. `RSA PRIVATE KEY`/`EC PRIVATE KEY` and encrypted keys are refused (convert with `openssl pkcs8 -topk8 -nocrypt`). Line breaks may be spaces |
| `keys.<name>.jwk` | | One JSON Web Key (RSA, EC P-256/384/521, OKP Ed25519, oct), public or private |
| `keys.<name>.secret` | | A shared secret (UTF-8) for HS, `dir` or AES key wrap, used exactly as configured: surrounding whitespace is part of the secret, so a secret read from a file that ends in a newline must be stripped by the deployer |
| `keys.<name>.jwks-url` | | URL of a JWK set (public keys) to verify with or encrypt to. Exactly one of `pem`, `jwk`, `secret`, `jwks-url` per key |
| `keys.<name>.algorithms` | | Required. The `alg` values the key accepts, e.g. `ES256`, `RS256,PS256`, `RSA-OAEP-256` |
| `keys.<name>.encryption-methods` | | The `enc` values, required when `algorithms` lists a JWE algorithm (`A128GCM`, `A192GCM`, `A256GCM`, `A128CBC-HS256`, `A192CBC-HS384`, `A256CBC-HS512`) |
| `keys.<name>.key-id` | | The `kid` written by sign/encrypt; checked against a token's `kid` when both are present; with `jwks-url`, chooses the key to encrypt to |
| `keys.<name>.issuer` | | `iss` written by sign/encrypt; verify/decrypt check the token's `iss` against it when it is set (or the call's `issuer` is given). **Required with `jwks-url`** (unless `allow-any-issuer`), recommended for every key |
| `keys.<name>.audience` | | `aud` written by sign/encrypt (a call may name only some of them); when it is set, verify/decrypt accept only a token whose `aud` contains one of them. **Required with `jwks-url`** (unless `allow-any-audience`), recommended for every key |
| `keys.<name>.allow-any-issuer` | `false` | Lets a `jwks-url` key that verifies go without `issuer`: accepts a token of any issuer that signs with a key of the set. Logged as a warning. Not together with `issuer` |
| `keys.<name>.allow-any-audience` | `false` | Lets a key that verifies or decrypts go without `audience` and still accept a token that carries an `aud` claim (required with `jwks-url`; a static key without `audience` refuses such a token): accepts a token issued for any application. Logged as a warning. Not together with `audience` |
| `keys.<name>.allowed-types` | | Accepted `typ` values. Empty: `typ` absent or `JWT`. Set: `typ` must be one of them |
| `keys.<name>.require-expiration` | `true` | Whether verify/decrypt require `exp` |
| `keys.<name>.clock-skew` | `60s` | Tolerance for `exp` and `nbf`, 0 to 10 min |
| `keys.<name>.token-lifetime` | `5m` | Lifetime of an issued token without `expiresIn`, 1 s to `max-token-lifetime`; a value above `max-token-lifetime` fails engine start |
| `keys.<name>.max-token-lifetime` | `24h` | Longest lifetime sign/encrypt accept, 1 s to 366 days; `token-lifetime` must not exceed it (with the defaults, 5m is below 24h) |
| `keys.<name>.request-timeout` | `10s` | Bound of one JWK set fetch, 1 s to 2 min |
| `keys.<name>.jwks-cache-ttl` | `5m` | How long a fetched JWK set is used, 1 s to 24 h |
| `keys.<name>.jwks-refresh-min-interval` | `30s` | Shortest interval between two fetch attempts for an unknown `kid`, counted from the last attempt (failed ones too), 1 s to `jwks-cache-ttl` |
| `keys.<name>.allow-insecure-http` | `false` | Accept an `http` `jwks-url`; for tests only, logged as a warning |

Everything is validated at startup, including that the key material fits every listed algorithm; an invalid configuration stops the engine. No network call is made at startup: the first verify or encrypt with a `jwks-url` key fetches the set. Key names match `[A-Za-z0-9][A-Za-z0-9._-]{0,63}`. A configuration without keys starts (for `jwt-decode` only).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The connector runs on classes of the engine's implementation packages, not on its public API: `JwtPlugin` extends `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` and is registered in the engine's `ProcessEngineConfigurationImpl` plugin list (`JwtPlugin.java`); `JwtKeyRegistry.current()` finds the registry through `org.operaton.bpm.engine.impl.context.Context`, which the connectors (`org.operaton.connect.impl.AbstractConnector`) and the delegates (`delegate/AbstractJwtDelegate.java`) need because they hold no reference to the plugin; `delegate/LongText.java` reads the engine's variable serializers from `ProcessEngineConfigurationImpl`. The Connect SPI interfaces (`org.operaton.connect.spi`) are the public part. A new Operaton minor may change these classes, and the failure is a `NoSuchMethodError` or `NoClassDefFoundError` at engine start or in a running job. Therefore every declared minor is built and tested against its own pinned version: CI's compatibility matrix is generated from the declared minors (`.github/scripts/compat-matrix.sh`), which fails when a declared minor has no `compatibility/operaton-<minor>/` folder. A new minor is declared only after its verified run passes.

Standards: JWT (RFC 7519), JWS (RFC 7515), JWE (RFC 7516), JWK (RFC 7517), JWA (RFC 7518), EdDSA for JOSE (RFC 8037, Ed25519). Nimbus JOSE+JWT 10.11.1.

## Example

[`example/`](example/): a partner payment callback is verified against the partner's JWK set (a WireMock container with shipped mappings), a rejected token ends at a "Callback rejected" event, and the order is confirmed to the partner with a token the application signs with its own ES256 key; tested end to end with PostgreSQL via Testcontainers.

## Development

```bash
cd connectors/jwt   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl jwt-connector -am verify -Doperaton.version=2.0.0   # another Operaton version; the pinned ones are in ../../compatibility/
```

External systems and how they are tested: the only external system of the connector is the JWK set endpoint (`jwks-url`). The unit tests run against the JDK `HttpServer`, a protocol-level stub that serves a JWK set over real HTTP on a loopback port; no emulator exists for a plain HTTP JWK set, so a stub of the protocol is the real boundary here. The example's integration test runs WireMock 3.13.2 (serving the shipped mappings) and PostgreSQL 17 as Testcontainers. The JWK and JWK set fixtures are generated when the test JVM starts and have the shapes of RFC 7517 section 5 (JWK set) and the key and header layouts of the RFC 7515 appendix A examples; the Ed25519 signature is checked against the RFC 8037 appendix A test vector.

Tests: startup validation of every key property (refused algorithms, algorithm/key fit, secret lengths, RSA size, durations and their boundaries, `https` JWKS URLs, PEM and JWK parsing without quoting the material); the five operations against a fixed clock (every algorithm family, the RFC 8037 Ed25519 test vector, `alg: none`, HMAC-with-RSA-public-key confusion, tampered tokens, `kid` mismatch, `crit`, `typ`, `exp`/`nbf` at the clock-skew boundary, `iss`/`aud`, required claims, every JWE family including nested JWTs and refused `zip`, decode flags, parameter limits, credential-like names); the JWK set source against a JDK `HttpServer` (selection by `kid`, the cache TTL boundary, rotation and its rate limit, keys skipped with a reason, 404, redirect not followed, not JSON, no keys, more than 100 keys, the 256 KiB cap, a stalled answer ended by `request-timeout`); engine tests with an embedded engine (H2, Spin JSON) running the connectors and delegates from BPMN, including the `JWT_INVALID` boundary event, a `token` local variable refused and a result over the string-variable-limit; engine configuration tests (subclass for a shared engine, missing plugin, composite plugin, bad configuration); the plugin lifecycle; `LongText` at 2000/2001 and 4000; the starter's auto-configuration test with an engine; and the example's end-to-end IT with PostgreSQL and a WireMock container serving the shipped mappings.

### Design decisions and guesses

- **Five connector ids instead of one with an `operation` parameter**: each has a small fixed parameter set, which the connector checks strictly; the error model (BPMN error for a rejected token only) is the same for all.
- **The token parameter is `jwt`**: `token` is on the repository's fixed list of refused credential names for delegates (`CFG-12`), and a delegate must be able to read the parameter.
- **EdDSA without Google Tink**: Nimbus needs Tink for Ed25519; the connector signs and verifies Ed25519 with the JDK (`internal/Ed25519Jdk.java`), checked against the RFC 8037 test vector, so the only runtime dependency is Nimbus. Ed448 is refused.
- **Own PEM reader** (PKCS#8, SubjectPublicKeyInfo, X.509 certificate) instead of Nimbus's, which needs BouncyCastle; legacy PKCS#1/SEC1 and encrypted keys are refused with a conversion hint.
- **`RSA-OAEP` (SHA-1) is allowed**, `RSA1_5` is not: OAEP with SHA-1 is still considered safe for key transport, PKCS#1 v1.5 encryption is not (guess on the threshold; a key only accepts it when it is listed).
- **Verify enforces the key's `issuer`/`audience`** and only lets a call narrow them, so a modeller cannot loosen a check that operations configured.
- **Unknown `kid` refresh** is rate-limited by `jwks-refresh-min-interval` (default 30 s) to protect the partner endpoint from forged `kid`s; a rotated key is picked up at the latest after that interval.
- **`jwt-decode` still parses strictly** (header JSON, size limit) and returns `verified = false`, so a model that maps its result cannot mistake it for verified data.
- **No replay cache**: the connector is stateless; replay protection is the process's (business key or correlation by `jti`).
- **Defaults** (60 s clock skew, 5 min token lifetime, 24 h max lifetime, 5 min JWKS cache) follow common OIDC library defaults (guess: not tuned against a specific partner).
- **Closing:** `JwtKeyRegistry.close()` refuses further calls; the JDK `HttpClient` of a JWK set has no `close()` before Java 21 (the build targets 17) and is released by garbage collection once the registry is unreachable.
- **Long results:** the delegates' values pass through `delegate/LongText.java` (copied from the Notion connector of this repository, which ported it from CIB seven, see `NOTICE`). The delegates make no external write, so there is no storability check before the call.

### Sources

Fresh code on top of [Nimbus JOSE+JWT](https://connect2id.com/products/nimbus-jose-jwt) (Apache-2.0); the algorithm guidance follows RFC 7518, RFC 8037 and RFC 8725 (JWT Best Current Practices: explicit algorithms, no `none`, key-type checks, `typ`). The n8n JWT node was an idea source for the operation set only. `delegate/LongText.java` is ported code (CIB seven, Apache-2.0, via the Notion connector of this repository; see `NOTICE`); nothing else is.

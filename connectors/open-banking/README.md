# Open Banking connector

Reads bank accounts, balances and transactions through the PSD2 aggregators GoCardless Bank Account Data and Tink from BPMN processes, with the end user consent flow as a user task.

GoCardless Bank Account Data was formerly Nordigen. The connector returns the consent link, the process waits for the end user at the bank, then reads the data.

## When to use

Use it when a process needs the bank data of a person or company that grants access: a loan application that checks balances and income, an onboarding that verifies an account, a bookkeeping process that fetches transactions. The consent is a human step at the bank, so the model has the shape *create consent link, user task, check consent, read data*; a consent runs out (90 days in PSD2) and the connector reports the expiry and creates the renewal link, so a process can renew before the data stops.

The provider call is not part of the engine transaction: when a job fails after the provider answered, the engine rolls back its own changes and retries the job, and the call is made again. A consent is not created twice (the requisition `reference` is derived from the job, see "Errors, retries and idempotency"), which needs the task to be `asyncBefore` so that a job exists; other reads are repeated harmlessly. Results longer than the `string-variable-limit` (default 2000 characters) are stored as JSON object values, which needs Spin JSON in the engine.

Which provider is a property of a named connection, not of the process: the same BPMN runs against GoCardless or Tink when the `connection` differs. Both providers are reached at their fixed hosts only (`bankaccountdata.gocardless.com`, `api.tink.com`).

Not for payments: there is no payment initiation (PIS). Not an account information service of your own: the aggregator holds the licence and the bank connections, this connector is the client. Each aggregator has its own coverage of banks and countries; check the institution list of the provider before you commit to one. Webhooks of the providers (consent changes) are not received here; the process polls the consent status, and the [webhook connector](../webhook/README.md) can receive provider callbacks if you need them.

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here. The artifact has no other runtime dependencies: calls use the JDK HTTP client and an own JSON reader.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.open-banking</groupId>
  <artifactId>open-banking-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one connection (see Configuration); the application refuses to start without one. The starter also registers the delegate beans `institutionsListDelegate`, `consentCreateDelegate`, `consentStatusDelegate`, `accountsListDelegate`, `balancesReadDelegate`, `transactionsReadDelegate`, `consentExpiryDelegate` and `consentRenewDelegate`.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.open-banking</groupId>
  <artifactId>open-banking-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
OpenBankingConfig bank = new OpenBankingConfig();
bank.setProvider(OpenBankingConfig.Provider.GOCARDLESS);
bank.setSecretId(System.getenv("GOCARDLESS_SECRET_ID"));
bank.setSecretKey(System.getenv("GOCARDLESS_SECRET_KEY"));
OpenBankingPlugin openBanking = new OpenBankingPlugin();
openBanking.setConnections(Map.of("bank", bank));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(openBanking);
```

**Long results need Spin JSON (optional)**: a delegate stores a text longer than the `string-variable-limit` (default 2000 characters; a transaction list easily is) as a JSON object value, which needs `operaton-engine-plugin-spin` and `org.operaton.spin:operaton-spin-dataformat-json-jackson` in the engine. Without them such a read fails the task with an explanation (nothing is stored, a retry is harmless), and a consent creation is refused before the call when the limit is below 256 characters. Connector tasks map their results themselves and do not need it.

**Shared engine / distribution**: put `open-banking-connector-VERSION.jar` into the engine's `lib/`. The plugin's `connections` are objects, which the `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `OpenBankingPlugin` that builds its connections in the constructor from environment variables and is registered in `bpm-platform.xml` by its class name, with no `<properties>` (the tests build an engine with exactly this class, `SharedEnginePluginTest`):

```java
public class EnvOpenBankingPlugin extends OpenBankingPlugin {
    public EnvOpenBankingPlugin() {
        OpenBankingConfig bank = new OpenBankingConfig();
        bank.setProvider(OpenBankingConfig.Provider.GOCARDLESS);
        bank.setSecretId(System.getenv("GOCARDLESS_SECRET_ID"));
        bank.setSecretKey(System.getenv("GOCARDLESS_SECRET_KEY"));
        setConnections(Map.of("bank", bank));
    }
}
```

A missing variable stops the engine at startup with the name of the setting (`connection 'bank': secret-id is required`), never its value.

**Provider side**: for GoCardless create a *secret id* and *secret key* in the Bank Account Data portal (User secrets); for Tink create an app in the Tink Console with the scopes `user:create`, `authorization:grant`, `accounts:read`, `balances:read`, `transactions:read` and `provider-consents:read`, and use its client id and secret.

## Usage

Every operation exists as a connector (`open-banking-<operation>`, input and output parameters in the model) and as a delegate (class `io.github.kthoms.operaton.connector.openbanking.delegate.<Operation>Delegate` or the bean named above; the same parameters as `operaton:inputParameter`, results as variables named `<resultPrefix><Name>`, default prefix `openBanking`).

| Operation | Connector id | Parameters (besides `connection`, `bpmnErrorOn`) | Main results |
|---|---|---|---|
| List institutions | `open-banking-institutions-list` | `country` (two letters, required), `includeTestProviders` (Tink) | `institutions` (JSON text: id, name, ...), `institutionCount` |
| Create consent link | `open-banking-consent-create` | `institution` (required), `redirect` (required, within `allowed-redirect-urls`), `reference`, `userLanguage`, `maxHistoricalDays`, `accessValidForDays`, `accountSelection` (GoCardless) | `consentId`, `link`, `reference`, `status`, `idempotentReplayed` |
| Read consent status | `open-banking-consent-status` | `consentId` | `status`, `providerStatus`, `accountIds`, `accountCount`; Tink also `consents` |
| List accounts | `open-banking-accounts-list` | `consentId`, `includeDetails` (GoCardless) | `accounts` (JSON text), `accountIds` (comma separated), `accountCount` |
| Read balances | `open-banking-balances-read` | `consentId`, `accountId` | `balances` (JSON text), `bookedBalance`, `availableBalance`, `currency` |
| Read transactions | `open-banking-transactions-read` | `consentId`, `accountId`, `dateFrom`, `dateTo` (`yyyy-MM-dd`), `maxTransactions`, `allowTruncation` | `transactions` (JSON text), `transactionCount`, `truncated` |
| Consent expiry | `open-banking-consent-expiry` | `consentId`, `renewBeforeDays` (default 7), `credentialsId` (Tink) | `expiresAt`, `expired`, `daysRemaining`, `renewalDueAt`, `status` |
| Renew consent | `open-banking-consent-renew` | `consentId`, `redirect`, `reference`, `credentialsId` (Tink) | new `consentId`, `previousConsentId`, `link`, `status` |

The parameters, as the code checks them (a text parameter is at most 2048 characters; blank counts as absent; a parameter an operation or provider does not take fails the call instead of being ignored):

| Parameter | Operations | Type | Required | Default | Bounds |
|---|---|---|---|---|---|
| `connection` | all | text | no | `default-connection`, or the only connection | a configured connection name |
| `bpmnErrorOn` | all | text, comma or semicolon separated | no | none (every failure is an incident) | `CONSENT_EXPIRED`, `CONSENT_NOT_GRANTED` |
| `country` | institutions-list | text | yes | | two letters |
| `includeTestProviders` | institutions-list (Tink only) | boolean | no | `false` | |
| `institution` | consent-create | id | GoCardless: yes; Tink: no (preselects the bank) | | 1-128 of `A-Z a-z 0-9 _ . -`, not only dots |
| `redirect` | consent-create, consent-renew | URL | yes; GoCardless consent-renew: no | GoCardless consent-renew: the redirect of the consent it renews (checked against the allow-list again) | absolute `https` URL with a host (`http` only for `localhost` or a loopback IP), at most 1024 characters, no credentials, fragment or `.`/`..` segments, within the connection's `allowed-redirect-urls` (see "Redirect allow-list") |
| `reference` | consent-create, consent-renew (GoCardless only) | text | no (outside a job: yes) | derived from the job: GoCardless the idempotency key, Tink its SHA-256 in hex | GoCardless: 1-256 printable ASCII characters, no whitespace, on renew different from the old consent's; Tink: 1-64 of `a-z 0-9 -` (the external user id). Unique per applicant and never from end-user input (see "Errors, retries and idempotency") |
| `userLanguage` | consent-create (GoCardless only) | text | no | not sent (the provider's default) | two letters (ISO 639-1) |
| `maxHistoricalDays` | consent-create (GoCardless only) | whole number | no | `90` | 1-730 |
| `accessValidForDays` | consent-create (GoCardless only) | whole number | no | `90` | 1-730 |
| `accountSelection` | consent-create (GoCardless only) | boolean | no | `false` | |
| `consentId` | consent-status, accounts-list, balances-read, transactions-read, consent-expiry, consent-renew | id | yes | | GoCardless: 1-128 of `A-Z a-z 0-9 _ . -`, not only dots; Tink: 1-64 of `a-z 0-9 -` |
| `accountId` | balances-read, transactions-read | id | yes | | 1-128 of `A-Z a-z 0-9 _ . -`, not only dots; must belong to the consent |
| `includeDetails` | accounts-list (GoCardless only) | boolean | no | `false` | |
| `dateFrom`, `dateTo` | transactions-read | date `yyyy-MM-dd` | no | not sent (the provider's default range) | `dateFrom` not after `dateTo` |
| `maxTransactions` | transactions-read | whole number | no | the connection's `max-transactions` (1000) | 1 to `max-transactions` (at most 10000) |
| `allowTruncation` | transactions-read | boolean | no | `false` (more transactions than allowed fail) | |
| `renewBeforeDays` | consent-expiry | whole number | no | `7` | 0-365 |
| `credentialsId` | consent-expiry, consent-renew (Tink only) | id | no | the linked or expired consent that expires first | 1-128 of `A-Z a-z 0-9 _ . -`, not only dots |
| `resultPrefix` | all delegates | text | no | `openBanking` | |

Every result also has `provider` (`gocardless` or `tink`). A connector task that asks the applicant for consent and then reads the balances:

```xml
<bpmn:serviceTask id="createConsent" name="Create consent link" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="institution">${institution}</operaton:inputParameter>
        <operaton:inputParameter name="redirect">${redirectUrl}</operaton:inputParameter>
        <operaton:outputParameter name="consentId">${consentId}</operaton:outputParameter>
        <!-- the link is a credential for a short time: a transient variable, never stored -->
        <operaton:outputParameter name="consentLink">
          <operaton:script scriptFormat="groovy">org.operaton.bpm.engine.variable.Variables.stringValue(link, true)</operaton:script>
        </operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>open-banking-consent-create</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<!-- not asynchronous: runs in the same transaction and sends ${consentLink} to the applicant -->
<bpmn:serviceTask id="sendLink" name="Send consent link" operaton:delegateExpression="${consentLinkMailer}"/>
<bpmn:userTask id="grantAccess" name="Grant bank access"/>
<bpmn:serviceTask id="readBalances" name="Read balances" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="consentId">${consentId}</operaton:inputParameter>
        <operaton:inputParameter name="accountId">${accountId}</operaton:inputParameter>
        <operaton:outputParameter name="bookedBalance">${bookedBalance}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>open-banking-balances-read</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The same as a delegate: `operaton:class="io.github.kthoms.operaton.connector.openbanking.delegate.BalancesReadDelegate"` with `consentId`, `accountId` and optionally `resultPrefix` as input parameters; the results become `openBankingBookedBalance`, `openBankingAvailableBalance` and `openBankingCurrency`.

### The consent flow

1. *Create consent link* returns the `link` to send the applicant to and the `consentId`. The bank redirects the applicant back to `redirect` when done. For GoCardless the link is valid for a limited time and the consent is an agreement plus a requisition; for Tink the link carries a short-lived authorization code, so create it right before the user task and not days earlier. **The link is a credential for a short time and must not be stored in a process variable or the history:** the delegates set it as a *transient* variable (`<resultPrefix>Link`); with a connector, map it to a transient variable (the script output parameter above, a groovy or other JSR-223 engine is needed) or pass it straight on. Either way, the step that sends it (mail, message, a page of your application) follows in the same transaction, that is without `asyncBefore`, and the user task then waits without the link.
   The bank sends the applicant back to `redirect`, which must lie within the connection's `allowed-redirect-urls` (see "Redirect allow-list" below).
2. The user task is completed when the applicant is back. The connector does not wait: the process decides how, for example a message from your redirect page, a timer boundary that reminds the applicant, or a clerk who completes the task.
3. *Read consent status* returns `status`: `PENDING` (not granted yet), `LINKED` (granted), `REJECTED`, `EXPIRED` or `ERROR`. `providerStatus` is the provider's own code. A provider status the connector does not know fails the task instead of being mapped to a guess.
4. The data operations check the consent first: an account that does not belong to the consent is never read, a consent that is not granted fails with `CONSENT_NOT_GRANTED`, an expired one with `CONSENT_EXPIRED`.
5. *Consent expiry* tells when the consent ends (`expiresAt`), whether it has (`expired`), how many days remain and from when a renewal is due (`renewalDueAt`, ISO-8601, `renewBeforeDays` before the expiry); *renew consent* then creates a new consent for the same bank with a new link and `previousConsentId` set to the old consent, which stays valid until it expires.

**Redirect allow-list.** Right after authenticating at the bank the applicant lands on `redirect`, so whoever can set that value could send them to a page of their own (a convincing phishing hand-off). Each connection therefore lists the addresses the bank may send the end user to, `allowed-redirect-urls`, and every consent creation and renewal checks its redirect against the list before any provider call, also when a GoCardless renewal reuses the redirect of the consent it renews (the list may have changed since). An entry names scheme, host, port and a path prefix, such as `https://app.example.com/consent/`: a redirect matches when scheme, host (whole, case-insensitive) and port are equal and its path is the entry's path or lies below it (`/consent/done`, not `/consent-other`); its query is free (GoCardless appends its own). Entries and redirects use `https`; `http` is accepted only for `localhost` and loopback IP literals (a local demo). An entry with credentials, a query, a fragment or a `.`/`..` segment stops the engine at startup. **With an empty list (the default) every consent creation and renewal fails** with "the connection has no allowed-redirect-urls"; the data operations do not need it. Tink additionally expects the redirect URI to be registered for the app in Tink Console, and no such list was found for GoCardless (both written from the providers' documentation, not verified against an account), so treat this list as the check that counts.

**The redirect page.** The connector receives no callback: your page at `redirect` only tells the process that the applicant is back. Do not trust what the bank appends to it: Tink's `state` is the `reference` (predictable, not a CSRF nonce) and `credentialsId` or GoCardless' `ref` can be forged by anyone who knows the URL. Use them to correlate at most, and always decide on *Read consent status*, which asks the provider.

Renewal before expiry: the expiry result drives a timer, the timer the renewal (as tested in `OpenBankingEngineTest`, which asserts the timer's due date, `previousConsentId` and the new link):

```xml
<bpmn:serviceTask id="checkExpiry" name="Check consent expiry" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="consentId">${consentId}</operaton:inputParameter>
        <operaton:inputParameter name="renewBeforeDays">7</operaton:inputParameter>
        <operaton:outputParameter name="renewalDueAt">${renewalDueAt}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>open-banking-consent-expiry</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<bpmn:intermediateCatchEvent id="renewalDue" name="Renewal due">
  <bpmn:timerEventDefinition>
    <bpmn:timeDate>${renewalDueAt}</bpmn:timeDate>
  </bpmn:timerEventDefinition>
</bpmn:intermediateCatchEvent>
<bpmn:serviceTask id="renewConsent" name="Renew consent" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="consentId">${consentId}</operaton:inputParameter>
        <operaton:outputParameter name="consentId">${consentId}</operaton:outputParameter>
        <operaton:outputParameter name="previousConsentId">${previousConsentId}</operaton:outputParameter>
        <operaton:outputParameter name="renewedLink">
          <operaton:script scriptFormat="groovy">org.operaton.bpm.engine.variable.Variables.stringValue(link, true)</operaton:script>
        </operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>open-banking-consent-renew</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
<!-- then, without asyncBefore, the step that sends ${renewedLink}, and a user task that waits for the applicant -->
```

### Results

Numbers that are money are strings with the scale the provider sent (`"1305.50"`, never a double); counts are integers; lists are JSON text. A text longer than the `string-variable-limit` (default 2000 characters, the engine's limit on Oracle) is stored by the delegates as a JSON object value that reads back as the same string; that needs Spin JSON in the engine, and a consent creation is refused before the call when the link could need it and the engine cannot store it. Connector output mapping is yours: map what you need with `outputParameter`, and map lists to a transient variable that a step in the same transaction aggregates (see "Personal data"); a delegate stores every result it returns.

Transactions have the fields `id`, `status` (`BOOKED` or `PENDING`), `bookingDate`, `valueDate`, `amount`, `currency`, `counterpartyName`, `description` and `reference` where the provider sends them. More than `maxTransactions` (default and upper bound: the connection's `max-transactions`, at most 10000) fails the call unless `allowTruncation` is `true`, in which case `truncated` is `true` and the first `maxTransactions` in the order the provider returned them are kept. Tink returns transactions in pages; when 100 pages were read and the provider still has more, the call fails the same way (narrow `dateFrom`/`dateTo`) unless `allowTruncation` is `true`, and then reports `truncated=true`. A list is never reported as complete while the provider has more.

### Errors, retries and idempotency

- `bpmnErrorOn` takes a comma separated list of `CONSENT_EXPIRED` and `CONSENT_NOT_GRANTED`; the selected kinds become the BPMN errors `OPEN_BANKING_CONSENT_EXPIRED` and `OPEN_BANKING_CONSENT_NOT_GRANTED` with the message in the error message variable. Without it they are incidents like every other failure. Provider errors (HTTP 4xx/5xx), timeouts and invalid input are always failures of the task; the message names the operation, connection, HTTP status and the provider's error type, never a secret or a response body.
- `429` is retried after the provider's `Retry-After` as long as it is at most `max-retry-wait`, otherwise the call fails at once with the wait in the message. Reads are also retried on `500/502/503/504` and on I/O failures, with an exponential delay from `retry-delay`, at most `max-retries` times. A request that creates something (agreement, requisition) is retried only on `429`, because after a lost answer it is not known whether it was created.
- **A retried job does not create a second consent.** The GoCardless requisition carries a `reference`: the one you pass, or one derived from the job (the idempotency key below; make the task `asyncBefore` so the job exists, otherwise a `reference` is required). Before creating, the connector looks for a live requisition with that reference and institution and returns it with `idempotentReplayed=true`. **An explicit `reference` must be unique per consent (one applicant, one institution):** a live requisition with the same reference and institution is replayed to whoever asks, so a reference reused across applicants returns another applicant's consent. Whoever can set `consentId` in a process can read that consent's data, so `consentId` must come from the process's own earlier step (the result of *Create consent link*), never from end-user input. If more requisitions exist than `max-list-pages` x 100 can show, it fails instead of risking a duplicate. For Tink the `reference` is the external user id (`a-z`, `0-9`, `-`, up to 64 characters) and becomes the `consentId`; without one it is the SHA-256 (hex) of the job's idempotency key, so the retry of the job finds its own user and every other job gets a new one. A `409` on user creation (the user exists) is reported as `idempotentReplayed=true` and a new Tink Link is issued **for that existing user**: whoever then grants access adds their bank to that user, and every process that holds the id reads all of that user's accounts. **An explicit Tink `reference` must be unique per applicant and unguessable, and never taken from end-user input or a guessable business number** (a customer number of another applicant would link both to one Tink user); leave it out to use the derived one.
- **One side effect can repeat: the GoCardless end user agreement.** The agreement is created before the requisition and has no reference the connector could look it up by (the API's `EndUserAgreement` has no such field, see the OpenAPI document below). A job whose requisition request fails before the provider created the requisition leaves that agreement unused, and its retry creates a new one (when only the answer was lost, the retry finds the requisition and its agreement is in use). The connector logs the unused agreement's id at WARN. An unused agreement grants nothing (it is accepted only through a requisition's link); to tidy up, delete it with `DELETE /api/v2/agreements/enduser/{id}/` or list the agreements (`GET /api/v2/agreements/enduser/`) and delete those with `accepted: null` that no requisition references.
- **The derived idempotency key.** For a task in the process instance that owns the job, with no call activity and no multi-instance on the way, the key is `operaton-<instance>-<job>-<activity>-<n>`, where `n` counts the calls of that activity within one run of the job (1 for the first). In every other case it is `operaton:<job>:<anchor>:<path>:<n>`: `anchor` is the root process instance (or `+<definition key>` of a root the job itself started, for example a timer start event, whose id is new on every run), `path` lists for every process level the definition key, the `#<loopCounter>` of each multi-instance on the way and the call activity that leads down, and ends with the calling activity; `n` counts calls with the same anchor and path. A key over 255 characters, or with a character outside printable ASCII, becomes `operaton-sha256-<hex>` of it (GoCardless accepts a reference of up to 256 characters). The retry of a failed job keeps the job id and repeats the same steps, so it derives the same keys; parallel multi-instance tasks, loops, called processes and the receivers of one signal each get their own key. Limits, where a retry can still get a new key or two calls the same one:
  - The collection of a multi-instance changes between runs: `loopCounter` *i* names the position, not the element, so key *i* can be reused for a different item.
  - The model changes between runs (a redeploy with `binding="latest"` that renames activities, or a migration): new keys, a second consent.
  - Several tokens of one pre-existing instance with the identical path triggered by one throw fall back to `n` in the engine's order of their subscriptions; that order holds unless the set of subscriptions changes between runs.
  - Delegate code whose number of calls depends on time, randomness or external reads shifts `n`.
  - A retry under a new job id (a manual restart, a process instance modification, a new timer cycle) is new work and gets new keys.
  - With the engine's default `DbIdGenerator` (a plain engine), job and instance ids repeat across separate databases and after a restore from backup, so two engines that share one provider account can derive the same key. Use the UUID id generator (`StrongUuidGenerator`, the Spring Boot starter's default) for such engines, or pass an explicit `reference`.
- Every call is bounded: `request-timeout` per attempt (headers and body), `max-call-duration` for all attempts of one call, `max-operation-duration` for the whole operation including token calls, `max-response-bytes` for an answer. Tokens are cached in memory per connection and never logged; a `401` replaces the token once and repeats the call.

## Personal data

The results carry personal data of the applicant and of third parties:

| Operation | Personal data in the result |
|---|---|
| accounts-list | `iban`, `ownerName`, account `name` (GoCardless with `includeDetails`) |
| balances-read | the balances (financial data of the applicant) |
| transactions-read | per transaction `counterpartyName`, `description` (remittance text), `reference` (end-to-end id), amounts and dates |
| consent-status (Tink) | `consents`: the provider names and account ids per consent |
| consent-create, consent-renew | `link` (a credential for a short time, see "The consent flow") |

What a connector task maps with `outputParameter`, and every result of a delegate, is a process variable: it is written to the runtime variable table (`ACT_RU_VARIABLE`), with history to the history tables (`ACT_HI_VARINST`, `ACT_HI_DETAIL`), and shown in Cockpit. Therefore:

- Map lists to a **transient** variable (`Variables.stringValue(value, true)` in a script output parameter, as for the link) and aggregate them in a step that runs in the same transaction (no `asyncBefore` in between), storing only the figures the decision needs; the example's "Summarize transactions" stores two sums instead of the transaction list. Or read the data in your own delegate and keep it local to the task.
- Store only what the process needs (`ownerName` or `iban` only when the process checks them).
- Choose the history level and a short `historyTimeToLive` for processes that hold such variables, and run the history cleanup; with history level `full`, every update of a variable is kept as a detail.
- Incident messages never contain provider free text (only codes and ids), so failures do not copy personal data into the incident table.

## Configuration

The properties are read by the Spring Boot starter; the plain-engine plugin has the same settings as bean properties. A connection has one provider; its credentials come from configuration only, never from process variables.

| Property | Default | Meaning |
|---|---|---|
| `operaton.extensions.connector.open-banking.enabled` | `true` | Whether the Spring Boot auto-configuration is active. |
| `operaton.extensions.connector.open-banking.default-connection` | none | The connection used when a call names none; optional with exactly one connection. |
| `operaton.extensions.connector.open-banking.string-variable-limit` | `2000` | Longest text a delegate stores as a string variable, 1 to 4000. |
| `operaton.extensions.connector.open-banking.connections.<name>.provider` | required | `gocardless` or `tink`. |
| `...connections.<name>.secret-id` | required for GoCardless | The Bank Account Data secret id. |
| `...connections.<name>.secret-key` | required for GoCardless | The secret key. |
| `...connections.<name>.client-id` | required for Tink | The Tink client id. |
| `...connections.<name>.client-secret` | required for Tink | The Tink client secret. |
| `...connections.<name>.market` | required for Tink | Two-letter upper case country code of the users, for example `DE`. |
| `...connections.<name>.locale` | `en_US` | Tink Link locale, `xx_XX`. |
| `...connections.<name>.test-base-url` | none | Replaces the provider's host; must be a loopback address (WireMock in tests). |
| `...connections.<name>.connect-timeout` | `PT5S` | Connection timeout. |
| `...connections.<name>.request-timeout` | `PT30S` | One attempt, headers and body. |
| `...connections.<name>.max-retries` | `2` | Retries per call, 0 to 10. |
| `...connections.<name>.retry-delay` | `PT0.5S` | First retry delay, doubled each time. |
| `...connections.<name>.max-retry-wait` | `PT5S` | Longest wait for a retry, `Retry-After` included. |
| `...connections.<name>.max-call-duration` | `PT2M` | All attempts of one call, at most `PT1H`. |
| `...connections.<name>.max-operation-duration` | `PT5M` | One operation with all its calls, at most `PT1H`. Keep it below the job lock time; the engine logs a warning at start otherwise. |
| `...connections.<name>.max-response-bytes` | `8388608` | Largest accepted answer, at most 64 MiB. |
| `...connections.<name>.max-transactions` | `1000` | Most transactions of one read, 1 to 10000. |
| `...connections.<name>.max-list-pages` | `20` | Pages of 100 requisitions scanned for a repeated consent creation, 1 to 100. |
| `...connections.<name>.allowed-redirect-urls` | empty | The URLs (prefixes) the bank may send the end user back to, see "Redirect allow-list"; empty fails every consent creation and renewal. |

```yaml
operaton:
  extensions:
    connector:
      open-banking:
        default-connection: bank
        connections:
          bank:
            provider: gocardless
            secret-id: ${GOCARDLESS_SECRET_ID}
            secret-key: ${GOCARDLESS_SECRET_KEY}
            allowed-redirect-urls:
              - https://app.example.com/consent/
          tink-de:
            provider: tink
            client-id: ${TINK_CLIENT_ID}
            client-secret: ${TINK_CLIENT_SECRET}
            market: DE
            allowed-redirect-urls:
              - https://app.example.com/consent/
```

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a loan application that asks the applicant for bank consent in a user task, then reads accounts, balances and transactions and lets a clerk decide; it runs against a WireMock server that plays GoCardless, so no bank account is needed.

![Loan application](example/src/main/resources/bpmn/loan-application.png)

Run it from the extension's root, which has its own Maven Wrapper (JDK 21 and Docker; the compose file starts PostgreSQL and WireMock with the mappings of `example/wiremock/mappings`):

```bash
cd connectors/open-banking
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
./mvnw verify   # the extension's tests and the example's LoanApplicationIT (Testcontainers)
```

The walkthrough, including the two error paths, is in [`example/README.md`](example/README.md).

## Development

```bash
cd connectors/open-banking   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl open-banking-connector -am verify -Doperaton.version=2.0.0   # another Operaton version
```

**API versions.** The tests follow GoCardless Bank Account Data API v2 and Tink API v1 (OAuth, users, providers) with data v2 (accounts, balances, transactions), stubbed with WireMock; neither provider is called with real credentials. GoCardless Bank Account Data and Tink are hosted APIs with no emulator or container image, so the tests stub them with WireMock; the fixtures follow the API references listed below, not recorded responses.

**Tests.** Three rounds, all against WireMock in the response shapes of the providers' public API references, on a real embedded engine (H2) for the connectors and delegates: the happy paths of every operation for both providers (`GoCardlessApiTest`, `TinkApiTest`, `OpenBankingEngineTest`, the starter's `OpenBankingAutoConfigurationTest`), bad input and configuration (`InputValidationTest`, `ConfigurationTest`, `JsonTest`), the redirect allow-list on create, renew and the provider-returned redirect of a renewal (`RedirectAllowListTest`), records that never print tokens or secrets (`RedactionTest`), answers that lack an array the API reference always sends, which fail naming the operation and the key instead of reading as an empty list (`MissingArrayTest`, one row per site), and provider failures: `429` with and without a usable `Retry-After`, `5xx`, timeouts including a stalled body, oversized answers, a lost answer to a creating request followed by the job retry (`ProviderFailureTest`, and on the engine with a real failed and retried job in `OpenBankingEngineTest`). `EveryOperationEngineTest` runs every operation from BPMN, as connector and as delegate; `IdempotencyKeyTableTest` checks the derived keys for parallel multi-instance tasks, loops, called processes, the receivers of a signal and a timer start, including a failed and retried job; `OpenBankingEngineWithoutJsonSerializerTest` and `SharedEnginePluginTest` cover an engine without Spin and the shared-engine plugin subclass. The example's `LoanApplicationIT` runs the whole process on PostgreSQL and WireMock in Testcontainers.

**API references** the response shapes come from:

- GoCardless Bank Account Data: https://developer.gocardless.com/bank-account-data/ and the OpenAPI document https://bankaccountdata.gocardless.com/api/v2/swagger.json (token, institutions, agreements, requisitions, accounts, balances, details, transactions).
- Tink: https://docs.tink.com/api (OAuth token and authorization grants, user creation, Tink Link, provider consents, data v2 accounts, balances and transactions).

**Best-guess decisions** (the extension was built without waiting for answers, see the pull request):

- No SDK and no JSON library: the providers' APIs are small, the JDK HTTP client and a small JSON reader (exponent-safe: an absurd exponent fails instead of computing a huge number) keep the artifact free of runtime dependencies. The JSON reader and the HTTP retry rules are the ones of the other HTTP connectors of this repository.
- The consent is always a user task of the process; the connector does not wait for it and does not receive provider callbacks.
- One normalised consent status (`PENDING`, `LINKED`, `REJECTED`, `EXPIRED`, `ERROR`) for both providers, mapped from the GoCardless requisition status codes and the Tink credentials status; an unknown code fails loudly.
- For Tink the consent is the external user id (`consentId` = `reference`): data is read with a user token from an authorization grant for that user, and expiry comes from the provider consent's session expiry. **Written from Tink's documentation, not verified against a Tink account** (no account was available, so the tests only prove the connector against WireMock stubs of that documentation): the provider list path `/api/v1/providers/{market}`, the mapping of credentials statuses to the consent status, and the `409` answer of user creation meaning "exists". Check these three against a Tink account before production use; the other Tink calls are likewise stubbed from the reference pages, not run against Tink.
- A consent link is a credential for a short time (Tink's holds a delegated authorization code; create it right before the user task): the delegates set it as a transient variable that the next step in the same transaction passes on, and nothing writes it to the runtime or history tables. A connector's output mapping is yours; map it to a transient variable as shown above and never to a persisted one.
- Amounts are `BigDecimal` strings; Tink's `unscaledValue` and `scale` are combined without rounding.
- The provider hosts are fixed; the only override is a loopback `test-base-url` (an IP literal, or `localhost` when every address it resolves to is loopback), so a secret can never be sent to another host.
- The redirect allow-list (`allowed-redirect-urls`) is required for consent operations: an empty list refuses every consent creation and renewal before any provider call instead of allowing any host, so a connection that was not given the list fails loudly rather than open. Entries are prefixes (scheme, host, port, path below), not exact URLs, so one entry covers a redirect page with its own query parameters.
- The Tink external user id defaults to the SHA-256 of the job's idempotency key (64 hex characters, within Tink's `a-z 0-9 -`) instead of being required, so a process does not have to invent one and cannot accidentally reuse an applicant's.

**Ported and adapted code.** `delegate/LongText.java` is copied from `connectors/stripe` (originally CIB seven `connect/ai-agent`, Apache-2.0); the original header is kept and the origin is recorded in `NOTICE` and `origin.yml`. `internal/Json.java` and `internal/Codes.java` are adapted from `connectors/stripe` of this repository (same license; extensions share no code; `Json` reads whole numbers as `Long` and fractions as `BigDecimal` with an exponent limit). `internal/Http.java` is a new transport that follows the pattern of the Stripe client (explicit timeouts, bounded retry, capped body), and `internal/CallContext.java` is a new design based on the one of `connectors/stripe`: the key derives a requisition `reference`, and the pass counter belongs to the engine's registry.

**Limitations.** No payment initiation, no webhooks, no consent revocation by the connector. Mitigation for revocation: a GoCardless requisition is deleted by id with `DELETE /api/v2/requisitions/{id}/` (the connector has no operation for it; call it from your own code with the connection's token, [GoCardless OpenAPI document](https://bankaccountdata.gocardless.com/api/v2/swagger.json), checked there), and the end user can withdraw access at the bank. For Tink, remove the user or the credentials in Tink Console or at the bank (written from Tink's documentation, not verified against a Tink account). A consent also ends by itself at its expiry. Tink transactions are read up to 100 pages (more fails unless truncation is allowed). Only GoCardless and Tink; further aggregators would be further `BankingApi` implementations.

### Internal API

These engine implementation classes (not public API) are used; each exists with the same signature in every declared minor (2.0, 2.1, 2.2), which the build verifies by compiling and running the engine tests against each pinned version. Checked against `grep -rn "org.operaton.bpm.engine.impl" */src/main` and the method chains that reach classes without an import (`DbEntityManager`, `DbEntityCache`).

| Class | Used for | Where |
|---|---|---|
| `org.operaton.bpm.engine.impl.context.Context` | the command context, the executing activity of a connector call, the running engine's configuration | `internal/CallContext.java`, `OpenBankingRegistry.java`, `delegate/AbstractOpenBankingDelegate.java` |
| `org.operaton.bpm.engine.impl.context.BpmnExecutionContext` | the execution a connector call runs in | `internal/CallContext.java` |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` (`#getCurrentJob`, `#getDbEntityManager`) | the job a call runs in; the weak key of the per-run pass counter | `internal/CallContext.java`, `internal/PassCounter.java` |
| `org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager#getDbEntityCache`, `org.operaton.bpm.engine.impl.db.entitymanager.cache.DbEntityCache#isTransient` | whether the root instance was created in this job (the key's anchor) | `internal/CallContext.java` |
| `org.operaton.bpm.engine.impl.persistence.entity.JobEntity` | the job of the call | `internal/CallContext.java` |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | the process levels, loop counters and super executions of the path; the activity of a delegate | `internal/CallContext.java`, `delegate/AbstractOpenBankingDelegate.java` |
| `org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping`, `InputParameter` | the names of the delegate's input parameters | `delegate/AbstractOpenBankingDelegate.java` |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | the variable serializers (is Spin JSON there?), the engine's plugins, the job executor | `delegate/LongText.java`, `delegate/AbstractOpenBankingDelegate.java`, `OpenBankingPlugin.java`, `OpenBankingRegistry.java` |
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin`, `ProcessEnginePlugin`, `CompositeProcessEnginePlugin` | the plugin itself, and finding it in the running engine | `OpenBankingPlugin.java`, `OpenBankingRegistry.java` |
| `org.operaton.bpm.engine.impl.jobexecutor.JobExecutor` | the job lock time the call times are compared with | `OpenBankingPlugin.java` |
| `org.operaton.connect.impl.AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse`, `AbstractRequestInvocation` | the base classes of the connector, its request and response | `connector/OpenBankingConnector.java`, `connector/OpenBankingRequest.java`, `connector/OpenBankingResponse.java` |

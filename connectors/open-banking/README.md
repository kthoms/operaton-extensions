# Open Banking connector

Reads bank accounts, balances and transactions through the PSD2 aggregators GoCardless Bank Account Data (formerly Nordigen) and Tink from BPMN processes, with the end user's consent as a user task: the connector returns the consent link, the process waits for the applicant, then reads the data.

## When to use

Use it when a process needs the bank data of a person or company that grants access: a loan application that checks balances and income, an onboarding that verifies an account, a bookkeeping process that fetches transactions. The consent is a human step at the bank, so the model has the shape *create consent link, user task, check consent, read data*; a consent runs out (90 days in PSD2) and the connector reports the expiry and creates the renewal link, so a process can renew before the data stops.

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

**Shared engine / distribution**: put `open-banking-connector-VERSION.jar` into the engine's `lib/`. The plugin's `connections` are objects, which the `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `OpenBankingPlugin` that builds its connections in the constructor from environment variables and is registered in `bpm-platform.xml` by its class name, with no `<properties>`.

**Provider side**: for GoCardless create a *secret id* and *secret key* in the Bank Account Data portal (User secrets); for Tink create an app in the Tink Console with the scopes `user:create`, `authorization:grant`, `accounts:read`, `balances:read`, `transactions:read` and `provider-consents:read`, and use its client id and secret.

## Usage

Every operation exists as a connector (`open-banking-<operation>`, input and output parameters in the model) and as a delegate (class `io.github.kthoms.operaton.connector.openbanking.delegate.<Operation>Delegate` or the bean named above; the same parameters as `operaton:inputParameter`, results as variables named `<resultPrefix><Name>`, default prefix `openBanking`).

| Operation | Connector id | Parameters (besides `connection`, `bpmnErrorOn`) | Main results |
|---|---|---|---|
| List institutions | `open-banking-institutions-list` | `country` (two letters, required), `includeTestProviders` (Tink) | `institutions` (JSON text: id, name, ...), `institutionCount` |
| Create consent link | `open-banking-consent-create` | `institution` (required), `redirect` (required), `reference`, `userLanguage`, `maxHistoricalDays`, `accessValidForDays`, `accountSelection` (GoCardless) | `consentId`, `link`, `reference`, `status`, `idempotentReplayed` |
| Read consent status | `open-banking-consent-status` | `consentId` | `status`, `providerStatus`, `accountIds`, `accountCount`; Tink also `consents` |
| List accounts | `open-banking-accounts-list` | `consentId`, `includeDetails` (GoCardless) | `accounts` (JSON text), `accountIds` (comma separated), `accountCount` |
| Read balances | `open-banking-balances-read` | `consentId`, `accountId` | `balances` (JSON text), `bookedBalance`, `availableBalance`, `currency` |
| Read transactions | `open-banking-transactions-read` | `consentId`, `accountId`, `dateFrom`, `dateTo` (`yyyy-MM-dd`), `maxTransactions`, `allowTruncation` | `transactions` (JSON text), `transactionCount`, `truncated` |
| Consent expiry | `open-banking-consent-expiry` | `consentId`, `renewBeforeDays` (default 7), `credentialsId` (Tink) | `expiresAt`, `expired`, `daysRemaining`, `renewalDueAt`, `status` |
| Renew consent | `open-banking-consent-renew` | `consentId`, `redirect`, `reference`, `credentialsId` (Tink) | new `consentId`, `previousConsentId`, `link`, `status` |

Every result also has `provider` (`gocardless` or `tink`). A connector task that asks the applicant for consent and then reads the balances:

```xml
<bpmn:serviceTask id="createConsent" name="Create consent link" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="institution">${institution}</operaton:inputParameter>
        <operaton:inputParameter name="redirect">${redirectUrl}</operaton:inputParameter>
        <operaton:outputParameter name="consentId">${consentId}</operaton:outputParameter>
        <operaton:outputParameter name="consentLink">${link}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>open-banking-consent-create</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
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

1. *Create consent link* returns the `link` to send the applicant to (show it in the user task, send it by mail, render it as a button) and the `consentId`. The bank redirects the applicant back to `redirect` when done. For GoCardless the link is valid for a limited time and the consent is an agreement plus a requisition; for Tink the link carries a short-lived authorization code, so create it right before the user task and not days earlier.
2. The user task is completed when the applicant is back. The connector does not wait: the process decides how, for example a message from your redirect page, a timer boundary that reminds the applicant, or a clerk who completes the task.
3. *Read consent status* returns `status`: `PENDING` (not granted yet), `LINKED` (granted), `REJECTED`, `EXPIRED` or `ERROR`. `providerStatus` is the provider's own code. A provider status the connector does not know fails the task instead of being mapped to a guess.
4. The data operations check the consent first: an account that does not belong to the consent is never read, a consent that is not granted fails with `CONSENT_NOT_GRANTED`, an expired one with `CONSENT_EXPIRED`.
5. *Consent expiry* tells when the consent ends (`expiresAt`), whether it has (`expired`), how many days remain and from when a renewal is due; *renew consent* then creates a new consent for the same bank with a new link and `previousConsentId` set to the old consent, which stays valid until it expires.

### Results

Numbers that are money are strings with the scale the provider sent (`"1305.50"`, never a double); counts are integers; lists are JSON text. A text longer than the `string-variable-limit` (default 2000 characters, the engine's limit on Oracle) is stored by the delegates as a JSON object value that reads back as the same string; that needs Spin JSON in the engine, and a consent creation is refused before the call when the link could need it and the engine cannot store it. Connector output mapping is yours: map what you need with `outputParameter` and keep lists out of process variables when they are long (read the transactions in a task and aggregate there).

Transactions have the fields `id`, `status` (`BOOKED` or `PENDING`), `bookingDate`, `valueDate`, `amount`, `currency`, `counterpartyName`, `description` and `reference` where the provider sends them. More than `maxTransactions` (default and upper bound: the connection's `max-transactions`, at most 10000) fails the call unless `allowTruncation` is `true`, in which case `truncated` is `true` and the first `maxTransactions` in the order the provider returned them are kept.

### Errors, retries and idempotency

- `bpmnErrorOn` takes a comma separated list of `CONSENT_EXPIRED` and `CONSENT_NOT_GRANTED`; the selected kinds become the BPMN errors `OPEN_BANKING_CONSENT_EXPIRED` and `OPEN_BANKING_CONSENT_NOT_GRANTED` with the message in the error message variable. Without it they are incidents like every other failure. Provider errors (HTTP 4xx/5xx), timeouts and invalid input are always failures of the task; the message names the operation, connection, HTTP status and the provider's error type, never a secret or a response body.
- `429` is retried after the provider's `Retry-After` as long as it is at most `max-retry-wait`, otherwise the call fails at once with the wait in the message. Reads are also retried on `500/502/503/504` and on I/O failures, with an exponential delay from `retry-delay`, at most `max-retries` times. A request that creates something (agreement, requisition) is retried only on `429`, because after a lost answer it is not known whether it was created.
- **A retried job does not create a second consent.** The GoCardless requisition carries a `reference`: the one you pass, or one derived from the process instance, the job and the activity (`operaton-<instance>-<job>-<activity>-1`; make the task `asyncBefore` so the job exists, otherwise a `reference` is required). Before creating, the connector looks for a live requisition with that reference and institution and returns it with `idempotentReplayed=true`. If more requisitions exist than `max-list-pages` x 100 can show, it fails instead of risking a duplicate. For Tink the `reference` is the external user id and is required (`a-z`, `0-9`, `-`, up to 64 characters): creating a user and a link repeatedly for the same id is harmless.
- Every call is bounded: `request-timeout` per attempt (headers and body), `max-call-duration` for all attempts of one call, `max-operation-duration` for the whole operation including token calls, `max-response-bytes` for an answer. Tokens are cached in memory per connection and never logged; a `401` replaces the token once and repeats the call.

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
          tink-de:
            provider: tink
            client-id: ${TINK_CLIENT_ID}
            client-secret: ${TINK_CLIENT_SECRET}
            market: DE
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

## Development

```bash
cd connectors/open-banking   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

**Tests.** Three rounds, all against WireMock in the response shapes of the providers' public API references, on a real embedded engine (H2) for the connectors and delegates: the happy paths of every operation for both providers (`GoCardlessApiTest`, `TinkApiTest`, `OpenBankingEngineTest`, the starter's `OpenBankingAutoConfigurationTest`), bad input and configuration (`InputValidationTest`, `ConfigurationTest`, `JsonTest`), and provider failures: `429` with and without a usable `Retry-After`, `5xx`, timeouts including a stalled body, oversized answers, a lost answer to a creating request followed by the job retry (`ProviderFailureTest`). The example's `LoanApplicationIT` runs the whole process on PostgreSQL and WireMock in Testcontainers.

**API references** the response shapes come from:

- GoCardless Bank Account Data: https://developer.gocardless.com/bank-account-data/ and the OpenAPI document https://bankaccountdata.gocardless.com/api/v2/swagger.json (token, institutions, agreements, requisitions, accounts, balances, details, transactions).
- Tink: https://docs.tink.com/api (OAuth token and authorization grants, user creation, Tink Link, provider consents, data v2 accounts, balances and transactions).

**Best-guess decisions** (the extension was built without waiting for answers, see the pull request):

- No SDK and no JSON library: the providers' APIs are small, the JDK HTTP client and a small JSON reader (exponent-safe: an absurd exponent fails instead of computing a huge number) keep the artifact free of runtime dependencies. The JSON reader and the HTTP retry rules are the ones of the other HTTP connectors of this repository.
- The consent is always a user task of the process; the connector does not wait for it and does not receive provider callbacks.
- One normalised consent status (`PENDING`, `LINKED`, `REJECTED`, `EXPIRED`, `ERROR`) for both providers, mapped from the GoCardless requisition status codes and the Tink credentials status; an unknown code fails loudly.
- For Tink the consent is the external user id (`consentId` = `reference`): data is read with a user token from an authorization grant for that user, and expiry comes from the provider consent's session expiry. The Tink-side items that are not in the public reference pages this was built from, and so were written from the documented behaviour and should be checked against a Tink account before production use: the provider list path `/api/v1/providers/{market}`, the mapping of credentials statuses, and the `409` answer of user creation meaning "exists".
- A consent link is not stored: it is returned once. Tink's link holds a short-lived authorization code (create it right before the user task).
- Amounts are `BigDecimal` strings; Tink's `unscaledValue` and `scale` are combined without rounding.
- The provider hosts are fixed; the only override is a loopback `test-base-url`, so a secret can never be sent to another host.

**Ported code.** `delegate/LongText.java` is copied from `connectors/stripe` (originally CIB seven `connect/ai-agent`, Apache-2.0); the original header is kept and the origin is recorded in `NOTICE` and `origin.yml`.

**Limitations.** No payment initiation, no consent revocation, no webhooks, no pagination beyond what the transaction cap allows. Only GoCardless and Tink; further aggregators would be further `BankingApi` implementations.

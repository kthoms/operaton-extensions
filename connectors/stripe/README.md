# Stripe connector

Calls the Stripe API from BPMN processes: customers, payment intents, refunds, charges, invoices and checkout sessions, with idempotency keys derived from the process so a job retry never charges twice.

## When to use

Use it when a process has to move money through Stripe: create the customer of an order, open a payment intent, start a hosted checkout session, look up a charge or an invoice, refund a payment. Every write carries an `Idempotency-Key` derived from the job, the activity and the pass, so the repeat of a failed job (an incident retry, a lost answer, a node that took over) reaches Stripe with the same key and Stripe answers from the first result instead of charging again.

Not for everything in Stripe: there are no subscriptions, no payouts, no card capture or cancel, no webhook endpoints. Fields without a named parameter can still be sent in the `parameters` map, but the result mapping is the same for every action. **Inbound Stripe events** (payment succeeded, dispute opened) are not handled here: the [webhook connector](../webhook/README.md) verifies Stripe's signature and starts processes or correlates messages from them. The official `stripe-java` SDK is not used on purpose, see Development.

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here. The artifact has no other runtime dependencies: calls use the JDK HTTP client.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.stripe</groupId>
  <artifactId>stripe-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one account (see Configuration); the application refuses to start without one.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.stripe</groupId>
  <artifactId>stripe-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
StripeAccountConfig shop = new StripeAccountConfig();
shop.setApiKey(System.getenv("STRIPE_API_KEY"));
StripeConnectorPlugin stripe = new StripeConnectorPlugin();
stripe.setAccounts(Map.of("shop", shop));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(stripe);
```

**Shared engine / distribution**: put `stripe-connector-0.2.0.jar` into the engine's `lib/`. The plugin's `accounts` are objects, which the `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `StripeConnectorPlugin` that builds its accounts in the constructor from environment variables, registered in `bpm-platform.xml` by its class name.

```java
public class EnvStripeConnectorPlugin extends StripeConnectorPlugin {
    public EnvStripeConnectorPlugin() {
        this(System::getenv);
    }

    EnvStripeConnectorPlugin(UnaryOperator<String> env) {
        StripeAccountConfig config = new StripeAccountConfig();
        config.setApiKey(env.apply("STRIPE_API_KEY"));
        setAccounts(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvStripeConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

**Stripe side**: create a restricted key (`rk_...`) in the Dashboard with write access to exactly the resources you use (customers, PaymentIntents, refunds, checkout sessions) and read access to charges and invoices. Use `sk_test_...` keys until you go live.

## Usage

| Connector id | Stripe call | Required parameters |
|---|---|---|
| `stripe-customer-create` | `POST /v1/customers` | none |
| `stripe-customer-retrieve` | `GET /v1/customers/{id}` | `customerId` |
| `stripe-payment-intent-create` | `POST /v1/payment_intents` | `amount`, `currency` |
| `stripe-payment-intent-retrieve` | `GET /v1/payment_intents/{id}` | `paymentIntentId` |
| `stripe-refund-create` | `POST /v1/refunds` | exactly one of `paymentIntent`, `charge` |
| `stripe-charge-retrieve` | `GET /v1/charges/{id}` | `chargeId` |
| `stripe-invoice-retrieve` | `GET /v1/invoices/{id}` | `invoiceId` |
| `stripe-checkout-session-create` | `POST /v1/checkout/sessions` | `mode` |

Every action also takes `account`, `bpmnErrorOn`, `idempotencyKey` (writes), `expand` (a list, or a comma separated text, of fields to expand) and `parameters`.

Named parameters (camel case; sent to Stripe in snake case):

| Action | Parameters |
|---|---|
| customer-create | `email`, `name`, `phone`, `description`, `paymentMethod`, `address` (map), `metadata` (map) |
| payment-intent-create | `amount` (smallest currency unit, whole number), `currency` (sent in lower case), `customer`, `description`, `paymentMethod`, `confirm`, `captureMethod`, `receiptEmail`, `automaticPaymentMethods` (boolean, sent as `automatic_payment_methods[enabled]`), `returnUrl`, `offSession`, `metadata` |
| refund-create | `paymentIntent`, `charge`, `amount`, `reason`, `metadata` |
| checkout-session-create | `mode`, `successUrl`, `cancelUrl`, `customer`, `customerEmail`, `clientReferenceId`, `lineItems` (list of maps, or JSON text), `metadata` |

`metadata`, `address`, `lineItems` and `parameters` take a map or list (as `operaton:map` / `operaton:list` in an input parameter, or a Java object from a delegate) or JSON text. They are sent in Stripe's bracket notation (`metadata[order]=4711`). `parameters` is a map of any other field of the Stripe API in its own snake case names (`{"tax_exempt": "none"}`); setting a field both there and by a named parameter fails. Money-routing fields and redirect URLs in `parameters` are refused unless the account's configuration allows them (see Configuration). A `null` inside a map fails (Stripe unsets a field with an empty string). A parameter that is not known fails the connector task, a misspelling is never ignored.

A connector task, with the customer and the payment intent of an order:

```xml
<bpmn:serviceTask id="createPayment" name="Create payment intent" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="amount">${amount}</operaton:inputParameter>
        <operaton:inputParameter name="currency">eur</operaton:inputParameter>
        <operaton:inputParameter name="customer">${customerId}</operaton:inputParameter>
        <operaton:inputParameter name="automaticPaymentMethods">true</operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorOn">CARD_ERROR</operaton:inputParameter>
        <operaton:outputParameter name="paymentIntentId">${id}</operaton:outputParameter>
        <operaton:outputParameter name="paymentStatus">${status}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>stripe-payment-intent-create</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

**Delegates** are the alternative: `operaton:class="io.github.kthoms.operaton.connector.stripe.delegate.RefundCreateDelegate"` (or the bean `${refundCreateDelegate}` with the starter; the beans are `customerCreateDelegate`, `customerRetrieveDelegate`, `paymentIntentCreateDelegate`, `paymentIntentRetrieveDelegate`, `refundCreateDelegate`, `chargeRetrieveDelegate`, `invoiceRetrieveDelegate`, `checkoutSessionCreateDelegate`). They read the same parameters from the task's input parameters and write the results as variables named `<resultPrefix><Name>`, default prefix `stripe` (`stripeId`, `stripeStatus`, ...). Delegate-only parameters: `resultPrefix`; `includeResponseJson` (default `false`) also stores the whole answer as `<prefix>ResponseJson`; `includeClientSecret` (default `false`) stores a payment intent's `client_secret`. A delegate reads its input parameters and no other variable, and an input parameter that the action does not know (a misspelled `ammount`) fails the task, as it does for a connector. The results are process variables, so the instances of a parallel multi-instance delegate task overwrite each other's: give each its own `resultPrefix` (for example `item${loopCounter}`), or use the connector with an output mapping into a local variable.

### Results

Every top-level text, number and boolean field of Stripe's answer, under its camel case name (`id`, `object`, `status`, `amount`, `currency`, `customer`, `clientSecret`, `livemode`, ...), plus:

| Result | Meaning |
|---|---|
| `httpStatus` | the HTTP status, 2xx |
| `requestId` | Stripe's `Request-Id`, to quote to Stripe support |
| `idempotencyKey` | the key that was sent (writes only) |
| `idempotentReplayed` | `true` when Stripe answered from an earlier request with the same key |
| `responseJson` | the answer as received, without any `client_secret`; the delegate stores it only with `includeResponseJson` |

Nested objects (`metadata`, `last_payment_error`, ...) are not results; read them from `responseJson` (for example with Spin) or ask Stripe to expand them. The `client_secret` of a payment intent is a credential for the customer's browser: map it only where you hand it to the front end, and keep history cleanup in mind. It is only available as the result `clientSecret`, never inside `responseJson`; a delegate leaves it out unless `includeClientSecret` is set.

#### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on other databases. A delegate stores a result text longer than `string-variable-limit` (default 2000, 1 to 4000; any other value stops the engine) as an object value in the JSON data format, which reads back as the same string in expressions and delegates (`${piDescription}`); that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with an explanation without it. The connector leaves storing to your output mapping: map a long text with `${S(responseJson)}` or narrow it there.

A write must not fail while storing its result, because the job would run again and repeat the call. A delegate therefore computes before the call the longest text a write's result can hold, because the result copies every top-level text of Stripe's answer: the text parameters it sends and every text inside the `parameters` map (Stripe echoes them; their length is known, a long `metadata` value in `parameters` counts too), 255 characters for the ids and the short texts Stripe makes up (`invoice_prefix`, `receipt_number`, `status`, enum values), 1024 for the URL of a Checkout Session, and, only with `includeClientSecret`, 512 for the `client_secret` of a payment intent or an embedded Checkout Session. **The numbers 255, 1024 and 512 are assumptions**: the API references of the [Customer](https://docs.stripe.com/api/customers/object), [PaymentIntent](https://docs.stripe.com/api/payment_intents/object), [Refund](https://docs.stripe.com/api/refunds/object) and [Checkout Session](https://docs.stripe.com/api/checkout/sessions/object) objects state no maximum for these texts (their examples have 8 to 60 characters for the ids and short texts; the example URL of a Checkout Session has about 600). With `includeResponseJson` the length of the whole answer is not known. If the bound exceeds `string-variable-limit` and the engine has no JSON serializer, the write is refused before any request: with the default limit, a write that sets no text above 1024 characters needs no Spin unless it sets `includeResponseJson`. Reads are not refused: a read changes nothing, so a failure to store the result is harmless to repeat.

**After Stripe confirmed a write (`ERR-9`).** The bound for Stripe's own texts is an assumption, so Stripe can answer a text longer than it, in a field the request did not set. If the engine has no JSON serializer, the job does not fail (a retry would repeat the call): the delegate logs a `WARN` with the operation, the Stripe object type and id (cut to 200 characters; never the value) and leaves that one variable `<prefix><Name>` unset; the other result variables are still set. Any result variable of a write can therefore be unset after a confirmed call on an engine without Spin: check for it with `${execution.hasVariable('stripeDescription')}`, or add Spin. A read still fails loudly.

### Errors, retries and idempotency

- **Idempotency.** A write sends `Idempotency-Key: operaton-<process instance>-<job>-<activity>-<pass>` (a SHA-256 of that text when it would exceed Stripe's 255 characters). The job is the one the call runs in, and the pass counts the calls of the activity within one run of that job (1 for the first). The repeat of a failed job keeps the job's id and runs the same steps again, so it sends the same keys; this holds for a scope task (input/output mapping, a boundary event) and for the items of a multi-instance activity too, whose executions the engine creates anew on every attempt. A new pass through a task, a loop back to it or the next item of a multi-instance activity, runs in a new job or is a further call in the same job, so it gets a new key and never Stripe's answer to an earlier pass. **A write must run in a job: mark the task `asyncBefore`.** Without an asynchronous continuation a failure rolls back to the previous wait state, and the repeat could not be told apart from a new pass, so no key is derived and the write fails before anything is sent, unless it sets `idempotencyKey` itself (as must a call without a process context, made from your own Java code). An explicit key is sent as it is, on every pass: in a loop it must name the pass, for example `order-${orderId}-line-${loopCounter}`.
- **What a key does not cover.** Stripe stores the first result of a key, failures included once it started on the request (a declined card, a 500), and answers every repeat with it: an incident retry of a declined payment replays the decline. If the same key arrives with different parameters (a variable corrected before the retry) Stripe answers 400 `idempotency_error`, which fails the task and is never a BPMN error. To send the request anew, start the task again with a new job (Cockpit's restart or instance modification), which derives new keys; that also means such a restart of a write that went through is carried out again. Stripe keeps keys for at least 24 hours, after which a repeat is a new request. Keys are unique within one engine's database: two engines (or a staging copy of the database) on the same Stripe account with the default numeric ids can produce the same key, so give each engine its own Stripe account or a UUID id generator (the Spring Boot starter's default).
- **Retries inside one call.** HTTP 429, 409, 500, 502, 503, 504 and I/O failures are retried up to `max-retries` times, with `Retry-After` when Stripe sends it, else `retry-delay` doubled per retry; a wait above `max-retry-wait` ends the retries. `Stripe-Should-Retry` overrides the status. Retrying is safe because a read repeats and a write carries its key. Redirects are never followed.
- **Failures.** Every failure that is not selected for a BPMN error throws a `StripeException` (`StripeApiException` when Stripe answered), the job fails, retries and creates an incident. The message names the operation, the account, the HTTP status, Stripe's `type`, `code`, `decline_code` and `param`, the `Request-Id` and the idempotency key; Stripe's free-text message is left out because it can echo customer data. A failure after Stripe answered a write (an answer above `max-response-bytes`) comes after the write took effect: the retry gets the same answer and fails the same way, so raise the limit before retrying; nothing is carried out twice. A delegate's input parameter or `parameters` entry that overlaps a named parameter (`metadata` and `metadata[order]`) fails before anything is sent, and so does an `idempotencyKey` on a read.
- **BPMN errors.** `bpmnErrorOn` takes a comma separated list; a failure of a listed kind is thrown as a BPMN error with the code `STRIPE_<KIND>` and the message above (`operaton:errorMessageVariable`):

| Kind | Selects | Error code |
|---|---|---|
| `CARD_ERROR` | Stripe type `card_error` (declined card, HTTP 402) | `STRIPE_CARD_ERROR` |
| `INVALID_REQUEST` | HTTP 400 with type `invalid_request_error` | `STRIPE_INVALID_REQUEST` |
| `NOT_FOUND` | HTTP 404 | `STRIPE_NOT_FOUND` |

Authentication (401), permission (403), conflict (409: a request with the same key is still being processed, which can still move the money, so the process must not take an error path), rate limit (429), idempotency misuse and server errors (5xx) are never BPMN errors: they are incidents.

Inbound events are the webhook connector's job: correlate a message such as `payment-succeeded` from Stripe's `payment_intent.succeeded` event with it, as the example does by hand through the REST API.

## Configuration

Properties of the Spring Boot starter under `operaton.extensions.connector.stripe`; on a plain engine the same names are setters of `StripeConnectorPlugin` and `StripeAccountConfig`.

| Property | Default | Meaning |
|---|---|---|
| `default-account` | none | Account used when a call names none; optional when exactly one account is configured |
| `string-variable-limit` | `2000` | Longest text a delegate stores as a string variable, 1 to 4000 (2000 is the text column on Oracle, 4000 fits the other databases); a longer text is stored as a JSON object value (Spin JSON needed), see "Long texts" |
| `accounts.<name>.api-key` | none, required | Secret (`sk_...`) or restricted (`rk_...`) key; a publishable key is refused; never logged |
| `accounts.<name>.base-url` | `https://api.stripe.com` | API endpoint; plain `http` only for a loopback host (stripe-mock) |
| `accounts.<name>.api-version` | none | `Stripe-Version` to send, such as `2025-06-30.basil`; unset means the account's default version |
| `accounts.<name>.stripe-account` | none | Connected account `acct_...` to act for (Stripe Connect) |
| `accounts.<name>.connect-timeout` | `PT5S` | Time to open a connection |
| `accounts.<name>.request-timeout` | `PT30S` | Time for one attempt, request to the last byte of the body |
| `accounts.<name>.max-retries` | `2` | Retries after a throttled, conflicting, failed or interrupted attempt, 0 to 10 |
| `accounts.<name>.retry-delay` | `PT0.5S` | First wait before a retry, doubled each time |
| `accounts.<name>.max-retry-wait` | `PT5S` | Longest single wait; a longer one ends the retries |
| `accounts.<name>.max-call-duration` | `PT2M` | The longest one call may take across all attempts, including the waits between them: no retry starts when it could not finish inside it (the wait plus one `request-timeout` must still fit). At least `request-timeout`, otherwise the engine refuses to start; at most `PT1H`. The default is above the worst case of the default retry settings (100 s), so it does not shorten a call that ran before this setting existed. |
| `accounts.<name>.max-response-bytes` | `1048576` | Largest answer body read, at most 64 MiB |
| `accounts.<name>.allowed-routing-parameters` | none | Money-routing fields that `parameters` may set on this account: any of `destination`, `transfer_data`, `on_behalf_of`, `application_fee_amount`, `application_fee_percent`, `transfer_group`, `refund_application_fee`, `reverse_transfer`, `issuer` (the connected account that issues a Checkout invoice), `liability` (the account `automatic_tax` reports for); another name stops the engine at startup. Unlisted ones are refused at any nesting level and in any letter case |
| `accounts.<name>.allowed-redirect-urls` | none | https URL prefixes that `successUrl`, `cancelUrl`, `returnUrl` and a `success_url`, `cancel_url`, `return_url` or `refresh_url` in `parameters` must lie under; with none, every redirect URL is refused |
| `enabled` | `true` | Switches the auto-configuration off |

**Money routing and redirect URLs.** A process variable must never choose where money goes or where a customer's browser is sent, because whoever can start a process or set a variable (a start form, the REST API) would choose it. The two allow-lists therefore come from the configuration only:

- A field of `parameters` that sends money to another account, takes a fee for one or moves money back from one is refused before any request unless `allowed-routing-parameters` lists it. The fields are those of the endpoints this connector calls: `application_fee_amount`, `on_behalf_of`, `transfer_data` and `transfer_group` on [PaymentIntent create](https://docs.stripe.com/api/payment_intents/create) and under `payment_intent_data` of [Checkout Session create](https://docs.stripe.com/api/checkout/sessions/create); `application_fee_percent`, `on_behalf_of` and `transfer_data` under its `subscription_data`; `refund_application_fee` and `reverse_transfer` on [Refund create](https://docs.stripe.com/api/refunds/create); and the legacy `destination`. A listed field allows the parts inside it (`transfer_data` allows `transfer_data[destination]`). Listing only `destination` does not allow `transfer_data[destination]`. Keys inside `metadata` are your own names and are not checked. Named object parameters (`lineItems`, `address`) are checked the same way, `metadata` excepted.
- **Listing a field hands its value to the model.** The list names fields, not values: once `transfer_data` is listed, whatever sets `parameters` (a constant, a process variable) chooses the destination account and the amount. List a field only when every process that can reach the account may set it.
- **A routing account is reachable only as the default account.** The `account` parameter can be a process variable, so a variable could otherwise pick the permissive account. An account with a non-empty `allowed-routing-parameters` therefore refuses a call that names it, even with a constant; leave `account` out and make it the `default-account`. With more than one account, a routing account that is not the default stops the engine at startup. The accounts without routing fields stay selectable by name.
- A redirect URL must be `https`, without user info, with a plain ASCII host name (no percent-encoding, no IDN, no IP literal), and lie under one listed prefix. The host and port must be equal, and the path must equal the prefix's path or continue below it after a `/`: `https://shop.example.com/checkout` allows `/checkout` and `/checkout/done`, not `/checkout-evil` and not `shop.example.com.evil.example`. The query and fragment are not compared, so Stripe's `{CHECKOUT_SESSION_ID}` can stand in the query. A path with `.` or `..` segments, a `;` (matrix parameter, `..;`), or an encoded dot, slash, backslash or semicolon, is refused. Nothing is matched by substring or pattern.
- A refusal fails the task with a `StripeException` that names the action, the field and the account, never the value. The job then retries and ends in an incident; fix the model or the configuration.

```yaml
operaton.extensions.connector.stripe:
  default-account: platform
  accounts:
    shop:
      api-key: ${STRIPE_API_KEY}
      allowed-redirect-urls:
        - https://shop.example.com/checkout
    platform:   # the default account: tasks that leave out `account` use it
      api-key: ${STRIPE_PLATFORM_KEY}
      allowed-routing-parameters: [transfer_data, application_fee_amount]
      allowed-redirect-urls: [https://shop.example.com/checkout]
```

**Breaking after 0.2.0 (the connector is incubating):** up to 0.2.0, `parameters` passed money-routing fields through and every redirect URL was sent as it was. Now an account without `allowed-redirect-urls` refuses every `successUrl`, `cancelUrl` and `returnUrl`, and an account without `allowed-routing-parameters` refuses every routing field in `parameters`. List them before upgrading. A job that was already failing keeps failing until the configuration lists them. Messages about `api-version`, `stripe-account` and `base-url` no longer repeat the configured value.

Invalid values stop the application at startup. The engine logs a warning when an account's worst-case call time (`request-timeout` times attempts plus the longest waits, at most `max-call-duration`) is longer than the job lock time: another node could then run the job again while the first still waits. The idempotency key makes that repeat harmless for Stripe.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): a webshop's order payment. It creates the customer and the payment intent, waits for the payment, and refunds on request; a request Stripe rejects ends as a rejected order. It runs against stripe-mock.

## Development

Ported code: `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the notion connector), see `NOTICE` and `origin.yml`.

```bash
cd connectors/stripe   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl stripe-connector -am verify -Doperaton.version=2.0.0   # another Operaton version
```

The tests need Docker: stripe-mock (`stripe/stripe-mock`, Stripe's server generated from its OpenAPI spec) checks that every action sends parameters the real API accepts, WireMock plays declines, throttling, server errors, stalled answers and idempotent replays, and the engine tests run real BPMN on an embedded H2 engine.

Design decisions (best guesses, recorded for review):

- **JDK `HttpClient` instead of `stripe-java`.** The SDK (MIT) sets its API base through the static `Stripe.overrideApiBase`, which is global state shared by every engine and account in the JVM and cannot be pointed at a stub per account; the connector needs several accounts, per-account timeouts and a bounded body read. The REST API is form-encoded and small, so the connector has no runtime dependency besides Operaton.
- **Idempotency key from the job, the activity and the pass,** not from execution or activity instance ids: those are new on every attempt of a job for scope tasks and multi-instance items, and the same execution passes a looped task several times. A write outside a job has no derived key and fails unless it names one (documented above).
- **Retry inside the call for every request,** including writes, because every write carries a key.
- **Free text of Stripe errors is never put into messages** (incident messages are stored and shown in Cockpit); codes and ids are.
- **`responseJson` is not stored by delegates unless asked, and never carries `client_secret`**; the secret is a result of its own that has to be mapped or asked for; a text over the `string-variable-limit` is stored as a JSON object value that reads back as the same string (never cut), and a write whose result may need that is refused before the call when the engine has no Spin.
- **A write answer above `max-response-bytes` fails the job after Stripe confirmed the write (the `ERR-9` exception does not cover it).** A confirmation that cannot be read at all cannot fill any result variable, so there is nothing to leave unset and carry on with; the justification is the idempotency key: the job retry sends the same `Idempotency-Key`, Stripe answers with the stored first result and nothing is carried out twice, and the retry fails the same way until `max-response-bytes` is raised (documented in Errors, retries and idempotency). The failure is loud and repeatable instead of a step that continues without the ids of what it created.
- **Not covered, by decision:** subscriptions, capture and cancel of payment intents, payouts, the Stripe `payment_method_types` parameter (stripe-mock's current spec of the API no longer lists it; send it through `parameters` if your API version still accepts it).
- The only code ported from another project is `delegate/LongText.java` (see above); the HTTP body-cap and deadline handling is copied from this repository's `msgraph` connector (the extensions are self-contained).

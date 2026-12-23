# Stripe Billing connector

Calls the Stripe API from BPMN processes: subscriptions (create, update, cancel), payment intent capture and cancel, and payouts, with idempotency keys derived from the job, so a job retry repeats a write with the same key.

## When to use

Use it when a process manages recurring billing or finishes a payment that was only authorized: a subscription process creates a subscription after a trial, changes its seats on a plan change and cancels it on churn (now, or at the end of the paid period); an order process captures an authorized payment intent on shipment, in full or in part, or releases the authorization when the order cannot be delivered; a finance process pays out the Stripe balance. Every POST carries an `Idempotency-Key` derived from the job, the root process instance, the path to the activity and the pass, so the repeat of a failed job (an incident retry, a lost answer, a node that took over) reaches Stripe with the same key and Stripe answers from the first result instead of executing the write again (the limits are listed under "Errors, retries and idempotency").

This extension covers what the [Stripe connector](../stripe/README.md) leaves out by decision (its README, Development: "Not covered, by decision: subscriptions, capture and cancel of payment intents, payouts"). One-off payments, refunds, customers, charges, invoices and checkout sessions stay in that connector; the two are separate extensions with no dependency on each other and can run in one engine (their connector ids, beans and property prefixes differ). **Inbound Stripe events** (`invoice.paid`, `customer.subscription.deleted`, `payment_intent.succeeded`, `payout.paid`) are out of scope: the [webhook connector](../webhook/README.md) verifies Stripe's signature and starts processes or correlates messages from them. The official `stripe-java` SDK is not used on purpose, see Development.

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here. The artifact has no other runtime dependencies: calls use the JDK HTTP client.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.stripe-billing</groupId>
  <artifactId>stripe-billing-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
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
  <groupId>io.github.kthoms.operaton.connector.stripe-billing</groupId>
  <artifactId>stripe-billing-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

```java
StripeAccountConfig shop = new StripeAccountConfig();
shop.setApiKey(System.getenv("STRIPE_API_KEY"));
StripeBillingPlugin stripe = new StripeBillingPlugin();
stripe.setAccounts(Map.of("shop", shop));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(stripe);
```

**Shared engine / distribution**: put `stripe-billing-connector-VERSION.jar` into the engine's `lib/`. The plugin's `accounts` are objects, which the `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `StripeBillingPlugin` that builds its accounts in the constructor from environment variables, registered in `bpm-platform.xml` by its class name.

```java
public class EnvStripeBillingPlugin extends StripeBillingPlugin {
    public EnvStripeBillingPlugin() {
        this(System::getenv);
    }

    EnvStripeBillingPlugin(UnaryOperator<String> env) {
        StripeAccountConfig config = new StripeAccountConfig();
        config.setApiKey(env.apply("STRIPE_API_KEY"));
        setAccounts(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvStripeBillingPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

**Stripe side**: create a restricted key (`rk_...`) in the Dashboard with write access to exactly the resources you use (Subscriptions, PaymentIntents, Payouts) and read access where you only retrieve. Use `sk_test_...` keys until you go live. Payouts are off on every account until `payouts-enabled` is set (see "Money movement"). The secret key comes from configuration only, never from a process variable or a BPMN parameter, and is never logged or put into an exception message.

## Usage

| Connector id | Stripe call | Required parameters |
|---|---|---|
| `stripe-billing-subscription-create` | `POST /v1/subscriptions` | `customer`, `items` |
| `stripe-billing-subscription-update` | `POST /v1/subscriptions/{id}` | `subscriptionId` and at least one change |
| `stripe-billing-subscription-cancel` | `DELETE /v1/subscriptions/{id}` (cancel now) | `subscriptionId` |
| `stripe-billing-subscription-cancel-at-period-end` | `POST /v1/subscriptions/{id}` with `cancel_at_period_end=true` | `subscriptionId` |
| `stripe-billing-subscription-retrieve` | `GET /v1/subscriptions/{id}` | `subscriptionId` |
| `stripe-billing-payment-intent-capture` | `POST /v1/payment_intents/{id}/capture` | `paymentIntentId` |
| `stripe-billing-payment-intent-cancel` | `POST /v1/payment_intents/{id}/cancel` | `paymentIntentId` |
| `stripe-billing-payout-create` | `POST /v1/payouts` | `amount`, `currency` |
| `stripe-billing-payout-retrieve` | `GET /v1/payouts/{id}` | `payoutId` |

Every action also takes `account`, `bpmnErrorOn`, `idempotencyKey` (POST only), `expand` (a list, or a comma separated text, of fields to expand) and `parameters`. The connector ids start with `stripe-billing-`, so both extensions can be installed in one engine.

Named parameters (camel case; sent to Stripe in snake case):

| Action | Parameters |
|---|---|
| subscription-create | `customer`, `items` (list of maps such as `{"price": "price_123", "quantity": 2}`, or JSON text), `trialPeriodDays` (whole number), `trialEnd` (`now` or a Unix timestamp), `defaultPaymentMethod`, `collectionMethod` (`charge_automatically`, `send_invoice`), `daysUntilDue`, `paymentBehavior` (`allow_incomplete`, `default_incomplete`, `error_if_incomplete`, `pending_if_incomplete`), `prorationBehavior` (`create_prorations`, `none`, `always_invoice`), `cancelAtPeriodEnd` (boolean), `description`, `metadata` |
| subscription-update | `items` (maps with the item's `id` and `quantity`, or `price`, or `deleted`), `prorationBehavior`, `paymentBehavior`, `defaultPaymentMethod`, `cancelAtPeriodEnd` (`false` resumes a subscription that was set to end), `trialEnd`, `description`, `metadata` |
| subscription-cancel | `invoiceNow` (boolean), `prorate` (boolean), `cancellationDetails` (map with `comment`, `feedback`) |
| subscription-cancel-at-period-end | `cancellationDetails` |
| payment-intent-capture | `amountToCapture` (smallest currency unit, whole number above zero, at most the authorized amount; empty captures all), `finalCapture` (boolean; `false` keeps the rest authorized for a later partial capture), `statementDescriptor`, `metadata` |
| payment-intent-cancel | `cancellationReason` (`duplicate`, `fraudulent`, `requested_by_customer`, `abandoned`) |
| payout-create | `amount` (smallest currency unit, whole number above zero), `currency` (three letters, sent in lower case), `description`, `method` (`standard`, `instant`), `sourceType` (`card`, `bank_account`, `fpx`), `statementDescriptor`, `metadata` |

Money is always a whole number in the currency's smallest unit (cents): a number with a fraction (`19.99`) is refused, never rounded, an amount of zero or less is refused, and a currency that is not three letters is refused, all before a request is sent. An enum parameter with a value Stripe does not know is refused the same way. `metadata`, `items`, `cancellationDetails` and `parameters` take a map or list (as `operaton:map` / `operaton:list` in an input parameter, or a Java object from a delegate) or JSON text and are sent in Stripe's bracket notation (`items[0][price]=price_123`). `parameters` is a map of any other field of the Stripe API in its own snake case names (`{"billing_cycle_anchor": 1767225600}`). A field that has a named parameter (`amount`, `amount_to_capture`, `currency`, `metadata`, `description`, every row above) is refused in `parameters`, set or not, so it always goes through the named parameter's check: `{"amount_to_capture": "-5"}` fails before a request instead of reaching Stripe. Money-routing fields are refused in `parameters` unless the account allows them, see "Money movement". A `null` inside a map fails. A parameter that is not known fails the connector task, a misspelling is never ignored. A subscription update that sets nothing (every parameter absent, blank, or an empty map or list, `parameters` included) fails ("nothing to change") instead of sending an empty request.

A connector task that creates a subscription with a trial:

```xml
<bpmn:serviceTask id="createSubscription" name="Create subscription" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="customer">${customerId}</operaton:inputParameter>
        <operaton:inputParameter name="items">
          <operaton:list>
            <operaton:map>
              <operaton:entry key="price">${priceId}</operaton:entry>
              <operaton:entry key="quantity">${quantity}</operaton:entry>
            </operaton:map>
          </operaton:list>
        </operaton:inputParameter>
        <operaton:inputParameter name="trialPeriodDays">14</operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorOn">INVALID_REQUEST</operaton:inputParameter>
        <operaton:outputParameter name="subscriptionId">${id}</operaton:outputParameter>
        <operaton:outputParameter name="subscriptionStatus">${status}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>stripe-billing-subscription-create</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

**Delegates** are the alternative: `operaton:class="io.github.kthoms.operaton.connector.stripebilling.delegate.PayoutCreateDelegate"` (or the bean `${payoutCreateDelegate}` with the starter; the beans are `subscriptionCreateDelegate`, `subscriptionUpdateDelegate`, `subscriptionCancelDelegate`, `subscriptionCancelAtPeriodEndDelegate`, `subscriptionRetrieveDelegate`, `paymentIntentCaptureDelegate`, `paymentIntentCancelDelegate`, `payoutCreateDelegate`, `payoutRetrieveDelegate`). They read the same parameters from the task's input parameters and write the results as variables named `<resultPrefix><Name>`, default prefix `stripe` (`stripeId`, `stripeStatus`, ...). Delegate-only parameters: `resultPrefix`; `includeResponseJson` (default `false`) also stores the whole answer as `<prefix>ResponseJson`; `includeClientSecret` (default `false`) stores a payment intent's `client_secret` (capture and cancel answer with the payment intent). A delegate reads its input parameters and no other variable, and an input parameter that the action does not know (a misspelled `ammount`) fails the task, as it does for a connector. The results are process variables, so the instances of a parallel multi-instance delegate task overwrite each other's: give each its own `resultPrefix` (for example `item${loopCounter}`), or use the connector with an output mapping into a local variable.

### Results

Every top-level text, number and boolean field of Stripe's answer, under its camel case name (`id`, `object`, `status`, `currency`, `cancelAtPeriodEnd`, `amount`, `arrivalDate`, ...), plus:

| Result | Meaning |
|---|---|
| `httpStatus` | the HTTP status, 2xx |
| `requestId` | Stripe's `Request-Id`, to quote to Stripe support |
| `idempotencyKey` | the key that was sent (POST only) |
| `idempotentReplayed` | `true` when Stripe answered from an earlier request with the same key |
| `responseJson` | the answer as received, without any `client_secret`; the delegate stores it only with `includeResponseJson` |

Nested objects (a subscription's `items`, `latest_invoice`, `metadata`) are not results; read them from `responseJson` (for example with Spin, or with a bean in an output mapping as the example does for the id of the first subscription item, which Stripe needs to change an item's quantity) or ask Stripe to expand them. A subscription's `status` tells whether the first payment worked: with `paymentBehavior` `allow_incomplete` or `default_incomplete` a subscription can be `incomplete` and the process has to handle that, Stripe does not answer with an error.

#### Long texts and the string-variable-limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on other databases. A delegate stores a result text longer than `string-variable-limit` (default 2000, 1 to 4000; any other value stops the engine) as an object value in the JSON data format, which reads back as the same string in expressions and delegates (`${piDescription}`); that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with an explanation without it. The connector leaves storing to your output mapping: map a long text with `${S(responseJson)}` or narrow it there.

A write must not fail while storing its result, because the job would run again and repeat the call. A delegate therefore computes before the call the longest text a write's result can hold, because the result copies every top-level text of Stripe's answer: the text parameters it sends and every text inside the `parameters` map (Stripe echoes them; their length is known, a long `metadata` value in `parameters` counts too), 255 characters for the ids and the short texts Stripe makes up (`status`, `cancellation_reason`, enum values), and, only with `includeClientSecret`, 512 for the `client_secret` of a payment intent. **The numbers 255 and 512 are assumptions**: the API references of the [Subscription](https://docs.stripe.com/api/subscriptions/object), [PaymentIntent](https://docs.stripe.com/api/payment_intents/object) and [Payout](https://docs.stripe.com/api/payouts/object) objects state no maximum for these texts (their examples have 8 to 60 characters for the ids and short texts). With `includeResponseJson` the length of the whole answer is not known. If the bound exceeds `string-variable-limit` and the engine has no JSON serializer, the write is refused before any request: with the default limit, a write that sets no text above 1024 characters needs no Spin unless it sets `includeResponseJson`. Reads are not refused: a read changes nothing, so a failure to store the result is harmless to repeat.

**After Stripe confirmed a write (`ERR-9`).** The bound for Stripe's own texts is an assumption, so Stripe can answer a text longer than it, in a field the request did not set. If the engine has no JSON serializer, the job does not fail (a retry would repeat the call): the delegate logs a `WARN` with the operation, the Stripe object type and id (cut to 200 characters; never the value) and leaves that one variable `<prefix><Name>` unset; the other result variables are still set. Any result variable of a write can therefore be unset after a confirmed call on an engine without Spin: check for it with `${execution.hasVariable('stripeDescription')}`, or add Spin. A read still fails loudly.

### Errors, retries and idempotency

- **Idempotency.** A write sends `Idempotency-Key: operaton-<anchor>-<job>-<path>-<n>` (`operaton-sha256-<hex>`, a SHA-256 of that text, when it would exceed Stripe's 255 characters or holds a character outside printable ASCII, which BPMN ids may and an HTTP header may not). `job` is the job the call runs in. `anchor` is the root process instance of the calling instance, or `+<process definition key>` when the job itself created that instance (a timer start event, a process started by a delegate). `path` is the way from the root process to the call: for each process level the definition key with `#<loop counter>` for every multi-instance execution on the way, the call activity between two levels, and the calling activity last; when the call is in the job's own process instance and in no multi-instance execution, the path is just the activity id. `n` counts the calls of that anchor and path within one run of the job (1 for the first). The repeat of a failed job keeps the job's id and runs the same steps again, so it sends the same keys. This holds for a scope task (input/output mapping, a boundary event), for the items of a multi-instance activity and for the children of a call activity, whose executions and instances the engine creates anew on every attempt, and for the instances a signal or message throw continues, each of which keeps the key it had when other instances start or leave waiting between two runs. A new pass through a task (a loop back to it) runs in a new job or is a further call in the same job, so it gets a new key and never Stripe's answer to an earlier pass. In the plain case the key is `operaton-<process instance>-<job>-<activity>-<n>`, the same form as in `connectors/stripe`. **A POST must run in a job: mark the task `asyncBefore`.** Without an asynchronous continuation a failure rolls back to the previous wait state, and the repeat could not be told apart from a new pass, so no key is derived and the write fails before anything is sent, unless it sets `idempotencyKey` itself (as must a call without a process context, made from your own Java code). An explicit key is sent as it is, on every pass: in a loop it must name the pass, for example `order-${orderId}-line-${loopCounter}`.
- **Limits of the derived key.** It names a position, not the data. (1) A multi-instance collection that evaluates differently on the retry (the variable changed between the runs, an expression reading external state) reuses key *i* for another element; Stripe then answers 400 `idempotency_error` for different parameters. (2) A model change between the runs (a redeploy that renames activities under a call activity bound to the latest version, a process instance migration) produces new keys, so a write that went through is carried out again. (3) Several tokens of one instance with the same path that one signal or message continues are told apart by `n`, which follows the order in which the engine delivers to them; that order holds while the set of waiting subscriptions does not change between the runs. (4) A delegate whose number of Stripe calls depends on time, randomness or external reads shifts `n`. (5) A retry under a new job id (Cockpit's restart, an instance modification, a new timer cycle) is new work and gets new keys. (6) Job and process instance ids are unique per database only: engines with the numeric default id generator (`DbIdGenerator`, the default of the plain engine) that share one Stripe account can derive the same key after a restore from backup or in a second database; use the UUID id generator (`operaton.bpm.id-generator=strong`, the default of the Spring Boot starter) or one Stripe account per engine.

  **Mitigation for all of these:** set `idempotencyKey` yourself from business data, for example `order-${orderId}-line-${loopCounter}`; the key then names the work, not its position, and survives every limit above.
- **Cancel now is a DELETE and carries no key.** Stripe ignores `Idempotency-Key` on GET and DELETE, so none is sent and none is derived (the call needs no job). A repeat of a cancel now (a retry inside the call after an I/O failure, 5xx, 429 or 409, or a job retry after a lost answer) is made safe by a read: when the DELETE is answered 404 or 400, the connector reads the subscription, and if its status is `canceled` the call succeeds with that subscription and logs an `INFO` that it was already cancelled (`idempotentReplayed` stays `false`: Stripe did not replay anything). Otherwise the original error stands and `bpmnErrorOn` (`NOT_FOUND`, `INVALID_REQUEST`) applies as before, so a subscription that never existed still fails or takes the error branch. If the read itself fails (a 404 included), the error of the DELETE stands and `bpmnErrorOn` applies to it; a failure of the read other than 404 is added to it as a suppressed exception, so it shows in the logs and the incident. **Cancel now sends its parameters in the URL query** (`invoice_now`, `prorate`, `cancellation_details[comment]`): a URL can end up in proxy and access logs, so put no personal data into `cancellationDetails`; use cancel at period end (a POST, the parameters in the body) when a comment must carry such data.
- **What a key does not cover.** Stripe stores the first result of a key, failures included once it started on the request (a declined card, a 500), and answers every repeat with it: an incident retry of a declined payment replays the decline. If the same key arrives with different parameters (a variable corrected before the retry) Stripe answers 400 `idempotency_error`, which fails the task and is never a BPMN error. To send the request anew, start the task again with a new job (Cockpit's restart or instance modification), which derives new keys; that also means such a restart of a write that went through is carried out again. Stripe keeps keys for at least 24 hours (<https://docs.stripe.com/api/idempotent_requests>: keys "are eligible to be removed from the system automatically after they're at least 24 hours old"), after which a repeat is a new request; for payouts see "Money movement". Keys are unique within one engine's database only; see the last limit above for engines that share a Stripe account.
- **Retries inside one call.** HTTP 429, 409, 500, 502, 503, 504 and I/O failures are retried up to `max-retries` times, with `Retry-After` when Stripe sends it, else `retry-delay` doubled per retry; a wait above `max-retry-wait` ends the retries. `Stripe-Should-Retry` overrides the status. Retrying is safe because a read repeats, a POST carries its key, and a repeated cancel now (a DELETE) is resolved by reading the subscription, see the bullet "Cancel now is a DELETE" above. Redirects are never followed.
- **Failures.** Every failure that is not selected for a BPMN error throws a `StripeException` (`StripeApiException` when Stripe answered), the job fails, retries and creates an incident. The message names the operation, the account, the HTTP status, Stripe's `type`, `code`, `decline_code` and `param`, the `Request-Id` and the idempotency key; Stripe's free-text message is left out because it can echo customer data. A failure after Stripe answered a write (an answer above `max-response-bytes`) comes after the write took effect: the retry gets the same answer and fails the same way, so raise the limit before retrying; nothing is carried out twice. A `parameters` entry for a field that has a named parameter, or that overlaps one (`metadata` and `metadata[order]`), a money-routing field the account does not allow, a payout on an account without `payouts-enabled` and a payout above `max-payout-amount` fail before anything is sent, and so does an `idempotencyKey` on a read or on a cancel now (a DELETE).
- **BPMN errors.** `bpmnErrorOn` takes a comma separated list; a failure of a listed kind is thrown as a BPMN error with the code `STRIPE_<KIND>` and the message above (`operaton:errorMessageVariable`):

| Kind | Selects | Error code |
|---|---|---|
| `CARD_ERROR` | Stripe type `card_error` (declined card, HTTP 402) | `STRIPE_CARD_ERROR` |
| `INVALID_REQUEST` | HTTP 400 with type `invalid_request_error` | `STRIPE_INVALID_REQUEST` |
| `NOT_FOUND` | HTTP 404 | `STRIPE_NOT_FOUND` |

Authentication (401), permission (403), conflict (409: a request with the same key is still being processed, which can still move the money, so the process must not take an error path), rate limit (429), idempotency misuse and server errors (5xx) are never BPMN errors: they are incidents.

Inbound webhooks are out of scope, see "When to use".

### Money movement

A payout moves money out of the Stripe balance, and a few Stripe fields send money to another account. The connector puts both under the operator's control, in the account configuration, never in process variables (a variable can come from a start form or the REST API):

- **Payouts are off by default.** `stripe-billing-payout-create` on an account without `payouts-enabled: true` fails before any request, with a message naming that setting. `stripe-billing-payout-retrieve` needs no switch.
- **Payout cap.** With `max-payout-amount` set, a payout whose `amount` is above it fails before any request (equal to the cap is sent). The cap is in the smallest currency unit, the unit of `amount`, and applies to every currency alike: set it for the currency with the smallest unit you pay out in, or use one account per currency.
- **Money-routing fields.** `destination`, `transfer_data`, `on_behalf_of`, `application_fee_amount`, `application_fee_percent`, `transfer_group`, `issuer`, `liability` and `payout_method` are refused on every action, unless the account lists them in `allowed-routing-parameters`. They are found at every nesting level (`{"transfer_data": {"destination": "acct_..."}}`, `invoice_settings[issuer]`, `automatic_tax[liability]`, a field inside an `items` entry), in any letter case (`Transfer_Data`), in `parameters` and inside the named structured parameters (`items`) after they are flattened to Stripe's form keys. Keys under `metadata` are free-form names and never count. Allowing a field allows the parts below it (`transfer_data[destination]` with `transfer_data`), not the other way round. The list follows the Stripe API reference of [subscription create](https://docs.stripe.com/api/subscriptions/create) and [update](https://docs.stripe.com/api/subscriptions/update) (`application_fee_percent`, `on_behalf_of`, `transfer_data[destination|amount_percent]`, `invoice_settings[issuer]`, `automatic_tax[liability]`), [payment intent capture](https://docs.stripe.com/api/payment_intents/capture) (`application_fee_amount`, `transfer_data[amount]`) and [payout create](https://docs.stripe.com/api/payouts/create) (`destination`, and `payout_method`, the v2 FinancialAccount the funds are sent to). Payout `destination` is the bank account or card the payout goes to, not another Stripe account, but it decides where the money lands, so it is treated as routing (a best guess: without it Stripe pays out to the account's default external account). Example: to pay out to a chosen bank account or card, allow `destination` on that account and send `parameters: {"destination": "ba_..."}`. Allow only what your processes need, and map these values from configuration or trusted data, not from user input.
- **An account that allows routing is reachable only as the default account.** `account` is a parameter and can be a process variable, so a process that may name an account could name the one that allows routing and send money elsewhere. A call that sets `account` to such an account (also to the default one) is refused; leave `account` out and the call uses the default. With several accounts, an account with a non-empty `allowed-routing-parameters` that is not the `default-account` stops the application at startup. The trade-off: calls that route money run on the default account only, and every other account is for calls that never do; to route on two accounts, run two engines or two deployments. An empty entry in `allowed-routing-parameters` stops startup with a message naming the property.
- **No redirect URLs.** No endpoint of this connector takes a redirect URL (`success_url`, `return_url` and the like belong to Checkout and Connect onboarding, which this connector does not call), so there is no redirect allow-list.
- **A payout incident older than 24 hours.** Stripe keeps an idempotency key for at least 24 hours only (see "What a key does not cover"). When a payout's first answer was lost (a timeout, an I/O failure) and the incident is retried by hand after that, Stripe no longer knows the key and makes a second payout. Before retrying a payout incident older than 24 hours, look for the payout in Stripe (Dashboard, Balance, Payouts, or `GET /v1/payouts` with a `created` filter, <https://docs.stripe.com/api/payouts/list>) by amount, currency, time and `metadata`; if it is there, do not retry: set the result variables by hand or move the token past the task. The incident message names the idempotency key, and a successful call returns it as `idempotencyKey`. Put a business reference into the payout's `metadata` (`{"order": "${orderId}"}`) so that it can be found. The connector gives no stronger guarantee than this.
- The API key's restricted scope (see "Installation", Stripe side) is the outer limit: grant Payouts write only to the key of an account that pays out.

## Configuration

Properties of the Spring Boot starter under `operaton.extensions.connector.stripe-billing`; on a plain engine the same names are setters of `StripeBillingPlugin` and `StripeAccountConfig`.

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
| `accounts.<name>.max-call-duration` | `PT2M` | The longest one connector call may take across all its requests and attempts (a cancel now's `DELETE` and its confirming read share it), including the waits between them: no retry starts when it could not finish inside it (the wait plus one `request-timeout` must still fit). At least `request-timeout`, otherwise the engine refuses to start; at most `PT1H`. The default is above the worst case of the default retry settings (100 s), so it does not shorten a call that ran before this setting existed. |
| `accounts.<name>.max-response-bytes` | `1048576` | Largest answer body read, at most 64 MiB |
| `accounts.<name>.payouts-enabled` | `false` | Whether `stripe-billing-payout-create` may run on this account; without it a payout fails before any request (see "Money movement") |
| `accounts.<name>.max-payout-amount` | none | Largest payout `amount` in the smallest currency unit, any currency; above it a payout fails before any request; greater than zero when set |
| `accounts.<name>.allowed-routing-parameters` | none | Money-routing fields that `parameters` may set on this account, from `destination`, `transfer_data`, `on_behalf_of`, `application_fee_amount`, `application_fee_percent`, `transfer_group`, `issuer`, `liability`, `payout_method` (a list, or comma separated); an account with a non-empty list is reachable only as the `default-account`; any other name or an empty entry stops the application at startup |
| `enabled` | `true` | Switches the auto-configuration off |

Invalid values stop the application at startup. The engine logs a warning when an account's worst-case call time (`request-timeout` times attempts plus the longest waits, twice for a cancel now that confirms with a read, at most `max-call-duration`) is longer than the job lock time: another node could then run the job again while the first still waits. The idempotency key makes that repeat harmless for Stripe.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

On each of them the tests run against stripe-mock `v0.207.0` and WireMock 3.13.2 stubs (see Development).

## Example

[`example/`](example/): a SaaS subscription lifecycle (create with a trial, change the seats with proration, cancel at the period end or now) and an order shipment that captures an authorized payment, or releases it when the order cannot be delivered. It runs against stripe-mock.

![Subscription lifecycle](example/src/main/resources/bpmn/subscription-lifecycle.png)

## Development

**The split with the Stripe connector.** `connectors/stripe` covers one-off payments, refunds and customers (customers, payment intents create and retrieve, refunds, charges, invoices, checkout sessions). Its README (Development) lists what it left out *by decision*: "subscriptions, capture and cancel of payment intents, payouts". `connectors/stripe-billing` is exactly that list, the issue #374 scope. Extensions may not depend on each other (SCOPE-5), so the HTTP client, the account configuration, the error mapping, the job-derived idempotency key and the delegate base class are copies of `connectors/stripe` (each file says "Copied from connectors/stripe" in its header), adapted where billing differs: the `DELETE` method, the `{id}` path template, amount, currency and enum validation, and the `stripe-billing-` connector ids and beans.

Ported code: `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository (this copy is taken from the stripe connector), see `NOTICE` and `origin.yml`.

**Internal types in a public signature.** `StripeClient.call(…, CallBudget)` and `newBudget()` are public, and `CallBudget` is public in the `internal` package (documented "Not API"), because `internal.StripeAction` shares one `max-call-duration` between a cancel now's `DELETE` and its confirming `GET` and Java has no friend access between packages. The API package exports no new type.

```bash
cd connectors/stripe-billing   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl stripe-billing-connector -am verify -Doperaton.version=2.0.0   # another Operaton version
```

The tests need Docker: stripe-mock (`stripe/stripe-mock`, Stripe's server generated from its OpenAPI spec, pinned to `v0.207.0` as in the Stripe connector) checks that every action sends parameters the real API accepts and runs the happy paths, WireMock plays declines, a missing object, throttling, server errors and the retry of a job with the same key (what stripe-mock cannot produce; the WireMock fixtures are written by hand after the error shapes in the Stripe API documentation, <https://docs.stripe.com/api/errors>, and the rate-limit and idempotency pages, not recorded from the live API), and the engine tests run real BPMN on an embedded H2 engine.

### Design notes and best-guess decisions

Best guesses, recorded for review:

- **The idempotency key is derived from the job, with a multi-level path.** `operaton-<anchor>-<job>-<path>-<pass>`: the anchor is the root process instance (or `+<definition key>` when the job created it), the path runs through call activities and multi-instance loop counters down to the activity, and the pass counts calls of that path in one run of the job. `connectors/stripe` derives its key from the job and the activity alone; subscriptions are created in multi-instance loops and under call activities (one subscription per seat group or plan item), where one activity makes several different writes in one job, so the key must tell them apart while staying the same on a retry of the job.
- **Cancel now treats 404 and 400 on an already canceled subscription as success.** A `DELETE` carries no key, so a retried job whose first call went through meets a canceled subscription (Stripe answers 404 or 400); the connector then reads the subscription and, when its status is `canceled`, returns it as the result instead of failing the retry. Any other 404 or 400 stays a failure.
- **The example relies on stripe-mock**, started by its `compose.yaml`; stripe-mock accepts any test key and answers from fixtures, so ids in the start forms need not exist; with Stripe's test mode they must.
- **Same client approach as the Stripe connector** (JDK `HttpClient`, form encoding, bounded body read, retries inside a call with a capped `Retry-After`, `max-call-duration`), not `stripe-java`: its API base is global state that cannot be pointed at a stub per account.
- **Connector ids, delegate beans and the property prefix carry `billing`** (`stripe-billing-subscription-create`, `operaton.extensions.connector.stripe-billing.*`), so that both Stripe extensions can run in one engine without a clash.
- **Cancel now is a DELETE without an idempotency key**: Stripe ignores keys on DELETE (documented above). Cancel at period end is a POST with the key and sets `cancel_at_period_end=true` itself; a subscription is resumed with `subscription-update` and `cancelAtPeriodEnd=false`.
- **Subscription items are a list of maps** as Stripe's form encoding takes them; the connector does not model price objects, so any field of an item (`price_data`, `tax_rates`, `metadata`) works.
- **Money is validated locally** (whole number, above zero, three letter currency; a named field cannot be set through `parameters` to skip the check) so a mistake in a variable fails the task with the parameter's name, before any request; Stripe's own limits (the authorized amount, the available balance) are Stripe's answer, an `invalid_request_error`.
- **Partial capture releases the rest by default**: Stripe cancels the uncaptured remainder unless `finalCapture` is `false`; the connector sends only what is set.
- **Payout `destination` and `source_type`**: only `sourceType` is a named parameter; send `destination` through `parameters`, which the account must allow first (`allowed-routing-parameters: destination`, see "Money movement").
- **Money movement is guarded per account, not per call** (security review): payouts off by default, an optional payout cap, and money-routing fields refused (at every level, any letter case, in `parameters` and in `items`) unless the account allows them, and an account that allows them used only as the default account. A per-call allowance would come from the process, which is exactly the input the guard distrusts.
- **Free text of Stripe errors is never put into messages** (incident messages are stored and shown in Cockpit); codes and ids are.
- **`responseJson` is not stored by delegates unless asked, and never carries `client_secret`**; a text over the `string-variable-limit` is stored as a JSON object value that reads back as the same string (never cut), and a write whose result may need that is refused before the call when the engine has no Spin.

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md). The table lists every one, as found by `grep 'import org.operaton.*impl' src/main`: `internal/CallContext.java` and `internal/CallPasses.java` derive the idempotency key of a write from the job the call runs in; the plugin, the registry, the delegate base class and the connector base classes use the rest. Every Operaton minor this extension declares (2.0, 2.1, 2.2) runs the engine tests that exercise this code (`StripeBillingEngineTest`, `StripeBillingLongTextEngineTest`: a connector and a delegate in a job, the same key on a job retry; `StripeBillingKeyDerivationTest`: multi-instance, loops, call activities, a signal throw and a timer start in one job, distinct keys and the same keys on a retry). Verified on 2.0.0, 2.1.6 and 2.2.2 (`StripeBillingKeyDerivationTest` and the engine tests); CI verifies every declared minor.

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.context.Context` | reads the current `BpmnExecutionContext` and `CommandContext` of the running command | none: a connector's `execute` receives only the `ConnectorRequest`, which carries no execution or job | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.bpm.engine.impl.context.BpmnExecutionContext` | the execution of the activity that makes the call (connectors only; a delegate gets its `DelegateExecution`) | none for a connector: no public access to the executing activity | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity` | `getCurrentActivityId()`, `getProcessInstance()`, `getSuperExecution()`, `getParent()`, `getVariableLocal("loopCounter")`, `getProcessDefinition().getKey()` and `getId()`: the path from the calling execution up to the root process instance and its multi-instance counters | `DelegateExecution#getCurrentActivityId` for a delegate (used there); none for a connector | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.bpm.engine.impl.interceptor.CommandContext` | `getCurrentJob()` (the job id of the key) and the per-run counter that numbers the calls of one anchor and path in one run of the job | `DelegateExecution` exposes no job; the `Job` API has no "current job" | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.bpm.engine.impl.persistence.entity.JobEntity` | the process instance id, the process definition key and the id of the current job, which stays the same on a job retry and so makes the key repeat | `Job` (public) is the same data, but only `CommandContext#getCurrentJob` returns it for the running command | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager` (`CommandContext#getDbEntityManager`) and `org.operaton.bpm.engine.impl.db.entitymanager.cache.DbEntityCache` | `DbEntityCache#isTransient(root process instance)`: tells a root instance that existed before the job from one the job created, whose id is new on every run and so cannot be part of the key | none: the public API cannot tell whether an instance was created in the running command | no (not required: the per-use approval in `docs/conventions/internal-api.md` covers plugins only). Verified on 2.0.0, 2.1.6 and 2.2.2 (`StripeBillingKeyDerivationTest`) |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` and `org.operaton.bpm.engine.impl.context.Context#getProcessEngineConfiguration` | `StripeAccountRegistry.current()` finds the plugin of the running engine; `AbstractStripeDelegate` and `LongText` read the engine's serializers and string variable limit | none: a delegate or connector gets no handle on the engine configuration | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin`, `ProcessEnginePlugin` and `CompositeProcessEnginePlugin` | `StripeBillingPlugin` is the engine plugin; the registry looks through the composite that Spring Boot wraps plugins in | none: the plugin API is the impl API | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobExecutor` | `StripeBillingPlugin.postInit` reads the job lock time to warn when a call can outlast it | none: the lock time is not in the public API | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping` and `InputParameter` (via `ExecutionEntity#getActivity`) | `AbstractStripeDelegate` reads the names of the task's input parameters, so that only they are Stripe parameters | none: `DelegateExecution` does not expose the input mapping | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |
| `org.operaton.connect.impl.AbstractConnector`, `AbstractConnectorRequest`, `AbstractConnectorResponse`, `AbstractRequestInvocation` (Operaton Connect, not the engine) | base classes of the connector, its request and response | none: Connect has no public base types for a connector implementation | n/a (the whitelist rule covers plugins; same use as connectors/stripe) |

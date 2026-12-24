# Payments connector

Creates, reads, captures, cancels and refunds payments at Adyen, Mollie and PayPal from BPMN with one provider-neutral model, and correlates the providers' signed payment notifications to the waiting process instances.

## When to use

Use it when a process has to collect or return money and the payment provider is one of Adyen, Mollie or PayPal: an order process creates a payment, waits at a message event until the customer has paid, checks the payment and ships; a returns process refunds the order. The five operations have the same parameters and results for every provider, so a process model does not change when the connection does:

| Connector id | What it does |
|---|---|
| `payments-create` | Creates a payment with a checkout URL the customer pays at: Adyen payment link, Mollie payment, PayPal order. |
| `payments-status` | Reads the payment and reports a neutral status (`CREATED`, `PENDING`, `AUTHORIZED`, `PAID`, `CANCELED`, `EXPIRED`, `FAILED`, `REFUNDED`, `REFUND_FAILED`; notifications also report `CAPTURE_FAILED`, an Adyen capture that failed while the authorisation stands). For Adyen, `payments-status` reads the payment link: it cannot report the outcome of a capture or a cancel, the notification is the signal. |
| `payments-capture` | Captures an authorized payment (Mollie `captureMode: manual`, PayPal `intent AUTHORIZE`, Adyen payments authorized for manual capture); on PayPal it also captures an approved order that was created for immediate capture. |
| `payments-cancel` | Cancels a payment that is not paid yet (Mollie), voids an open authorization (PayPal) or cancels an authorized payment (Adyen). |
| `payments-refund` | Refunds a captured payment, fully or partly. |

The **notification endpoint** receives the provider's webhook, checks that it is genuine (Adyen: HMAC-SHA256 signature; Mollie: the payment is fetched from the Mollie API with your key, as Mollie documents, because a Mollie notification carries only an id; PayPal: PayPal's `verify-webhook-signature` call) and correlates it as a message to the waiting executions whose process instance holds the variable `paymentReference` with the merchant reference that the notification carries as its value. Which reference that is depends on the provider, see [Which reference a notification carries](#which-reference-a-notification-carries). No process is started.

Not for: stored payment methods and recurring payments, subscriptions and invoices, payouts and settlement reports, disputes, point of sale terminals, 3-D Secure handling inside your own checkout (the customer pays at the provider's checkout page), and providers other than the three. For card payments through Stripe use [`connectors/stripe`](../stripe/README.md).

Semantics to know before using it:

- **The provider's side is not part of the engine transaction.** A payment, capture or refund the provider confirmed stays done if the engine transaction rolls back afterwards. The connector sends an **idempotency key** with every request that changes something (Adyen `Idempotency-Key`, Mollie `Idempotency-Key`, PayPal `PayPal-Request-Id`), so a retried job is answered by the provider with the first result instead of paying twice, see [Idempotency](#idempotency). Model the step that follows with `asyncAfter="true"` on the payment task, as in the example, so that a failure in a later step retries only that step.
- **Results can be missing after a confirmed operation.** When the provider answers 2xx but the answer cannot be read (no JSON object, an answer over `max-response-bytes`, a field of the wrong type), the call completes, a `WARN` with the operation and connection (never the answer) is logged and the results that could not be read are missing: a connector returns them as `null` and a delegate leaves its variable unset. These are, for `payments-create` `paymentId`, `checkoutUrl`, `status` and `expiresAt` (`provider` and `reference` are always set), for `payments-capture` `captureId` and `status`, for `payments-cancel` `status`, for `payments-refund` `refundId` and `status`. Failing the step would make the retry repeat an operation the provider already carried out. A delegate also leaves a result unset, with a `WARN`, when its text is longer than `string-variable-limit` and the engine has no JSON serializer (Spin JSON). Model a check on `paymentId` after `payments-create` if the process cannot go on without it, and look the payment up by its `reference` in the provider's dashboard.
- **Connector results that are too long, and unset results in a connector.** A connector's output mapping (`${checkoutUrl}`) stores a string variable, so a result text longer than `string-variable-limit` cannot be stored by it: after an operation with an effect it is left unset with a `WARN` that names the result, never its value (a read, `payments-status`, fails loudly instead); use the delegate, which stores such a text as a JSON value. An output mapping that reads a result that is missing (unreadable answer, too long) gets `null`: the job completes after the provider confirmed the effect and the process variable is `null` (`EngineTest` runs a create whose 2xx answer is no JSON through a connector with the mappings `${paymentId}` and `${checkoutUrl}`: the process completes, both are `null`). Only the results of the operations with an effect are returned as `null` this way; a mapping of a name that is no result of the operation still fails with the engine's `Unknown property used in expression`. PayPal's capture of an order created with `captureMode=manual` first authorizes: when that answer does not name the authorization, the order is read for it, and when it does not show it either the call fails (no capture was made, so the retry captures it once).
- **A timeout or a 5xx does not mean "not done".** Requests with an idempotency key are retried inside the call (`max-retries`, within `max-call-duration`, with the provider's `Retry-After` up to `max-retry-wait`); the provider recognises the key. A call that still fails ends the step with an exception and an incident after the job retries.
- **A notification is a hint, the provider API is the truth.** Mollie's notification is fetched by id and reports the fetched state; for Adyen and PayPal the notification's own signed content is reported. Check the payment with `payments-status` before shipping, as the example does.
- **Delivery is at least once.** The providers repeat a notification until it is acknowledged. A repeated event is dropped by the duplicate check (the last 10,000 event ids, in memory, lost on restart), and a message catch event consumes only the first message anyway; model a loop back to the catch event for the intermediate states, as the example does.
  - **Replay window.** PayPal: a delivery whose `paypal-transmission-time` is more than 5 minutes from the connector's clock (past or future) is refused with `401` before PayPal is asked, so a recorded delivery can be replayed for at most that window (keep the clocks of the engine nodes in sync). Adyen: the HMAC covers the event's identifiers, amount, event code and success flag but no time, so Adyen offers no replay window to check: a recorded genuine delivery verifies at any later time. What stops a replay is the duplicate check above, which is per node, in memory and lost on restart; after that a replay correlates to a process instance that waits at a message catch event for the same merchant reference, with the state of the replayed event. Mollie: the notification carries only an id and the state is fetched, so a replay reports the current state. Check the payment with `payments-status` before acting on a notification.
  - **`notification-max-per-minute` can be used against you.** The endpoint is public and Mollie's and PayPal's verification counts against the limit before the caller is known to be genuine: an anonymous caller who sends the allowance of a connection each minute (default 120) makes every genuine notification of that connection in that minute be answered `503`. Nothing is lost, the provider delivers again after its back-off, but a notification can come late by minutes. Mitigations: a rate limit and an allow-list of the provider's source addresses in front of the endpoint (reverse proxy or gateway), a higher `notification-max-per-minute` sized for the real traffic, and a timer next to the message catch event that ends the wait; the example's timer (30 minutes) cancels the open payment with `payments-cancel` and, when the provider refuses that because the payment was paid in the meantime, goes through `payments-status` to the shipping path.

## Installation

Plain engine (Java 17, Operaton 2.0 to 2.2); `VERSION` stands for the released version of the extension:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.payments</groupId>
  <artifactId>payments-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

The connectors (`payments-create` and the others) need the Connect plugin (`operaton-engine-plugin-connect`) next to the extension's plugin; the delegates do not. Texts longer than the string-variable-limit are stored as JSON values, which needs Spin JSON (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`) in the engine, see [Configuration](#configuration). Register the plugin in the engine configuration. Every connection has one provider; a process names the connection it uses:

```java
PaymentsConfig mollie = new PaymentsConfig();
mollie.setProvider(PaymentsConfig.Provider.MOLLIE);
mollie.setApiKey(System.getenv("MOLLIE_API_KEY"));
mollie.setNotificationUrl("https://shop.example.com/operaton-payments/notifications/mollie");
mollie.setAllowedReturnUrls(List.of("https://shop.example.com/checkout"));
PaymentsPlugin plugin = new PaymentsPlugin();
plugin.setConnections(Map.of("mollie", mollie));
plugin.setDefaultConnection("mollie");
processEngineConfiguration.getProcessEnginePlugins().add(plugin);
```

Without Spring, serve the notifications from any web layer through the handler the plugin creates once the engine is built; pass the raw request body and the headers unchanged:

```java
PaymentsNotificationHandler handler = plugin.notificationHandler().orElseThrow();
// POST /operaton-payments/notifications/{connection}
PaymentsNotificationHandler.Response response = handler.handle(connection, headers, rawBody);
// answer with response.status() and response.body() (text/plain)
```

Spring Boot: the starter registers the registry, the plugin, the delegate beans `paymentsCreateDelegate`, `paymentsStatusDelegate`, `paymentsCaptureDelegate`, `paymentsCancelDelegate`, `paymentsRefundDelegate` and, in a servlet web application with `notification.enabled=true`, the endpoint `POST <notification.path>/{connection}`.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.payments</groupId>
  <artifactId>payments-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton.extensions.connector.payments:
  default-connection: mollie
  notification.enabled: true
  connections:
    mollie:
      provider: mollie
      api-key: ${MOLLIE_API_KEY}
      notification-url: https://shop.example.com/operaton-payments/notifications/mollie
      allowed-return-urls: [ "https://shop.example.com/checkout" ]
```

The endpoint is off by default because it needs a public URL. Without `notification.enabled` the application never serves a notification. While the process engine is still starting the endpoint answers `503` (the provider retries). The endpoint authenticates every delivery itself and must be reachable without a login: with Spring Security on the class path permit the path and exempt it from CSRF protection, and keep any filter in front of it from reading the body (for example through `getParameter`): Adyen's and PayPal's checks need the raw bytes of the body.

**Shared engine / distribution** (`lib/` folder and `bpm-platform.xml`): put `payments-connector-VERSION.jar` into the engine's `lib/` folder together with the Connect plugin (and Spin JSON, see above) and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe a map of `PaymentsConfig` beans with durations and lists, so register a small subclass of `PaymentsPlugin` whose constructor sets the connections, reading the secrets from the environment:

```java
public class EnvPaymentsPlugin extends PaymentsPlugin {
    public EnvPaymentsPlugin() {
        PaymentsConfig mollie = new PaymentsConfig();
        mollie.setProvider(PaymentsConfig.Provider.MOLLIE);
        mollie.setApiKey(System.getenv("MOLLIE_API_KEY"));
        mollie.setNotificationUrl(System.getenv("PAYMENTS_NOTIFICATION_URL"));
        mollie.setAllowedReturnUrls(List.of(System.getenv("PAYMENTS_RETURN_URL")));
        setConnections(Map.of("mollie", mollie));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvPaymentsPlugin</class>
</plugin>
```

A plugin that was given a ready registry (the Spring Boot starter does that) refuses `setConnections` and `setDefaultConnection` with an `IllegalStateException`: configure either the registry or the setters. `SharedEnginePluginTest` registers such a subclass with no properties on an engine and runs a payment through it. The notification handler is available from the plugin instance (`notificationHandler()`); serve it from a servlet of your application as shown above. Notification URLs must be reachable by the provider, which for a shared engine means from the application that is deployed on it.

## Usage

The connectors take the parameters of the service task's connector input mapping; the delegates take the same parameters from the local variables of the service task (its input parameters) and write the results as process variables. The following model creates a payment, waits for the notification (or half an hour), then reads the payment and lets the error codes of a failed payment leave through a boundary event:

```xml
<message id="Message_payment" name="payments-notification"/>

<serviceTask id="CreatePayment" name="Create payment" operaton:asyncAfter="true">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="connection">mollie</operaton:inputParameter>
        <operaton:inputParameter name="reference">${orderId}</operaton:inputParameter>
        <operaton:inputParameter name="amount">${amount}</operaton:inputParameter>
        <operaton:inputParameter name="currency">EUR</operaton:inputParameter>
        <operaton:inputParameter name="returnUrl">https://shop.example.com/checkout/return</operaton:inputParameter>
        <operaton:outputParameter name="paymentId">${paymentId}</operaton:outputParameter>
        <operaton:outputParameter name="paymentReference">${reference}</operaton:outputParameter>
        <operaton:outputParameter name="checkoutUrl">${checkoutUrl}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>payments-create</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

With the Spring Boot starter the same step is `operaton:delegateExpression="${paymentsCreateDelegate}"`, which writes `paymentId`, `paymentReference`, `paymentCheckoutUrl`, `paymentStatus` and `paymentProvider` itself. A complete model with the wait, the check, the failure path and a refund process is in [`example/`](example/). Waiting for the notification needs the correlation variable on the process instance: with the connector, map the `reference` output to `paymentReference` (the default `correlation-variable`); the delegate sets it.

### Call parameters

| Parameter | Type | Operations | Meaning |
|---|---|---|---|
| `connection` | string | all | The connection name; optional when there is one connection or a `default-connection`. |
| `reference` | string | create (required), refund (required), capture (Adyen), cancel (Adyen) | Create: your merchant reference of the order, 1 to 80 printable ASCII characters (Adyen's limit for a reference); it comes back in notifications and is what the notification correlates by. Refund: a reference of this refund (it makes the refund's idempotency key, so give every distinct refund its own). Capture and cancel: Adyen only (Mollie and PayPal refuse a `reference` on cancel); for Adyen it becomes the `merchantReference` of that capture's or cancel's notification, as with a refund, so leave it out to keep correlating by the order's reference. **For Adyen a `reference` must not contain `:`** (create, capture, cancel and refund refuse it with a parameter error naming `reference`): Adyen signs its notifications with `:` between the fields, so such a notification is ignored unverified. |
| `amount` | decimal string | create, refund, capture | A positive decimal number in plain notation (`49.90`), with at most as many decimals as the ISO 4217 currency has (2 for EUR, 0 for JPY, 3 for BHD); never rounded, an exponent notation beyond `1E+30` or `1E-30` is refused. Adyen counts the minor units by its own table, which differs from ISO 4217 for CLP, ISK, CVE and IDR; the connector converts, see [Design notes](#design-notes-and-best-guess-decisions). PayPal has no decimals for HUF, TWD and JPY (a finer amount is refused). Adyen needs it for capture and refund; Mollie and PayPal capture the full amount when it is left out. |
| `currency` | string (ISO 4217) | create, refund, capture | ISO 4217 code in upper case (`EUR`). |
| `returnUrl` | URL string | create | Where the provider sends the customer back to. Must lie within `allowed-return-urls`. |
| `cancelUrl` | URL string | create | PayPal: where the customer goes when cancelling; defaults to `returnUrl`. Not supported by Adyen and Mollie, which then fail the call. |
| `description` | string | create | Text shown to the customer; defaults to the reference. At most 127 characters (PayPal's limit), no control characters. |
| `captureMode` | `automatic` or `manual` | create | `automatic` (default) or `manual`. Manual authorizes only; capture with `payments-capture`. Mollie and PayPal; Adyen's capture mode is a setting of the merchant account, the parameter is refused for Adyen. |
| `paymentId` | string | status, capture, cancel, refund | The provider's id from the creation. For Adyen the creation's id is the payment link, and the modifications need the PSP reference; a notification reports the PSP reference as `paymentId`. |
| `idempotencyKey` | string | create, capture, cancel, refund | Replaces the derived key, see [Idempotency](#idempotency). 1 to 64 letters, digits, `_`, `.` or `-`. |
| `bpmnErrorOn` | comma- or semicolon-separated string | all | Comma- or semicolon-separated list of the error codes that become BPMN errors, see [Errors](#errors). |
| `resultPrefix` | string | delegates only | Prefix of the result variables, default `payment`. |

Every other parameter name is refused with the list of the valid ones. A text parameter is at most 2048 characters. A delegate refuses a local variable named like a credential or an endpoint (`token`, `apiKey`, `secret`, `password`, `url`, `authorization`, `hmacKey`, `clientId`, `clientSecret`, `webhookId`, `merchantAccount`, `adyenUrlPrefix`, `baseUrl`, `testBaseUrl`, `notificationUrl`, compared without regard to case, `-`, `_`, `.` and spaces): those are configuration, never call input; the message names the variable, never its value.

### Results

| Result | Operations | Meaning |
|---|---|---|
| `provider` | all | `adyen`, `mollie` or `paypal`. |
| `reference` | create, status | The merchant reference. |
| `paymentId` | all | The provider's payment id. |
| `checkoutUrl` | create | The URL to send the customer to. |
| `status` | all | The neutral status. After an Adyen capture, cancel or refund the status is `PENDING`: Adyen only accepts the request and reports the outcome in a notification (`CAPTURE`, `CANCELLATION`, `REFUND`). |
| `providerStatus` | status | The provider's own status text. |
| `amount`, `currency` | status | The payment's amount in plain decimal notation. |
| `expiresAt` | create | When the checkout expires, as the provider reports it. |
| `captureId`, `refundId` | capture, refund | The provider's id of the capture or refund. |

The delegate's variable for a result is `<prefix><Name>`: `paymentStatus`, `paymentCheckoutUrl`, `paymentCaptureId`; the result `paymentId` is `<prefix>Id`, so `paymentId` with the default prefix.

### Errors

A failed call is never a silent success:

| What happened | What the engine sees |
|---|---|
| Invalid parameter, unknown connection, unknown parameter name, return URL outside the allow-list | `PaymentsException` before any call; the job fails and becomes an incident after its retries. |
| The provider refuses the request: HTTP 402 (every operation); HTTP 404 on an operation that addresses an existing payment (status, capture, cancel, refund), never on create; Mollie HTTP 422 on an existing payment (capture, cancel, refund), never on create, where Mollie's 422 is a validation error of the request; PayPal HTTP 422 when PayPal names the issue `INSTRUMENT_DECLINED`, `TRANSACTION_REFUSED` or `PAYER_CANNOT_PAY`, and on a capture, cancel or refund of an existing payment also `REFUND_AMOUNT_EXCEEDED`, `MAX_CAPTURE_AMOUNT_EXCEEDED`, `PREVIOUSLY_CAPTURED`, `AUTHORIZATION_EXPIRED` or `TRANSACTION_DISPUTED` (the issues of PayPal's [Payments v2 OpenAPI document](https://github.com/paypal/paypal-rest-api-specifications), `openapi/payments_payment_v2.json`; any other issue is an incident); Adyen HTTP 422 never (Adyen reports refusals as `resultCode` `Refused` or in notifications) | `PaymentsApiException` with the HTTP status and the provider's error type or code; with `bpmnErrorOn` containing `PAYMENT_REJECTED` a BPMN error with that code. |
| Every HTTP 400, every HTTP 404 on create, every Mollie 422 on create, every Adyen 422, every other PayPal 422 (for example `ORDER_NOT_APPROVED` or `DUPLICATE_INVOICE_ID`), and every HTTP 409 (a conflict: the same idempotency key in use or with other parameters) | `PaymentsApiException`, never a BPMN error: an incident after the job retries, because the request itself is wrong or a person has to look at it. |
| 401 or 403 (wrong key or credentials), network failure, timeout, 5xx after the retries, an unreadable answer to a read | `PaymentsException` / `PaymentsApiException`: an incident after the job retries. Never a BPMN error. |
| `payments-status` finds the payment `FAILED`, `CANCELED` or `EXPIRED` | The result with that `status`; with the matching code in `bpmnErrorOn` a BPMN error `PAYMENT_FAILED`, `PAYMENT_CANCELED` or `PAYMENT_EXPIRED`. |

BPMN error codes: `PAYMENT_FAILED`, `PAYMENT_CANCELED`, `PAYMENT_EXPIRED` (`payments-status` only) and `PAYMENT_REJECTED` (any operation). The error message is the exception message, which never carries the provider's answer, a credential or a customer value, only the operation, the connection, the HTTP status and the provider's short error type.

### Idempotency

Every operation that changes something carries an idempotency key, and every provider call has its own key: the providers scope a key to one request (Mollie answers `400` when a key is used on another endpoint or with other parameters, see [Mollie's idempotency reference](https://docs.mollie.com/reference/api-idempotency); Adyen keeps a key for the whole company account, 7 to 14 days; PayPal's `PayPal-Request-Id` identifies one request). The key is formed like this:

- **Without `idempotencyKey`**: the SHA-256 (64 hexadecimal characters) of the connection name, the operation, the step, and the facts of the call: create: the merchant account (Adyen), the reference, the amount and the currency; capture: the payment id, the reference, the amount and the currency (PayPal, for an order created for immediate capture and for the authorize step: the payment id only); cancel: the payment id and the reference (Adyen; Mollie and PayPal the payment id only); refund: the payment id, the reference, the amount and the currency. The same facts are the same payment (or capture or refund) at the provider.
- **With `idempotencyKey`** (`k`): `k:<operation>`, for example `k:payments-create` or `k:payments-capture`, and for an operation that writes twice, `k:<operation>:<step>`: PayPal's capture of an order created with `captureMode=manual` authorizes (`k:payments-capture:authorize`) and then captures the authorization (`k:payments-capture:capture`). The derived Adyen keys contain the connection's `merchant-account`, so two merchant accounts never share a key. A key longer than 64 characters (Adyen's limit) is replaced by the SHA-256 hex of it. This key does **not** contain the amount or the reference: the same `k` with another amount in the same operation is the same request to the provider (Mollie answers `400` for it, Adyen and PayPal answer with the first result).

Consequences, stated plainly:

- A retried job or a repeated process step with the same reference, amount and currency does not create a second payment: the provider answers with the first one (as long as the provider keeps the key, see the next point).
- **A provider keeps an idempotency key only for a limited time.** The retention windows are not verified by this build (the stubs cannot prove them); read them in the providers' documentation: [Adyen](https://docs.adyen.com/development-resources/api-idempotency/), [Mollie](https://docs.mollie.com/reference/api-idempotency), [PayPal](https://developer.paypal.com/api/rest/reference/idempotency/). After a longer outage than the window, a retried job with the same key is a **new request** at the provider and can pay, capture or refund a second time. Mitigations: set an explicit `idempotencyKey` that you keep for the whole business transaction (it is still limited by the provider's window), and call `payments-status` before repeating a step after a long outage: when the payment is already `PAID` (or the refund shown), do not repeat it. A cancel or a capture of a payment that already is in the target state is refused or a no-op at the provider, a create and a refund are not.
- Two real orders must have different references. A second payment for the same order (after the customer abandoned the first) needs a different `reference` or a different `idempotencyKey`. A changed `returnUrl` or `description` with the same reference, amount and currency is still the same derived key, so the provider answers with the first payment.
- A refund needs its own `reference`; two partial refunds of the same amount to the same payment need different references. Capture and cancel of one payment repeat safely because the same facts give the same key; a capture of another amount of the same payment is another key.
- The key is not derived from the process instance or the job: the engine offers no public API for the job or the execution to a connector, and the key must be the same on every retry. A loop that must pay the same amount twice sets `idempotencyKey` itself.

## Configuration

Everything is configuration of the engine, never a call parameter: keys, endpoints and secrets cannot be changed by a process model.

Properties under `operaton.extensions.connector.payments` (Spring Boot), or the setters of `PaymentsPlugin` / `PaymentsConfig`:

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Spring Boot: switches the auto-configuration off. |
| `default-connection` | string | | The connection used when a call names none; optional when exactly one is configured. |
| `string-variable-limit` | integer | `2000` | Longest text a delegate stores as a string variable, 1 to 4000. A longer text is stored as a JSON object value that reads back as the same string (needs Spin JSON). 2000 is the engine's text column on Oracle; 4000 fits the other databases. |
| `notification.enabled` | boolean | `false` | Spring Boot: serve the notification endpoint in a servlet web application. |
| `notification.path` | string (path) | `/operaton-payments/notifications` | Spring Boot: the path prefix; the connection name is appended. Must start with `/`, must not end with `/` and may contain only letters, digits and `. _ ~ - /`: a wildcard, a placeholder (`${...}`, `{...}`) or a query is refused at start, naming the property. |
| `connections.<name>.provider` | enum | required | `adyen`, `mollie` or `paypal`. |
| `connections.<name>.environment` | enum | `test` | `test` or `live`. Selects the provider's host (below). A Mollie key must start with `test_` for `test` and `live_` for `live`. |
| `connections.<name>.api-key` | string (secret) | | Adyen and Mollie: the API key. Never logged. |
| `connections.<name>.merchant-account` | string | | Adyen: the merchant account. Required. |
| `connections.<name>.adyen-url-prefix` | string | | Adyen, `live` only: your live URL prefix from the Customer Area (`https://<prefix>-checkout-live.adyenpayments.com/checkout/v71`). Required for `live`; refused for `test`, so a test key is never combined with a live prefix. |
| `connections.<name>.hmac-key` | string (hex, secret) | | Adyen: the notification HMAC key, 16 to 128 bytes in hexadecimal. Without it Adyen notifications are refused with `404`. |
| `connections.<name>.client-id`, `client-secret` | string (secret) | | PayPal: the REST app credentials (OAuth 2.0 client credentials; the token is cached and renewed). |
| `connections.<name>.webhook-id` | string | | PayPal: the id of the webhook (for `verify-webhook-signature`). Without it PayPal notifications are refused with `404`. |
| `connections.<name>.notification-url` | URL string | | Mollie: the public URL Mollie calls (`webhookUrl`), for example `https://shop.example.com/operaton-payments/notifications/mollie`. Adyen and PayPal take theirs in their dashboards. Without it a Mollie connection serves no notifications (`404`): Mollie calls nobody. |
| `connections.<name>.allowed-return-urls` | list of URL strings | `[]` | The addresses `returnUrl` and `cancelUrl` may name: `https`, host, optional port and path prefix (`https://shop.example.com/checkout` allows `/checkout` and `/checkout/done`, not `/checkout-other`; no credentials in the address). The list being empty refuses every creation: an open return URL is an open redirect for your customers. |
| `connections.<name>.message-name` | string | `payments-notification` | The message a notification is correlated as. |
| `connections.<name>.correlation-variable` | string | `paymentReference` | The process variable that holds the merchant reference. |
| `connections.<name>.connect-timeout` | duration | `5s` | TCP connect timeout of every call, at most 1 minute. |
| `connections.<name>.request-timeout` | duration | `30s` | Timeout of one HTTP exchange. |
| `connections.<name>.max-retries` | integer | `2` | Retries of a call after throttling, a 5xx or a transport failure (0 to 10); only for requests with an idempotency key and reads. |
| `connections.<name>.retry-delay` | duration | `500ms` | Base of the back-off between retries, at most 1 minute and at most `max-retry-wait`. |
| `connections.<name>.max-retry-wait` | duration | `5s` | Longest wait the provider's `Retry-After` is honoured for; longer asks end the call with an error. At most 5 minutes. |
| `connections.<name>.max-call-duration` | duration | `2m` | Bound of one call including its retries, at least `request-timeout`, at most 1 hour. |
| `connections.<name>.max-operation-duration` | duration | `5m` | Bound of one operation (all its calls, for example PayPal's token and order calls), at least `max-call-duration`, at most 1 hour. The plugin logs a `WARN` at start when it exceeds the job executor's lock time. |
| `connections.<name>.max-response-bytes` | integer (bytes) | `1048576` | Largest answer read; larger answers fail a read and leave a confirmed operation's results unset (1 to 64 MiB). |
| `connections.<name>.notification-max-concurrent` | integer | `4` | Mollie and PayPal: how many notifications of the connection are verified at the same moment (1 to 64). Their verification calls the provider's API with your credentials and the endpoint is public, so a further one is answered `503` at once and a real provider delivers it again. Adyen's HMAC check is local and not limited. |
| `connections.<name>.notification-max-per-minute` | integer | `120` | Mollie and PayPal: how many notifications of the connection are verified per minute (1 to 100000); a further one within the minute is answered `503` at once, and a `WARN` is logged once per minute. Keeps an anonymous caller from using up the provider's rate limit of your credentials. A rate limit in front of the endpoint (a reverse proxy) is still advised. |
| `connections.<name>.test-base-url` | URL string | | Tests and demos only: replaces the provider's host. Must be a loopback address (`localhost`, `127.0.0.1`), so no real credential can be sent to a stranger. Never set in production; a `WARN` at start names every connection that sets it. |

Hosts: Adyen `test` is `https://checkout-test.adyen.com/v71`, Adyen `live` is `https://<adyen-url-prefix>-checkout-live.adyenpayments.com/checkout/v71` (your own prefix, required for `live`); Mollie is `https://api.mollie.com/v2` for both environments (the key decides: `test_...` or `live_...`); PayPal `test` is `https://api-m.sandbox.paypal.com`, PayPal `live` is `https://api-m.paypal.com`. A configuration that is invalid stops the engine at start with the property named (never a secret). Secrets belong in environment variables or the engine's secret store; the connector never logs them, and `toString()` of a configuration hides them.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Java 17. The API versions the connector speaks: Adyen Checkout API v71, Mollie API v2, PayPal Orders API v2 and Notifications API v1.

## Example

[`example/`](example/): a webshop order is paid at Mollie. The process creates the payment, waits for Mollie's notification or 30 minutes, checks the payment, lets the warehouse ship a paid order and ends a failed one through a boundary error event; when the 30 minutes pass without a notification it cancels the open payment at Mollie (`payments-cancel`) and ends at `Payment timed out`, and if Mollie refuses the cancel because the payment was paid meanwhile it checks the payment and ships; a second process refunds an order and hands a refund Mollie rejects to the finance team. WireMock plays the Mollie API; the integration test delivers Mollie's notifications to the running application. Run it from the extension's root with its own `./mvnw`, see its [README](example/README.md).

## Development

The test engine is built in code (`PaymentsTestSupport`, a standalone in-memory H2 engine with the plugin under test) and not from an `operaton.cfg.xml`: every test needs its own plugin, connections and stub port, and a file cannot carry them; the unused file was deleted.

```bash
cd connectors/payments   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl payments-connector,payments-connector-spring-boot-starter -am verify -Doperaton.version=2.2.3   # one Operaton version
```

### Tests

Tested against: protocol-level stubs of the three hosted provider APIs (WireMock, in the JVM, loopback only), not the providers. Adyen, Mollie and PayPal offer sandboxes but no emulator or image, and a sandbox needs real (test) credentials that the build never holds. The request and answer shapes follow the providers' references ([Adyen](https://docs.adyen.com/api-explorer/), [Mollie](https://docs.mollie.com/reference), [PayPal](https://developer.paypal.com/docs/api/orders/v2/)) with throwaway ids, keys and secrets; Adyen notifications are signed in the tests with the documented algorithm. The stubs hold the wire protocol (HTTP, JSON, form bodies, headers, status codes, `Retry-After`); what they cannot prove is that the real providers answer as documented, which the sandbox of each provider would (run the example against your sandbox account, see its README).

The tests run on an embedded engine (in-memory H2) with the plugin registered, for every declared Operaton minor in the CI matrix, and cover:

- **Configuration** (`PaymentsConfigTest`, including the `test-base-url` start-up `WARN` at lines 251-273): every bound and refusal of the connection settings.
- **Operations** (`EngineOperationsTest`, `ProviderApiTest`): create, status, capture, cancel and refund for each of Adyen, Mollie and PayPal, each as a connector (through its output mapping) and as a delegate (`payment<Name>` variables) with the result values asserted; request shape, headers, the idempotency key and its stability, the amount and currency rules, the return-URL allow-list.
- **Failures** (`EngineIncidentTest`, `ProviderApiTest`, `HttpTransportTest`): an asynchronous task run until its retries are used up for HTTP 400, 402, 404, 409, 401, 403, 503 (after the call's own retry) and a refused connection, as connector and as delegate, with the incident naming the operation, the connection and the status and never the provider's text; the BPMN errors `PAYMENT_REJECTED`, `PAYMENT_CANCELED` and `PAYMENT_EXPIRED` caught by a boundary event (`PAYMENT_FAILED` in `EngineTest`); `Retry-After` at and one second above `max-retry-wait`; a body that stalls after the headers (Adyen-style chunked dribble) and a stalled PayPal token call ending within their timeouts; redirects not followed; the response cap at and one byte over; the configuration at every bound.
- **Results** (`EngineTest`): an operation whose confirmation cannot be read (the connector returns `null`, the delegate leaves the variable unset, the job completes, nothing is repeated); the string-variable-limit at and one above the limit with Spin; the refusal of every credential-named variable (the whole set, upper and lower case, for all five delegates) and of a `token` input of a connector, naming the variable and never its value.
- **Plugin** (`SharedEnginePluginTest`): the start-up `WARN` naming a connection whose `max-operation-duration` exceeds the job lock time (and none below), the shared-engine subclass, the plugin inside a composite plugin, a second plugin on one engine and a notification after the engine was closed both failing loudly, and a `WARN` for every connection with `test-base-url`.
- **Notifications** (`NotificationHandlerTest`, `JsonTest`): per provider genuine, tampered, forged, duplicate, unmatched, oversize and malformed deliveries; Adyen's signature over the raw values (also with `:` and `\` in them) and Adyen's published HMAC example; PayPal's transmission time at and beyond 5 minutes; one identical `404` for an unknown connection and one without notifications; the JSON nesting limit of 64 levels, also for a very deep text.

The example runs the whole flow with a PostgreSQL Testcontainer.

### Which reference a notification carries

A notification correlates to the executions whose `paymentReference` equals the reference below.

| Provider | Payment events (authorised, paid, canceled, expired) | Refund events |
|---|---|---|
| Mollie | The payment's `metadata.reference`: the `reference` of the create. | The same: Mollie's notification only names the payment, which is read with your key, so a refund is reported as `REFUNDED` once the payment is fully refunded (compared with the captured amount when Mollie reports one) and carries the order's reference. |
| PayPal | The `custom_id` of the capture (the create's `reference`) or the `reference_id` of the order's purchase unit. | The refund's `custom_id`: the connector reads the capture's `custom_id` (else the purchase unit's) before refunding and sends it as the refund's `custom_id`, and sends the refund's own `reference` as `invoice_id`. So the notification carries the order's reference. When neither the capture nor the purchase unit has a `custom_id`, the refund's own `reference` is sent as `custom_id`, and the notification then carries the refund's reference. `invoice_id` must be unique in your PayPal account: a repeated refund `reference` for another refund is answered 422 `DUPLICATE_INVOICE_ID`, an incident. |
| Adyen | The `merchantReference` of the payment: the create's `reference`. | The `merchantReference` of the modification, which is the `reference` you gave the refund (the connector sends it as the modification request's `reference`). Adyen's [webhook types](https://docs.adyen.com/development-resources/webhooks/webhook-types) document only that `originalReference` holds the original payment's pspReference, and show the modification's `merchantReference` only as the sample value `YOUR_MODIFICATION_REFERENCE`; that it echoes the request's reference is therefore not verified against a live account. It differs from the order's reference. **A process that waits for a refund notification must hold the refund's reference in `paymentReference`** (for example in a scope of its own); this is not verifiable against a live Adyen account here. |

### Design notes and best-guess decisions

- **Written from scratch, no provider client library.** The three APIs are plain HTTPS and JSON; the JDK `HttpClient` is enough and keeps the dependency list empty. Only `internal/LongText.java` is ported from CIB seven connect/ai-agent (Apache-2.0) via `connectors/whatsapp-business`, see `NOTICE` and `origin.yml`; the transport, JSON and parameter classes are adapted from `connectors/open-banking` and `connectors/stripe` of this repository. Test dependencies: WireMock (Apache-2.0), the Operaton test and Spin modules (Apache-2.0), JUnit (EPL-2.0), AssertJ (Apache-2.0), H2 (MPL-2.0/EPL-1.0, test only), Logback (EPL-1.0/LGPL-2.1, test only).
- **The provider mappings come from the providers' references, not from a recorded sandbox session.** Adyen: payment links (`POST /paymentLinks`, `GET /paymentLinks/{id}`) and the modifications `POST /payments/{pspReference}/captures|cancels|refunds`, amounts in minor units by Adyen's own table of currency exponents ([currency codes](https://docs.adyen.com/development-resources/currency-codes)): the ISO 4217 decimals of `java.util.Currency` except CLP and ISK (Adyen counts 2, ISO 4217 has 0) and CVE and IDR (Adyen counts 0, ISO 4217 has 2), so `amount` is always written with the ISO 4217 decimals and converted, an amount finer than Adyen's exponent (`10.50` CVE) is refused, never rounded; `captureMode` and `cancelUrl` are refused because the payment link API has no such field. Mollie: `POST /payments` with `redirectUrl`, `webhookUrl`, `metadata.reference` and `captureMode`, `POST /payments/{id}/captures`, `DELETE /payments/{id}`, `POST /payments/{id}/refunds`. PayPal: orders with `intent` `CAPTURE` or `AUTHORIZE`, capture reads the order first and acts on its state (so a retried capture is a no-op), authorization capture, `void` for cancel, capture refund, `verify-webhook-signature` with the event spliced in as received. Verify them against your sandbox before relying on a corner.
- **Neutral status.** Each provider status maps to one neutral status; a provider status the connector does not know fails a read instead of being guessed (`does not know (<status>)`, naming the operation, the connection and the quoted value). The mapping of a read and of a notification:
  - **Mollie** (read and notification, which is a read): `open` CREATED, `pending` PENDING, `authorized` AUTHORIZED, `paid` PAID, `canceled` CANCELED, `expired` EXPIRED, `failed` FAILED; a `paid` payment whose `amountRefunded` is at least the `amountCaptured` (when Mollie reports one, else the `amount`) is `REFUNDED`.
  - **Adyen payment link** (read): `active` CREATED, `paymentPending` PENDING, `completed` AUTHORIZED (Adyen documents it as "The shopper completed the payment" ([payment link status](https://docs.adyen.com/api-explorer/Checkout/71/get/paymentLinks/(linkId))); the link status does **not** tell whether the payment was captured, which depends on the merchant account's capture setting, so a `completed` link is `AUTHORIZED`: the `CAPTURE` notification reports `PAID`), `paid` PAID (a value of `PaymentLinkResponse.status` in the enum of Adyen's [v71 OpenAPI document](https://github.com/Adyen/adyen-openapi), `json/CheckoutService-v71.json`: `active`, `completed`, `expired`, `paid`, `paymentPending`), `expired` EXPIRED.
  - **Adyen notification** event codes: `AUTHORISATION` AUTHORIZED, `CAPTURE` PAID, `CANCELLATION` CANCELED, `REFUND` REFUNDED (`false`: REFUND_FAILED), `REFUND_FAILED` and `REFUNDED_REVERSED` REFUND_FAILED, `OFFER_CLOSED` EXPIRED. **`CAPTURE` with success `false` and `CAPTURE_FAILED` report `CAPTURE_FAILED`** (not `FAILED`: the authorisation still exists). **Not reported** (acknowledged, nobody correlated): a refused `AUTHORISATION` (the shopper may retry on the same payment link) and a `CANCELLATION` with success `false`, which logs a `WARN` with the event code, `pspReference`, `originalReference` and `merchantReference` (no amount, no customer data). `payments-status` reads the payment link and cannot report a capture or cancel outcome.
  - **PayPal notification** event types: `CHECKOUT.ORDER.APPROVED` AUTHORIZED, `CHECKOUT.PAYMENT-APPROVAL.REVERSED` CANCELED (the payer's approval was reversed, the order cannot be captured), `PAYMENT.CAPTURE.COMPLETED` PAID, `PAYMENT.CAPTURE.PENDING` PENDING, `PAYMENT.CAPTURE.DENIED` and `PAYMENT.CAPTURE.DECLINED` FAILED, `PAYMENT.CAPTURE.REFUNDED` and `PAYMENT.CAPTURE.REVERSED` REFUNDED, `PAYMENT.AUTHORIZATION.VOIDED` CANCELED. PayPal's documented authorization statuses are CREATED, CAPTURED, DENIED, PARTIALLY_CAPTURED, VOIDED and PENDING; the connector also knows `EXPIRED` for an authorization (reported as `EXPIRED`), which is harmless as an extra value.
  - Notifications of event types that do not report a payment state (Adyen `REPORT_AVAILABLE`, PayPal `BILLING.*`) are acknowledged and ignored (logged at debug level).
- **Which notification items are never correlated.** An item whose merchant reference is empty or not a printable ASCII identifier of at most 128 characters (any provider) is acknowledged and skipped with a `WARN` that carries no value. An Adyen item with a `:` in any signed field is acknowledged and ignored before its signature is checked, because the signed string joins the fields with `:` and an unescaped `:` would make two different items sign the same string; a `\` alone is fine. An Adyen item without a merchant reference (for example `REPORT_AVAILABLE`) verifies, its signed reference being empty.
- **Provider answers and notifications are read strictly.** A JSON document with a duplicate object key, a number of more than 1000 characters, or nesting beyond 64 levels is refused: a read fails, a notification is answered `400`.
- **A handler outlives its engine loudly.** A notification handed to the handler after its engine was closed throws a `PaymentsException` (the Spring endpoint answers `500`), never a `200`; the message names the engine, not a connection.
- **Redelivery after a partial failure.** When a delivery correlates to several waiting instances and one of them fails, the answer is `500` or `503` and the provider delivers again; the instances that already received the event are remembered per event id (in memory, per node, bounded like the duplicate check: 10,000 events) and are not correlated a second time.
- **Correlation uses the public engine API only**: an execution query for the message subscription and the process variable, then one correlation per process instance by its id. A notification for nobody waiting is acknowledged with `200` and logged at info level, so the provider stops retrying; a process started afterwards never sees it. Model the check with `payments-status` after the wait, which does not depend on a notification having arrived in time.
- **A notification verification is bounded.** Mollie's and PayPal's verification calls the provider with the connection's credentials for an anonymous caller. It makes one attempt without internal retries and within one `request-timeout` (a failure answers `503`, which makes a real provider deliver again), the number of concurrent and per-minute verifications is limited (`notification-max-concurrent`, `notification-max-per-minute`), and a Mollie connection serves notifications only when it has a `notification-url`. PayPal's token is renewed with the same single attempt.
- **Adyen notifications of another merchant account are ignored.** The signed `merchantAccountCode` of an item must be the connection's `merchant-account`: a company-level webhook delivers the events of every merchant account under it with one HMAC key, and an item of another account is acknowledged (`[accepted]`), logged at `WARN` without any value and never correlated.
- **Notification answers.** `401` not authentic, `400` not readable or naming a payment the provider does not know, `413` body over 1 MiB, `404` unknown connection or notifications not configured for it (one identical body for both, which never names the connection; this keeps the body from echoing the name, but it does **not** hide which connection names exist: a connection that has notifications configured answers `401`, `400`, `200` or `503` where an unknown one answers `404`, so a caller can tell them apart; the endpoint is public and its connection names are not secret), `503` while the engine is busy (optimistic locking), the provider cannot be reached to verify, or the verification limit is reached (the provider retries), `500` otherwise, `200` when handled or dropped as a duplicate (Adyen's body is `[accepted]`). Adyen deliveries hold up to 100 items; a forged item rejects the whole delivery.
- **Return URL allow-list, empty by default** (an open return URL is an open redirect), and no credential or endpoint is a call parameter (CFG-12).
- **PayPal capture is two steps for authorized orders**: authorize, then capture the authorization; both are idempotent through the order state and the request id.
- **Idempotency in the provider, not in memory.** Content-derived keys survive restarts and other nodes, which an in-memory table cannot, at the price of the consequences listed under [Idempotency](#idempotency).
- **No state in the connector beyond the duplicate check and the PayPal token**, both in memory and bounded; the PayPal token is renewed by one caller at a time and once after a 401.
- **Limitation: notification deduplication is per node.** A second node can handle the same Adyen event once more; the correlation is idempotent for the engine because the message catch event is consumed once.

### Internal API

The connector uses these engine implementation types in `src/main`. "Whitelisted" refers to [`docs/conventions/internal-api.md`](../../docs/conventions/internal-api.md), whose approval rule covers plugins; a connector documents its uses here.

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | the plugin hooks (`preInit`, `postInit`), the variable serializers that store long text (`getVariableSerializers`), the engine configuration of a notification | none: the plugin contract takes this type | n/a (the whitelist rule covers plugins) |
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | the plugin base class | none: the plugin contract | n/a (the whitelist rule covers plugins) |
| `org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` | the plugin interface: the list of registered plugins that `PaymentsRegistry` searches for the plugin (and for a second one, which stops the engine start) | none: the plugin contract | n/a (the whitelist rule covers plugins) |
| `org.operaton.bpm.engine.impl.jobexecutor.JobExecutor` | `getLockTimeInMillis()`: the startup warning when a connection's worst-case operation is longer than the job lock time (`PaymentsPlugin.postInit`) | none: the lock time is configured only on the job executor | n/a (the whitelist rule covers plugins) |
| `org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin` | finding the plugin inside the composite that the Spring Boot starter wraps plugins in (`PaymentsRegistry.current`) | none: the configuration exposes the plugin list only | n/a (the whitelist rule covers plugins) |
| `org.operaton.bpm.engine.impl.context.Context` | the configuration of the engine that runs the step (the connectors and the delegates have no other way to it) | none: a connector has no `DelegateExecution` and no public way to the running engine | n/a (the whitelist rule covers plugins) |

Unlike `connectors/stripe` and `connectors/open-banking`, no execution, job or command context type is used: the idempotency key is derived from the call's content and the correlation uses the public query and correlation APIs.

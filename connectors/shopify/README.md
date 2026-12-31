# Shopify connector

Reads and updates Shopify orders, products, customers and inventory through the Admin GraphQL API from BPMN service tasks, creates fulfillments and verifies webhook HMAC signatures.

## When to use

It works through the Connect SPI connector `shopify` or a `JavaDelegate`, talks to the [Shopify Admin GraphQL API](https://shopify.dev/docs/api/admin-graphql) with the JDK HTTP client and Jackson, and waits out Shopify's cost-based rate limit inside the task. Use it when a process reacts to what happens in a shop or acts on it: verify an `orders/create` webhook and start an order fulfilment, read the order, book stock in or out, tag the order for the next team, create the fulfillment with the tracking number.

Operations (the `operation` parameter):

| Operation | What it does | Admin GraphQL API |
|---|---|---|
| `getOrder` | Reads an order with its customer, shipping address, line items and fulfillment orders | `order(id:)` query |
| `getProduct` | Reads a product with its variants and their inventory items | `product(id:)` query |
| `getCustomer` | Reads a customer | `customer(id:)` query |
| `searchOrders` | Searches orders with Shopify's search syntax and follows the paging cursor | `orders(query:)` query |
| `addTags` / `removeTags` | Adds tags to or removes tags from an order, product, customer, draft order or article | `tagsAdd` / `tagsRemove` mutations |
| `adjustInventory` | Changes a quantity of an inventory item at a location by a delta, with an idempotency key | `inventoryAdjustQuantities` mutation |
| `createFulfillment` | Fulfils a fulfillment order (all of it, or some lines), with tracking information | `fulfillmentCreate` mutation |
| `verifyWebhook` | Checks the `X-Shopify-Hmac-Sha256` signature of a webhook body with the app's client secret; no API call | none |

**What a retry means.** Shopify is not part of the engine transaction: a change Shopify applied stays when the engine rolls the transaction back (a later failure in the same transaction, a failed variable write), and a job the engine retries runs the operation again, so every operation runs at least once, not exactly once. Reads and `verifyWebhook` are harmless to repeat; `addTags`/`removeTags` are harmless too (tags are a set; `removeTags` of an absent tag changes nothing); `adjustInventory` is made safe by its required idempotency key (Shopify applies one key once); `createFulfillment` is not idempotent: a repeat after a fulfilment that succeeded is answered with a user error, not a second fulfilment, but put it in its own job (`operaton:asyncBefore`) and catch `USER_ERROR`. Webhook deliveries are at least once as well. Details: [Rate limits, retries and idempotency](#rate-limits-retries-and-idempotency).

Not for: bulk exports (thousands of orders per task: use Shopify's bulk operations outside the process), creating or editing orders, products or customers, refunds and payments, the Storefront API, receiving webhooks (the application receives the HTTP request; the connector verifies it), OAuth installation of a public app (only the Admin API access token of an installed app) and the REST Admin API (legacy at Shopify).

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.shopify</groupId>
  <artifactId>shopify-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the Connect plugin and the Shopify plugin (`operaton-engine-plugin-connect` must be on the classpath):

```xml
<property name="processEnginePlugins">
  <list>
    <bean class="org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin"/>
    <bean class="io.github.kthoms.operaton.connector.shopify.ShopifyPlugin">
      <property name="shops">
        <map>
          <entry key="store"><bean class="io.github.kthoms.operaton.connector.shopify.ShopifyShopConfig">
            <property name="shopDomain" value="my-store.myshopify.com"/>
            <property name="accessToken" value="REPLACE-WITH-ACCESS-TOKEN"/>
            <property name="webhookSecret" value="REPLACE-WITH-CLIENT-SECRET"/>
          </bean></entry>
        </map>
      </property>
    </bean>
  </list>
</property>
```

`operaton.cfg.xml` is read by a plain Spring bean factory that never resolves `${...}` placeholders: the `REPLACE-WITH-…` values above are literal placeholders to replace, not environment lookups. To keep the secrets out of the file, use the Spring Boot starter with the `${...:}` properties under [Configuration](#configuration), or set them from code.

Spring Boot: add the starter instead; it registers the plugin and the delegate beans `shopifyDelegate` and `shopifyWebhookDelegate` from the properties under [Configuration](#configuration). The application also needs `operaton-engine-plugin-connect`.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.shopify</groupId>
  <artifactId>shopify-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      shopify:
        shops:
          store:
            shop-domain: my-store.myshopify.com
            access-token: ${SHOPIFY_ACCESS_TOKEN:}
            webhook-secret: ${SHOPIFY_WEBHOOK_SECRET:}
```

Shared engine / distribution: put the jar and Jackson (`jackson-databind`, `jackson-core`, `jackson-annotations`) into the engine's `lib/`. The plugin's `shops` is a map of beans, which the `processEnginePlugins` property mechanism of `bpm-platform.xml` cannot set (it converts only primitive properties); register the plugin in a Spring-based engine configuration or from a small subclass that builds its shops in code.

### Shopify side

1. Create an app for the shop (a [custom app](https://help.shopify.com/en/manual/apps/app-types/custom-apps) in the shop's admin, or an app in the Dev Dashboard installed on the shop) and grant the Admin API scopes the process needs: `read_orders` (`getOrder`, `searchOrders`), `write_orders` (tags on orders), `read_products` (`getProduct`), `read_customers` (`getCustomer`), `write_inventory` (`adjustInventory`) and `write_merchant_managed_fulfillment_orders` (`createFulfillment` for the shop's own locations; other fulfillment services need their own scopes). Orders older than 60 days need `read_all_orders`. A missing scope is answered with `ACCESS_DENIED`.
2. Copy the Admin API access token (`shpat_…`) into `access-token` and the app's client secret into `webhook-secret`; keep both in a secret store or the environment, never in the model.
3. `shop-domain` is the permanent `<shop>.myshopify.com` domain, not a custom domain.
4. Subscribe to webhooks (for example `orders/create`) with your application's HTTPS endpoint as the address; Shopify signs every delivery with the client secret.

## Usage

Connector (one connector id, the operation is a parameter):

```xml
<bpmn:serviceTask id="readOrder" name="Read order" operaton:asyncBefore="true">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">getOrder</operaton:inputParameter>
        <operaton:inputParameter name="orderId">${orderId}</operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorCodes">NOT_FOUND</operaton:inputParameter>
        <operaton:outputParameter name="orderName">${name}</operaton:outputParameter>
        <operaton:outputParameter name="order">${S(orderJson)}</operaton:outputParameter>
        <operaton:outputParameter name="fulfillmentOrderId">${order.fulfillmentOrders.nodes[0].id}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>shopify</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Inside the output mapping `order` is the connector's result map; the process variable `order` it sets is the Spin JSON of the order.

`adjustInventory` is for stock changes that Shopify does not make itself. Shopify already decreases `available` and increases `committed` when an order is placed and decreases `committed` when it is fulfilled ([inventory management apps](https://shopify.dev/docs/apps/build/orders-fulfillment/inventory-management-apps)), so booking out an order's items with `adjustInventory` before creating its fulfillment decrements the stock twice. Use it for receipts, counts, shrinkage and other changes the order lifecycle does not cover.

An inventory adjustment always carries an idempotency key (Shopify requires one): build it from values that stay the same when the engine retries the job, such as the process instance id and the line.

```xml
<operaton:inputParameter name="operation">adjustInventory</operaton:inputParameter>
<operaton:inputParameter name="inventoryItemId">${inventoryItemId}</operaton:inputParameter>
<operaton:inputParameter name="locationId">${locationId}</operaton:inputParameter>
<operaton:inputParameter name="delta">-2</operaton:inputParameter>
<operaton:inputParameter name="changeFromQuantity">${expectedQuantity}</operaton:inputParameter>
<operaton:inputParameter name="idempotencyKey">${execution.processInstanceId}-${inventoryItemId}</operaton:inputParameter>
<operaton:inputParameter name="bpmnErrorCodes">CHANGE_FROM_QUANTITY_STALE</operaton:inputParameter>
```

Delegate (same parameters from the task's input parameters or local variables; results become variables `<resultPrefix><Name>`, default prefix `shopify`):

```xml
<bpmn:serviceTask id="tagOrder" operaton:delegateExpression="${shopifyDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">addTags</operaton:inputParameter>
      <operaton:inputParameter name="id">${orderGid}</operaton:inputParameter>
      <operaton:inputParameter name="tags">picked</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Webhook delegate (runs `verifyWebhook` only; results `shopifyWebhookValid`, `shopifyWebhookResourceId`). Pass the body exactly as received, best as the byte array of the HTTP request: the signature covers those bytes, and a body parsed and written again no longer matches.

```xml
<bpmn:serviceTask id="verifyWebhook" operaton:delegateExpression="${shopifyWebhookDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="body">${webhookBody}</operaton:inputParameter>
      <operaton:inputParameter name="hmac">${webhookHmac}</operaton:inputParameter>
      <operaton:inputParameter name="shopDomain">${webhookShopDomain}</operaton:inputParameter>
      <operaton:inputParameter name="bpmnErrorCodes">INVALID_WEBHOOK</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

**What a model can reach.** A process author reaches only the shops configured by name (`shop` selects one of them, the default shop when absent), only with that shop's access token and therefore only within the scopes the shop's app was granted, and only on the host of the configured `shop-domain` (or `base-url`): no call parameter chooses the host, the API version or the credentials. `searchOrders`' `query` is Shopify search syntax: do not paste untrusted text (for example a field of a webhook body) into it unchecked, because `OR`, `-` and field filters in that text change which orders match.

The plain class names work too (`operaton:class="io.github.kthoms.operaton.connector.shopify.delegate.ShopifyDelegate"`, `….ShopifyWebhookDelegate`): the delegate then finds the shops through the engine that runs it. The connector is strict, a parameter the operation does not know fails the task; the delegates read only the parameters of their operation from the local variables and leave the others alone. Credentials and endpoints are never call parameters: on both paths `accessToken`, `token`, `webhookSecret`, `secret`, `password`, `apiVersion`, `baseUrl`, `url` and similar names fail the call.

### Parameters

Ids are Shopify global ids (`gid://shopify/Order/1234567890`) or, where the parameter names the type, the number alone (`1234567890`). The `id` of `addTags`/`removeTags` must be a global id, because it names the resource type. Values are text unless the type says otherwise; a number or boolean may also be given as text.

| Parameter | Operations | Type | Default | Meaning |
|---|---|---|---|---|
| `operation` | all (not the webhook delegate) | text | required | The operation |
| `shop` | all | text | the default shop | Name of a configured shop |
| `bpmnErrorCodes` | all | list, JSON array or comma-separated | none | Error codes that become BPMN errors, see [Errors](#errors) |
| `resultPrefix` | delegates only | text | `shopify` (`shopifyWebhook` for the webhook delegate) | Prefix of the result variables `<resultPrefix><Name>` |
| `orderId` | `getOrder` | id | required | The order |
| `productId` | `getProduct` | id | required | The product |
| `customerId` | `getCustomer` | id | required | The customer |
| `query` | `searchOrders` | text | all orders | Filter in [Shopify search syntax](https://shopify.dev/docs/api/usage/search-syntax), e.g. `financial_status:paid tag:b2b` |
| `sortKey` | `searchOrders` | `OrderSortKeys` value | Shopify's order | E.g. `CREATED_AT`, `PROCESSED_AT`, `TOTAL_PRICE` |
| `reverse` | `searchOrders` | boolean | `false` | Reverse the sort order |
| `maxRecords` | `searchOrders` | number, 1 to `max-search-records` | `50` | Most orders returned; more are fetched page by page (250 per page) |
| `id` | `addTags`, `removeTags` | global id | required | The order, product, customer, draft order or article |
| `tags` | `addTags`, `removeTags` | list, JSON array or comma-separated | required | At most 250 tags of at most 255 characters, no `,` inside a tag |
| `inventoryItemId` | `adjustInventory` | id | required | The inventory item (of a product variant) |
| `locationId` | `adjustInventory` | id | required | The location |
| `delta` | `adjustInventory` | whole number, not 0 | required | The change, negative to book out |
| `changeFromQuantity` | `adjustInventory` | whole number | required unless `skipCompare` | The quantity you expect before the change; Shopify refuses the change with `CHANGE_FROM_QUANTITY_STALE` when it differs |
| `skipCompare` | `adjustInventory` | boolean | `false` | `true` to change without the compare (sends `changeFromQuantity: null`); not together with `changeFromQuantity` |
| `quantityName` | `adjustInventory` | text | `available` | The quantity to change; also `damaged`, `quality_control`, `reserved`, `safety_stock` and others |
| `reason` | `adjustInventory` | text | `correction` | Shopify's reason, e.g. `received`, `shrinkage`, `damaged`, `other` |
| `referenceDocumentUri` | `adjustInventory` | text (URI) | none | What caused the change, e.g. the order's global id |
| `idempotencyKey` | `adjustInventory` | text | required | Shopify applies one key once; keep it stable across job retries |
| `fulfillmentOrderId` | `createFulfillment` | id | required | The fulfillment order |
| `lineItems` | `createFulfillment` | list of maps or JSON array text of `{id, quantity}` | all remaining lines | Fulfillment order lines (ids) and quantities |
| `trackingNumber` | `createFulfillment` | text | none | The parcel's tracking number; needed by `trackingCompany` and `trackingUrl` |
| `trackingCompany` | `createFulfillment` | text | none | The carrier |
| `trackingUrl` | `createFulfillment` | absolute `https` URI | none | The tracking page the customer opens from the shipping confirmation; checked before the call (a host, no user info, `https`; `http` only for `localhost`, `127.0.0.1` and `[::1]`), anything else fails the task without calling Shopify |
| `notifyCustomer` | `createFulfillment` | boolean | `false` | Let Shopify send the shipping confirmation |
| `message` | `createFulfillment` | text | none | Shopify's fulfillment message |
| `body` | `verifyWebhook` | text or byte array | required | The webhook body exactly as received |
| `hmac` | `verifyWebhook` | text | required | The `X-Shopify-Hmac-Sha256` header |
| `shopDomain` | `verifyWebhook` | text | none | The `X-Shopify-Shop-Domain` header; when given it must be the configured shop's. The header is not covered by the signature: it only routes the call to a shop, it does not prove authenticity |
| `failOnInvalid` | `verifyWebhook` | boolean | `true` | `false` returns `valid=false` and `reason` instead of failing |

### Results

All operations return `ok` (`true`) and `operation`.

| Operation | Result keys |
|---|---|
| `getOrder` | `id`, `name` (e.g. `#1001`), `order` (map), `orderJson` |
| `getProduct` | `id`, `product` (map), `productJson` |
| `getCustomer` | `id`, `customer` (map), `customerJson` |
| `searchOrders` | `orders` (list of maps), `ordersJson`, `orderCount`, `truncated` (`true` when more orders matched than `maxRecords`) |
| `addTags` / `removeTags` | `id` |
| `adjustInventory` | `id` (of the inventory adjustment group), `createdAt` |
| `createFulfillment` | `id` (of the fulfillment), `fulfillmentStatus` |
| `verifyWebhook` | `valid`, `resourceId` (the body's `admin_graphql_api_id`, when present); with `failOnInvalid=false` an invalid webhook returns `valid=false` and `reason` |

A record that does not exist (`order: null`) fails with the error code `NOT_FOUND`. The connector does not store lists and maps as process variables: an untyped `Map` or `List` would be stored Java-serialized, a binary value that REST clients, Cockpit and variable queries cannot read. Map the `…Json` text (best through Spin, `${S(orderJson)}`), or pick single values in the output mapping (`${order.customer.displayName}`). When a write succeeded but a value of its answer cannot be read, the result key stays unset and a warning is logged, instead of failing a task whose change a retry would repeat.

**Results longer than the string variable limit.** The engine stores a string variable in a column of limited width: `VARCHAR(4000)` on most databases, but `NVARCHAR2(2000)` on Oracle; a longer string fails the task when the transaction ends. An order's JSON easily exceeds that. The shop property `string-variable-limit` (default 2000, the safe value for every database; 1 to 4000) tells the delegate where its conversion to a JSON object value begins. Set up Spin JSON in the engine (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`) and:

- connector: map JSON results through Spin, `${S(orderJson)}`: a JSON variable without a length limit;
- delegate: nothing to map; every result text longer than the shop's `string-variable-limit` is stored as a JSON object value that reads back as the same `String`. Without a JSON serializer in the engine such a result fails the task with an explanation instead. A write's result holds texts of up to 100 characters (ids, timestamps, a status): with a `string-variable-limit` below 100, a write is refused before the call unless the engine has Spin JSON.

### Errors

Every failure reaches the engine as an exception, so the task fails, retries with the engine's retry settings and then shows an incident. The exception message names the call, the shop, the HTTP status and the GraphQL error codes, for example `Shopify shopify addTags (shop 'store') failed with HTTP 200 (GraphQL errors: ACCESS_DENIED)`, or the user error count, codes and fields, for example `Shopify shopify adjustInventory (shop 'store') was rejected with 1 user error (CHANGE_FROM_QUANTITY_STALE) on input.changes.0.changeFromQuantity`. Shopify's message text is never part of an exception message (it can quote customer data, and incident messages are stored in the engine database); `ShopifyApiException.getDetail()` carries it for code that catches the exception. Parameter values, the access token and the client secret never appear in messages or logs.

`bpmnErrorCodes` (list, JSON array or comma-separated) turns the listed codes into BPMN errors with the same error code, for a boundary error event to catch: `NOT_FOUND` (a get of a record that does not exist), `USER_ERROR` (a mutation's `userErrors` without a code, as `tagsAdd` and `fulfillmentCreate` answer), the code of a user error that has one (for example `CHANGE_FROM_QUANTITY_STALE` of `adjustInventory`), and `INVALID_WEBHOOK`. It is opt-in per task because a BPMN error without a catching boundary event ends the execution silently. Failures about the credentials, the permissions, the rate limit or Shopify itself (the GraphQL codes `ACCESS_DENIED`, `SHOP_INACTIVE`, `THROTTLED`, `MAX_COST_EXCEEDED`, `INTERNAL_SERVER_ERROR`, any other top-level GraphQL error as `GRAPHQL_ERROR`, and every HTTP error status as `HTTP_<status>`: 401 bad token, 402 frozen shop, 403, 404 wrong domain or API version, 423 locked shop, 429, 5xx) never become BPMN errors: they are refused in the list and stay incidents.

#### Protected customer data

`getOrder` reads the customer, email, phone and shipping address of the order. Shopify returns those fields only to an app approved for [protected customer data](https://shopify.dev/docs/apps/launch/protected-customer-data); without the approval it answers the denied fields as `null` together with a top-level GraphQL error that names the field in its `path` (Shopify's page says `ACCESS_DENIED` for a missing access scope and "This app is not approved to access the Customer object" for a missing approval; either way the connector sees a top-level error). The connector does not return a partly filled order: any top-level GraphQL error fails the call, so the task fails (retries, then an incident) with a message such as `Shopify shopify getOrder (shop 'store') failed with HTTP 200 (GraphQL errors: ACCESS_DENIED)`; the error text, which can quote customer data, is only in `ShopifyApiException.getDetail()`. The cause is a missing approval (or scope), never a gap in the process: complete the app's request for access to protected customer data in Shopify (the fields name, address, phone and email need the higher requirement level, see the Shopify page above), then retry the job in Cockpit. `ACCESS_DENIED` is never a BPMN error (see `bpmnErrorCodes`), so no boundary event hides it.

### Rate limits, retries and idempotency

The Admin GraphQL API limits by [query cost](https://shopify.dev/docs/api/usage/limits): each shop has a bucket of points that refills at a restore rate, and a query that costs more than the bucket holds is answered with HTTP 200 and the error code `THROTTLED`, with the bucket's state in `extensions.cost`. A throttled call is retried for every operation (Shopify executed nothing); the wait is what the bucket needs, `(requestedQueryCost − currentlyAvailable) / restoreRate` seconds, at least one second. A wait longer than `max-retry-wait` fails the call at once, and so does a throttle that persists after `max-retries` retries: the engine then retries the job later according to the task's retry settings (`operaton:failedJobRetryTimeCycle`), and an incident shows when they are used up. HTTP 429 is retried after its `Retry-After`. HTTP 500, 502, 503, 504 and the GraphQL code `INTERNAL_SERVER_ERROR` are retried with the backoff (`retry-delay` doubled per retry plus up to 25 % jitter) for the reads, `addTags`, `removeTags` and `adjustInventory` (repeating them cannot change anything twice: tags are a set, the adjustment has its idempotency key), and for `createFulfillment` only with `retry-unsafe-operations` (Shopify may have created the fulfillment before the answer failed). Other HTTP errors are never retried.

**Time budget.** The calls run inside the engine transaction of the service task, on a job executor thread when the task is asynchronous. A job that is still running when its lock expires (Operaton's default `lockTimeInMillis` is 300000, five minutes) is executed a second time. `max-call-duration` (default 240 s) bounds one operation: at startup the worst case of one request, `(1 + max-retries) × request-timeout + max-retries × max-retry-wait` (with the defaults 3 × 20 s + 2 × 10 s = 80 s), must be below it, and a retry or a `searchOrders` page that would run past it fails the call. `max-call-duration` may not exceed `job-lock-time` (default 5 minutes): set `job-lock-time` to the `lockTimeInMillis` of your engine's job executor when you changed it, and only then raise `max-call-duration`. Separate several Shopify tasks with `operaton:asyncBefore` so each runs in its own job.

The engine retries a failed task as a whole. `adjustInventory` is safe to repeat with the same idempotency key; `createFulfillment` of a fulfillment order that a first attempt already fulfilled answers a user error (`USER_ERROR`), which a model can catch.

**Webhooks.** Verify a webhook before you store or start anything, ideally in the HTTP endpoint itself (the example calls `verifyWebhook` there). The signature proves that Shopify sent the body; it does not prevent a replay: Shopify retries a delivery, and whoever captured a genuine delivery can send it again. The headers, `X-Shopify-Webhook-Id` included, are not covered by the signature, so check the unsigned `X-Shopify-Topic` header against the topic the endpoint handles (a genuine delivery of another topic carries a valid signature too) and deduplicate on signed content, for example the body's `admin_graphql_api_id` as business key (the example does both), and optionally refuse a delivery whose `X-Shopify-Triggered-At` is far in the past. Answer within five seconds (verify, start the process, let the Shopify calls run in later jobs). After rotating the client secret, remove `previous-webhook-secret` as soon as Shopify signs with the new one: as long as it is set, a webhook signed with the old secret is accepted.

## Configuration

Spring Boot properties under `operaton.extensions.connector.shopify.` (the setters of `ShopifyShopConfig` and `ShopifyPlugin` for a plain engine; Java names are camel case). `access-token`, `webhook-secret` and `previous-webhook-secret` are secrets: read from configuration only, never from process variables, never logged, not part of `toString()`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the starter off |
| `default-shop` | | Shop used when a call names none; optional with exactly one shop |
| `shops.<name>.shop-domain` | | The permanent domain `<shop>.myshopify.com`; required |
| `shops.<name>.api-version` | `2026-10` | The [Admin API version](https://shopify.dev/docs/api/usage/versioning) (`YYYY-01`, `-04`, `-07` or `-10`, from `2026-04` on: older versions lack what the documents use and are refused) |
| `shops.<name>.access-token` | | The Admin API access token of the app; required; secret |
| `shops.<name>.webhook-secret` | | The app's client secret, which signs its webhooks; needed by `verifyWebhook`; secret |
| `shops.<name>.previous-webhook-secret` | | The client secret before a rotation; a webhook signed with it stays valid until you remove it, so remove it once the rotation is complete; needs `webhook-secret`; secret |
| `shops.<name>.base-url` | `https://<shop-domain>` | Another API host (a proxy, a test double). Must be `https` (`http` only for `localhost`, `127.0.0.1`, `[::1]`), without query or user info |
| `shops.<name>.connect-timeout` | `10s` | Connect timeout |
| `shops.<name>.request-timeout` | `20s` | Timeout per request, covering the whole exchange (headers and body) |
| `shops.<name>.max-retries` | `2` | Retries of a retryable answer, 0 to 10 |
| `shops.<name>.retry-delay` | `1s` | First backoff after a server error, doubles per retry |
| `shops.<name>.max-retry-wait` | `10s` | Longest single wait; a throttle or `Retry-After` that needs longer fails the call at once |
| `shops.<name>.max-call-duration` | `240s` | Longest one operation may take; must exceed the worst case of one request and not exceed `job-lock-time` |
| `shops.<name>.job-lock-time` | `5m` | The `lockTimeInMillis` of the engine's job executor; the upper bound of `max-call-duration`, at most 7 days |
| `shops.<name>.retry-unsafe-operations` | `false` | Also retry `createFulfillment` after a server error |
| `shops.<name>.max-search-records` | `1000` | Upper bound of a search's `maxRecords`; 1 to 10000 |
| `shops.<name>.string-variable-limit` | `2000` | Longest text the delegate stores as a string variable; longer texts become a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases. See [Results](#results) |

Everything is validated at startup, including the time budget: an invalid configuration stops the engine. No network call is made before the first operation. The token is valid until it is rotated or the app is uninstalled; a rotated token is configuration and needs a restart. Redirects are not followed.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

Shopify: Admin GraphQL API `2026-10` by default (the newest stable version on 2026-12-31); `api-version` selects another one. The GraphQL documents use fields of `2026-10` (for example `Customer.defaultEmailAddress` instead of the deprecated `email`) and the `@idempotent` directive that `inventoryAdjustQuantities` requires since `2026-04`; older versions than `2026-04` are refused at startup.

## Example

[`example/`](example/): an order fulfilment process started by Shopify's `orders/create` webhook verifies the signature, reads the order, ends at "Nothing to fulfil" when no open fulfillment order has quantity left, otherwise tags the order, waits for the warehouse to pack the parcel and creates the fulfillment with the tracking number (Shopify moves the stock itself), tested end to end against a WireMock container standing in for Shopify.

## Development

```bash
cd connectors/shopify   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B verify -Doperaton.version=2.0.0   # another pinned minor, see compatibility/
./mvnw -B -pl shopify-connector -am verify -Doperaton.version=2.0.0   # only the connector, at a pin
```

Tests: unit tests of the JSON reader (decimals without loss, depth limit, duplicate keys, messages that never quote the text), the call parameters and the refused credential-like names, the startup validation including the time budget, and every operation against WireMock with answers in the shapes of the Shopify documentation (endpoint, `X-Shopify-Access-Token`, GraphQL document and variables; result maps; user errors with and without code, top-level errors, `THROTTLED` with the cost extension and the computed wait, a wait beyond `max-retry-wait`, a persistent throttle, 429 with `Retry-After`, 401, 402, 403, 404, 423, 5xx, answers that are not JSON, too large or too deeply nested, a stalled body, `max-call-duration` across retries), the retry policy per operation and the webhook signature (valid as text and bytes, the previous secret, a tampered body, another secret, another shop, a body that is not a JSON object, `failOnInvalid`); engine tests with an embedded engine (H2, Spin JSON) that run the connector and the delegates from BPMN, including BPMN errors caught by boundary events, a throttle retried inside the task, a failing task, a second shop, results over the string-variable-limit stored and read back, and a refused token variable; the starter's auto-configuration test with an engine; and the example's end-to-end IT with PostgreSQL and a WireMock container via Testcontainers. There is no Shopify emulator image, so the tests use WireMock with answers reproduced from the documentation (TEST-6) and no test talks to a real shop.

### Design decisions and guesses

- **One connector id, `operation` parameter, named shops**, as in the other SaaS connectors of this repository (HubSpot, Notion, Salesforce), instead of one connector id per operation (CODE-7's `<name>-<operation>`): the operations share the shop selection, the error model and the throttling, and one id keeps the models uniform with the sibling connectors. The selector is `shop`; `shops.<name>` holds one shop's domain, API version, token and client secret, so a process can address several shops.
- **The webhook check is an operation and its own delegate** (`verifyWebhook`, `ShopifyWebhookDelegate`) rather than an HTTP endpoint: receiving the request is the application's job (its web stack, TLS, routing, body size limit); the connector does the part that needs the shop's secret, callable from the endpoint through `ShopifyRegistry.execute` (as the example does) or from a model. It compares in constant time (`MessageDigest.isEqual`), accepts the previous secret during a rotation, requires the body to be a JSON object (Shopify's bodies always are) and parses it once. Replay protection is the caller's (deduplication on signed content), because the connector keeps no state.
- **GraphQL only**, with the JDK HTTP client and Jackson (Apache-2.0), no Shopify SDK: the REST Admin API is legacy at Shopify, and a fixed set of GraphQL documents with variables keeps every request inspectable. The fields read are a guess at what processes need (order header, customer, shipping address, the first 50 line items and the first 5 fulfillment orders with their first 20 lines, sized so that the query stays below the 1000-point cost limit Shopify puts on a single query); not configurable.
- **API version pinned in configuration**, default `2026-10`, the newest stable version listed on shopify.dev on 2026-12-31 (released 2026-10-01). Shopify retires a version after about a year: raise `api-version` (and this default) before then.
- **Throttling:** the wait is computed from `extensions.cost` (Shopify's documented way); Shopify's advice to wait at least a second is the lower bound. A throttle beyond `max-retry-wait` becomes the engine's job retry instead of a thread held inside a transaction.
- **`adjustInventory` requires an idempotency key and either `changeFromQuantity` or an explicit `skipCompare=true`**: Shopify requires the key and the compare quantity (with an explicit `null` as opt-out) since `2026-04`; making the opt-out explicit keeps a model from losing the compare by omission.
- **IDs:** global ids or the number alone, converted to the type the parameter names; a global id of another type fails before the call.
- **Errors:** user errors become `ShopifyApiException` with the first code (or `USER_ERROR`), listing the field paths, never the message; `NOT_FOUND` for a `null` record (guess: the queries answer `null` for an unknown id, as Shopify's reference shows for nullable lookups; not verified against a real shop).
- **Title** "Shopify connector" (the given title was "Shopify"), in the form of the sibling connectors' titles.
- **Long results:** the delegate's values pass through `delegate/LongText.java` (copied from the HubSpot connector of this repository, which copied it from the AI LLM connector, which ported it from CIB seven, see `NOTICE`).
- **Orders search:** without `read_all_orders`, Shopify returns only orders of the last 60 days; the connector does not detect that, the result is what Shopify returns.

### Sources

Endpoints, fields, limits and the webhook signature follow the Shopify documentation: [Admin GraphQL API](https://shopify.dev/docs/api/admin-graphql) ([`order`](https://shopify.dev/docs/api/admin-graphql/latest/queries/order), [`orders`](https://shopify.dev/docs/api/admin-graphql/latest/queries/orders), [`tagsAdd`](https://shopify.dev/docs/api/admin-graphql/latest/mutations/tagsAdd), [`inventoryAdjustQuantities`](https://shopify.dev/docs/api/admin-graphql/latest/mutations/inventoryAdjustQuantities), [`fulfillmentCreate`](https://shopify.dev/docs/api/admin-graphql/latest/mutations/fulfillmentCreate)), [rate limits](https://shopify.dev/docs/api/usage/limits), [API versioning](https://shopify.dev/docs/api/usage/versioning), [search syntax](https://shopify.dev/docs/api/usage/search-syntax) and [webhook delivery and verification](https://shopify.dev/docs/apps/build/webhooks). `delegate/LongText.java` is ported code (CIB seven, Apache-2.0, via the AI LLM and HubSpot connectors of this repository; see `NOTICE`); nothing else is. The n8n Shopify node was an idea source for the operation set only; no code was taken from it.

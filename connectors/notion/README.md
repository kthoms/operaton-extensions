# Notion connector

Creates and updates Notion pages, queries databases and appends blocks from BPMN processes through the Notion API, with an integration token, rate-limit handling and a pinned API version.

## When to use

Use it when a process has to keep Notion in step with its work: create a page in a team database when a case starts, set its status when the case is resolved, read a page, find the open pages of a database for a decision, or append a note to a page. It calls the [Notion API](https://developers.notion.com/reference/intro) (`/v1/pages`, `/v1/databases/<id>/query`, `/v1/blocks/<id>/children`) over HTTPS with the JDK HTTP client, so it needs no Notion SDK.

Not for: creating or changing databases, comments, users, file uploads or the search endpoint (use an HTTP connector for those), and listening for changes in Notion (the connector only calls out; use a Notion automation, webhook or integration that starts a process through Operaton's REST API or a message).

## Installation

Maven (embedded engine or Spring Boot). The connector needs the Operaton Connect plugin in the engine (`operaton-engine-plugin-connect`) for the `notion` connector id; the delegate works without it.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.notion</groupId>
  <artifactId>notion-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

**Plain engine**: register the plugin and describe the workspaces in code or in a Spring XML engine configuration (`operaton.cfg.xml`, a `map` of `NotionWorkspaceConfig` beans):

```java
NotionWorkspaceConfig support = new NotionWorkspaceConfig();
support.setToken(System.getenv("NOTION_TOKEN"));

NotionPlugin plugin = new NotionPlugin();
plugin.setWorkspaces(Map.of("support", support));
configuration.getProcessEnginePlugins().add(plugin);
```

**Spring Boot**: the starter registers the plugin, the registry and the delegate bean `notionDelegate` from the properties below. A missing or invalid workspace stops the application at startup.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.notion</groupId>
  <artifactId>notion-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      notion:
        default-workspace: support
        workspaces:
          support:
            token: ${NOTION_TOKEN}
```

**Shared engine / distribution**: put `notion-connector-VERSION.jar` into the engine's `lib/` folder and register the plugin in `bpm-platform.xml`. Plugin `<properties>` there are plain values and cannot describe the `workspaces` map, so register a small subclass of `NotionPlugin` whose constructor calls `setWorkspaces(...)` as in the code above (reading the token from the environment).

### Setting up Notion

Create an internal integration at https://www.notion.so/profile/integrations and copy its secret into the `token`. An integration sees only what is shared with it: open each database or page, "Connections", add the integration. Without that Notion answers `object_not_found`. A "workspace" in this connector is one integration token; configure several to reach several Notion workspaces or to separate permissions.

## Usage

One connector id, `notion`, and five operations selected by the parameter `operation`. The delegate `NotionDelegate` takes the same parameters as input parameters of the service task and writes the results as process variables.

| Operation | Parameters | Result |
|---|---|---|
| `createPage` | `databaseId`, `properties`, `propertyTypes`, `text`, `children`, `dedupeBy` | `pageId`, `url`, `archived`, `created`, `status` |
| `updatePage` | `pageId`, `properties`, `propertyTypes`, `archived` | `pageId`, `url`, `archived`, `status` |
| `getPage` | `pageId`, `fields` | `pageId`, `url`, `archived`, `page`, `pageJson`, `row`, `rowJson`, `status` |
| `queryDatabase` | `databaseId`, `filter`, `sorts`, `fields`, `maxRecords` | `results`, `resultsJson`, `resultCount`, `truncated`, `rows`, `rowsJson`, `status` |
| `appendBlocks` | `blockId` (a page id appends to the page), `text`, `children` | `blockCount`, `lastBlockId`, `status` |

Every operation also takes `workspace` (name of the configured workspace; the default workspace when absent) and `bpmnErrorCodes`, and every result has `ok` (`true`) and `operation`. `rows` and `rowsJson` are present when `fields` was given.

| Parameter | Meaning |
|---|---|
| `databaseId`, `pageId`, `blockId` | A Notion id: a UUID with or without dashes. |
| `properties` | A map (`operaton:map`) or JSON object text of property names to values. A value that is a map is a Notion [property value object](https://developers.notion.com/reference/page-property-values) and is sent as it is (`{"people":[{"id":"..."}]}`, `{"relation":[...]}`). Any other value is converted with the type `propertyTypes` names for it. |
| `propertyTypes` | A map of property name to Notion type for the plain values of `properties`: `title`, `rich_text`, `number`, `checkbox`, `select`, `status`, `multi_select`, `date`, `url`, `email`, `phone_number`. A plain value without a type fails the call, as does a type that is not in this list. `null` clears `number`, `select`, `status`, `date`, `url`, `email` and `phone_number`, and empties `title`, `rich_text` and `multi_select`. A `multi_select` takes a list or comma-separated names; a `date` takes ISO 8601 text, `Date`, `Instant`, `OffsetDateTime`, `ZonedDateTime` or `LocalDate`. A text longer than 2000 characters is split into several rich text objects (Notion's limit per object), up to 200000 characters. |
| `text` | A paragraph block: the text of a new page (`createPage`) or the text to append (`appendBlocks`). |
| `children` | A list or JSON array text of Notion [block objects](https://developers.notion.com/reference/block), sent as they are, after the `text` paragraph. At most 100 blocks per call (Notion's limit). |
| `dedupeBy` | `createPage` only: the name of a property of `properties` (plain value, type `title`, `rich_text`, `number`, `select`, `status`, `url`, `email`, `phone_number` or `checkbox`). The database is queried for a page whose property equals that value; if one exists it is returned with `created` = `false` and nothing is created. See "Repeats and retries". |
| `archived` | `updatePage` only: `true` moves the page to the trash, `false` restores it. |
| `fields` | List or comma-separated text of property names to flatten into `row` / `rows`: each row is `{"id":..,"url":..,"<property>": value}`. Supported types: `title` and `rich_text` (the plain text), `number`, `checkbox`, `select` and `status` (the option name), `multi_select` (a list of names), `date` (the start), `url`, `email`, `phone_number`, `created_time`, `last_edited_time`, `formula` (string, number, boolean, date). Another type fails the call that asks for it; read it from the full JSON instead. |
| `filter` | A map or JSON object text, a Notion [filter](https://developers.notion.com/reference/post-database-query-filter) (`{"property":"Status","status":{"equals":"Open"}}`), sent as it is. Values that come from process data are JSON string values of a map; they cannot change the filter's structure when you build the map in the model (`operaton:map`). When you build the JSON text with `${...}` inside it, escape values yourself. |
| `sorts` | A list or JSON array text of Notion [sorts](https://developers.notion.com/reference/post-database-query-sort). |
| `maxRecords` | At most this many pages are read (default 100, at most `max-query-records`); `truncated` says that more match. All answers of one query together may not exceed 32 MiB, else the call fails (see "Memory of a query"). |
| `bpmnErrorCodes` | List of failure kinds that become a BPMN error with that code: `VALIDATION_ERROR` (Notion `validation_error`), `OBJECT_NOT_FOUND` (`object_not_found`), `RESTRICTED_RESOURCE` (`restricted_resource`), `CONFLICT_ERROR` (`conflict_error`). Anything else (401 `unauthorized`, 429 `rate_limited`, 5xx, network, malformed requests) is an exception: the job retries and creates an incident. |

### Create a page, from a service task

```xml
<bpmn:serviceTask id="createPage" name="Create escalation page">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">createPage</operaton:inputParameter>
        <operaton:inputParameter name="databaseId">d9824bdc-8445-4327-be8b-5b47500af6ce</operaton:inputParameter>
        <operaton:inputParameter name="properties">
          <operaton:map>
            <operaton:entry key="Name">${title}</operaton:entry>
            <operaton:entry key="Ticket">${ticketId}</operaton:entry>
            <operaton:entry key="Severity">${severity}</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="propertyTypes">
          <operaton:map>
            <operaton:entry key="Name">title</operaton:entry>
            <operaton:entry key="Ticket">rich_text</operaton:entry>
            <operaton:entry key="Severity">select</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="text">${description}</operaton:inputParameter>
        <operaton:inputParameter name="dedupeBy">Ticket</operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorCodes">VALIDATION_ERROR,RESTRICTED_RESOURCE</operaton:inputParameter>
        <operaton:outputParameter name="pageId">${pageId}</operaton:outputParameter>
        <operaton:outputParameter name="pageUrl">${url}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>notion</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

### Query a database and use the result

```xml
<operaton:inputParameter name="operation">queryDatabase</operaton:inputParameter>
<operaton:inputParameter name="databaseId">d9824bdc-8445-4327-be8b-5b47500af6ce</operaton:inputParameter>
<operaton:inputParameter name="filter">
  <operaton:map>
    <operaton:entry key="property">Status</operaton:entry>
    <operaton:entry key="status"><operaton:map><operaton:entry key="equals">${status}</operaton:entry></operaton:map></operaton:entry>
  </operaton:map>
</operaton:inputParameter>
<operaton:inputParameter name="sorts">[{"property":"Estimate","direction":"ascending"}]</operaton:inputParameter>
<operaton:inputParameter name="fields">Name,Status,Estimate</operaton:inputParameter>
<operaton:inputParameter name="maxRecords">20</operaton:inputParameter>
<operaton:outputParameter name="openCount">${resultCount}</operaton:outputParameter>
<operaton:outputParameter name="openTasks">${S(rowsJson)}</operaton:outputParameter>
```

`rowsJson` is the flattened rows as JSON text, `resultsJson` the complete page objects. Map them with `${S(...)}` (Spin JSON), not as plain text, when they can be longer than the string variable limit (see below). `rows` and `results` are lists of maps, usable in expressions (`${rows[0].Name}`). A query is cut at `maxRecords` (`truncated` = `true`); it follows Notion's `next_cursor` until then, and fails instead of returning a partial result when Notion says there is more but sends no cursor.

### Repeats and retries

HTTP 429 (`rate_limited`) is repeated for every operation: Notion did not process the request, so nothing is duplicated. The wait is the `Retry-After` header (seconds or an HTTP date) or, without it, an exponential backoff with jitter; a wait longer than `max-retry-wait` fails the call at once, and so does a call still limited after `max-retries`. `getPage`, `queryDatabase` and `updatePage` (setting property values is idempotent) are also repeated after a 500, 502, 503 or 504. HTTP 529 (`service_overload`) is treated like 429 and repeated for every operation, as the Notion request limits say. Two answers are never repeated: a 429 whose `additional_data.rate_limit_reason` is `public_api_request_blocked` (the integration's API access is restricted; Notion says retrying won't help), and a `createPage` or `appendBlocks` answer that carries `additional_data.retry_guidance` (Notion says the change may have been saved; the exception message names `committed_resource_id` when Notion sends it), even with `retry-unsafe-operations`. `createPage` and `appendBlocks` are not repeated after other 5xx answers: Notion has no idempotency key, so a repeat after a lost answer could create a second page or append the blocks twice; `retry-unsafe-operations` opts in to both.

**Idempotency of `createPage` on a job retry.** When a create call fails with a server error or a network failure, the page may or may not exist, and the failed job runs again later. Name a property that identifies the case in `dedupeBy` (a ticket or order number kept in a text property): the retry first queries the database for a page with that value and returns it (`created` = `false`) instead of creating a second one. The check is a database query followed by a create, not an atomic operation: two concurrent creates for the same value can both succeed, and a page that Notion has just created can take a moment to show up in a query. Without `dedupeBy` a retried `createPage` creates another page. The same applies to a task that fails after the create call, for example because storing the result failed: see "String variable limit" for how the delegate avoids that case.

### Memory of a query

A query holds every page read as a map and once more as the JSON text `resultsJson`, and the delegate stores it as a variable. The answers of one query may together be at most 32 MiB; beyond that the call fails and says to add a filter or lower `maxRecords`. Plan about four times the answer size in heap during the call.

### As a delegate

```xml
<bpmn:serviceTask id="markDone" operaton:delegateExpression="${notionDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">updatePage</operaton:inputParameter>
      <operaton:inputParameter name="pageId">${pageId}</operaton:inputParameter>
      <operaton:inputParameter name="properties"><operaton:map><operaton:entry key="Status">Done</operaton:entry></operaton:map></operaton:inputParameter>
      <operaton:inputParameter name="propertyTypes"><operaton:map><operaton:entry key="Status">status</operaton:entry></operaton:map></operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The results become variables `<prefix><Name>` (default prefix `notion`: `notionOk`, `notionPageId`, `notionUrl`, `notionPageJson`, `notionResultsJson`, `notionResultCount`, ...), the prefix set by the input parameter `resultPrefix`. Maps and lists (`page`, `row`, `results`, `rows`) are not stored; use the `...Json` texts. Without Spring Boot instantiate the delegate by class name (`io.github.kthoms.operaton.connector.notion.delegate.NotionDelegate`); it finds the workspaces through the engine's `NotionPlugin`.

### String variable limit

A string variable is stored in a column of 2000 characters on Oracle and 4000 on other databases. The delegate stores a result text longer than `string-variable-limit` (default 2000, 1 to 4000) as an object value in the JSON data format, which reads back as the same string; that needs Spin JSON (`operaton-engine-plugin-spin`, `operaton-spin-dataformat-json-jackson`) in the engine and fails with an explanation without it. The connector maps results through your output parameters and cannot check that: map long texts with `${S(resultsJson)}` as above.

A write must not fail while storing its result, because the job would run again and repeat the write. The delegate therefore computes before the call the longest text a write's result can hold (`createPage` and `updatePage`: the page URL, which Notion documents without a maximum and which is assumed to fit 512 characters; `appendBlocks`: a block id of 36 characters). If that exceeds `string-variable-limit` and the engine has no JSON serializer, the write is refused before any request. With the default limit the writes need no Spin; with a limit below 512 they do. Reads are not refused: a read changes nothing, so a failure to store is harmless to repeat.

## Configuration

Properties of `operaton.extensions.connector.notion.*` (Spring Boot starter); the plugin's `defaultWorkspace` and `workspaces` (with the same property names as setters) take the same values.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the auto-configuration off (starter). |
| `default-workspace` | none | Workspace used when a call names none; optional when exactly one workspace is configured. |
| `workspaces.<name>.token` | required | The integration secret, sent as `Authorization: Bearer`. A secret: never logged, never part of a message or `toString()`. |
| `workspaces.<name>.base-url` | `https://api.notion.com` | The API base URL; https only, http for localhost (tests, fakes). Redirects are never followed. |
| `workspaces.<name>.notion-version` | `2022-06-28` | The `Notion-Version` header of every request, a date. The operations are written and tested against the default; a newer version may change request and answer shapes (for example `2025-09-03` moved database queries to data sources), so change it only after checking the Notion upgrade guides. |
| `workspaces.<name>.connect-timeout` | `10s` | Connect timeout. |
| `workspaces.<name>.request-timeout` | `20s` | Per request, the complete answer included. |
| `workspaces.<name>.max-retries` | `2` | Retries of HTTP 429 and (for the idempotent operations) 5xx; 0 to 10. |
| `workspaces.<name>.retry-delay` / `max-retry-wait` | `500ms` / `60s` | First backoff (doubling, with jitter) and the longest wait; a longer `Retry-After` fails the call at once. Notion's per-integration `Retry-After` is at most 60 seconds, the per-workspace one can be longer. |
| `workspaces.<name>.retry-unsafe-operations` | `false` | Also retry `createPage` and `appendBlocks` after a 500, 502, 503 or 504 (a page can be created twice, blocks appended twice); never after an answer with `retry_guidance`. |
| `workspaces.<name>.max-call-duration` | `240s` | The longest one operation may take, retries and pages included; must stay below `job-lock-time`. Validated at startup against the worst case of one request. |
| `workspaces.<name>.job-lock-time` | `5m` | The engine's job lock time (`lockTimeInMillis`); set it when you changed it. |
| `workspaces.<name>.page-size` | `100` | Pages per request (`page_size`) of a query, 1 to 100 (Notion's maximum). |
| `workspaces.<name>.max-query-records` | `1000` | Largest `maxRecords` a query may ask for, 1 to 100000 (all pages are held in memory, see "Memory of a query"). |
| `workspaces.<name>.string-variable-limit` | `2000` | Longest text the delegate stores as a string variable, 1 to 4000. |

Durations accept `PT20S` and `20s`. The token is configuration only. The connector is strict: a call parameter named `token`, `apiKey`, `password`, `secret`, `url`, `baseUrl`, `notionVersion`, `headers` ... or any parameter the operation does not know fails the task. The delegate reads all local variables of the task and ignores those that are not parameters (also these names): it never uses them.

Notion limits the average request rate of an integration to about three requests per second; the connector reacts to the 429 answers and does not throttle on its own, so many parallel jobs against one workspace spend their retries on waiting.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.0 | yes |
| 2.1 | yes |
| 2.2 | yes |

## Example

[`example/`](example/): a support escalation becomes a page in a Notion database (found by its ticket id first, so a repeated escalation or a job retry reuses the page), is resolved by a user task, marked done and gets the resolution appended. WireMock plays the Notion API.

## Development

```bash
cd connectors/notion   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl notion-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

Docker is needed for the example (PostgreSQL via Testcontainers). The tests of the artifact use a real embedded engine (H2) and WireMock with the documented request and answer shapes of the Notion API (page objects, list answers with `has_more` and `next_cursor`, the error object with `code`, `message` and `request_id`, `429` with `Retry-After`).

Design decisions (best guess, no maintainer asked):

- **One connector id with an operation parameter**, like the ServiceNow and Salesforce connectors of this repository, and one delegate. Five operations: `createPage`, `updatePage`, `getPage`, `queryDatabase`, `appendBlocks`. A "workspace" is one integration token.
- **API version pinned to `2022-06-28`** and configurable per workspace. It is not the newest version: Notion's versioning page (https://developers.notion.com/reference/versioning) lists `2025-09-03`, `2026-03-11` and `2026-12-01` after it, and states no plan to stop supporting older versions (the official JavaScript SDK v5 no longer supports `2022-06-28`, the API does). From `2025-09-03` on, databases are queried and used as parents through data sources, which this connector does not do yet. **Consequence on the pinned version:** once someone adds a second data source to a Notion database, `createPage` in that database, `queryDatabase` and the `dedupeBy` query fail for it (https://developers.notion.com/docs/upgrade-guide-2025-09-03); single-source databases keep working. The default is a decision to revisit when Notion retires the version or when multi-source databases must be supported.
- **Properties from process variables**: a plain value plus its type in `propertyTypes`, because the API cannot be asked the type of a property without an extra call and a guess would write wrong data. Maps are sent as given, so every property type stays reachable. Rich text is split at 2000 characters, the documented limit per object.
- **Results**: pages are returned complete (`results`, `resultsJson`) and, for the properties named in `fields`, flattened (`rows`, `rowsJson`), because the page JSON of a database with many properties is large and nested. Unsupported property types in `fields` fail loudly instead of becoming `null`.
- **Writes return ids and the URL, not the page JSON**, so that the longest text of a write result is known before the call (the string-variable rule above).
- **Idempotency**: no idempotency key exists in the Notion API. `dedupeBy` (query before create) is opt-in; `createPage` and `appendBlocks` are not retried after a 5xx; 429 always is. A rejected `dedupeBy` configuration (type not queryable, no plain value) fails before any request.
- **Errors**: Notion's `message` can quote page titles and property values and incident messages are stored in the engine database, so exception messages carry the call, the status and Notion's error `code` only; the message and `request_id` are on `NotionApiException.getError()`. Only `validation_error`, `object_not_found`, `restricted_resource` and `conflict_error` can become BPMN errors.
- **Limits checked before the call** because they are documented by Notion (https://developers.notion.com/reference/request-limits): 100 top-level blocks and 500 KB per request, 2000 characters per rich text object and 100 objects per property. The limit of 1000 block elements per request, nested children included, is left to Notion, which answers `validation_error`.
- No JSON library: the small `Json` reader and writer is copied from the ServiceNow connector (self-contained extensions share no code).

Known limitations: no data sources API (`2025-09-03`), so databases with more than one data source fail with the pinned version (see above); no comments, users, search or file uploads; `queryDatabase` does not use `filter_properties`, so every property of a page is read; cursor paging can skip or repeat pages when the database changes during a query; `dedupeBy` is not atomic; the page URL of a write result is assumed to fit 512 characters. The connector was developed against the documented API and tested against a stub that reproduces the documented shapes, not against a live Notion workspace.

Sources and attribution: written from scratch against the public Notion API reference (https://developers.notion.com/reference/intro). `delegate/LongText.java` is ported from CIB seven (Apache-2.0) via the AI LLM connector of this repository, see `NOTICE` and `origin.yml`. The structure follows the ServiceNow connector of this repository.

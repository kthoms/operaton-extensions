# RSS and Atom Feeds

Fetch RSS and Atom feeds in BPMN processes and return the entries newer than a marker, with conditional GET, size and entry caps, an allow-list of hosts and XXE-safe parsing.

## When to use

- A process must **react to what a website publishes**: a regulator's notices, a vendor's security advisories, a status page, the release feed of a library, a job board or a news feed. A timer start event polls the feed, the connector returns only the entries that are new since the last poll, and the process starts a review, a ticket or a notification per entry.
- A process reads a feed **on a schedule without downloading it again and again**: the connector sends the `ETag` and `Last-Modified` of the last poll (`If-None-Match`, `If-Modified-Since`), and a server that has nothing new answers `304 Not Modified`, which the connector returns as `notModified = true` with no entries.
- The feed is **RSS (0.9x, 1.0, 2.0) or Atom 1.0** (RFC 4287): ROME reads them all and the connector maps every entry to the same flat map (`id`, `title`, `link`, `published`, `updated`, `author`, `summary`, `categories`).

**Transactions and retries.** The connector only reads: it changes nothing outside the engine, so there is no external effect that an engine rollback would fail to undo. A failed or retried job reads the feed again (at-least-once reading), which is safe: the same marker returns the same entries. What the process does with the entries is the process's own business; make a step that acts on an entry idempotent (the [example](example/) starts a review only if none exists for the entry's id). Details: [Behaviour worth knowing](#behaviour-worth-knowing).

Not for: feeds behind a login (no credentials are sent: the connector reads public feeds only); publishing or writing feeds; WebSub/PubSubHubbub push subscriptions (polling only); podcast enclosures, media extensions and the full HTML content of an entry (`content:encoded` and Atom `content` are not mapped: `summary` is the entry's description or summary); JSON Feed.

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Order | Entries are returned **oldest first**, so a multi-instance over `entries` handles them in publication order. Without a marker every entry of the feed is returned. |
| Markers | `sinceId` returns the entries **above** that id in the feed (feeds list the newest first); `nextSinceId` is the id of the newest returned entry and is the `sinceId` of the next poll. An entry's id is its `guid` (RSS) or `id` (Atom), else its `link`. If the marker is **no longer in the feed** (it scrolled out), every entry is returned, `markerFound` is `false` and the connector logs a warning: entries may have been missed between two polls. `sinceDate` returns the entries dated **strictly after** it (the `published` date, else `updated`); `nextSinceDate` is the newest date of the returned entries. A feed entry without an id (for `sinceId`) or without a date (for `sinceDate`) fails the call, naming the entry's position. |
| Conditional GET | `etag` and `lastModified` (the outputs of the last call) are sent as `If-None-Match` and `If-Modified-Since`. On `304 Not Modified` the result has `notModified = true`, no entries, the markers of the call echoed as `nextSinceId`/`nextSinceDate`, and the validators of the answer (or, where the answer has none, the ones that were sent). A `304` to a call without validators fails. |
| Limits | A feed larger than `max-feed-size` or with more entries than `max-entries` **fails the call; nothing is truncated**. `maxResults` (a call input, at most `max-entries`) returns only the oldest new entries, sets `hasMore = true` and a marker for the next call; with `sinceDate` it never splits entries of the same date, and fails when more than `maxResults` entries share the oldest date. |
| Security | Downloads go only to the hosts of `allowed-hosts` (host and port), over https (`http` only with `allow-insecure-http`), never with user info in the URL, and never to a host whose name resolves to an internal address (loopback, private, link-local, metadata, documentation, benchmarking and reserved ranges, also inside IPv6 transition addresses) unless `allowed-hosts` names it as an IPv4 address or as `localhost`. The name is resolved once and the connection goes to exactly the checked addresses, so a DNS answer cannot change in between (no DNS rebinding). The server's certificate is verified against the JVM's trust store and the host name. Up to 3 redirects are followed, each checked again against the same rules; a redirect from https to another scheme is refused. A feed with a `DOCTYPE` is refused (no DTD and no entity is ever read: XXE and entity-expansion protection), and so are elements nested deeper than 64 levels. The `request-timeout` bounds the whole download, redirects and body included. |
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident, or the engine call fails and rolls back. There is no BPMN error. Messages name the parameter and the host, **never the path or query of a URL and never content of the feed**; a parser failure is reported by the library's exception class and the line number, and the chained cause keeps the class and stack frames only (the logger `io.github.kthoms.operaton.connector.rss` at `DEBUG` names the class of the original failure). A download can fail for a transient reason (a timeout, an HTTP 5xx or 429, a dropped connection): give a polling task `operaton:asyncBefore="true"` and `<operaton:failedJobRetryTimeCycle>R3/PT1M</operaton:failedJobRetryTimeCycle>`, or poll from a timer start event, whose job is retried by the job executor. |
| Output | `entries` is a list of maps with `String` values (and `categories`, a list of `String`), stored by the engine as an object variable in the Java serialization format (works with the default engine configuration). A key the entry does not have is absent from its map, not `null`; `categories` is always present. Dates are ISO-8601 instants in UTC (`2026-03-03T09:00:00Z`). |
| Markers and validators | An entry id, `ETag` or `Last-Modified` longer than the shorter of 2048 characters and `string-variable-limit` fails the call (the entry is named by its position), and so does an `ETag` or `Last-Modified` with characters outside visible ASCII: such a value could not be passed back on the next call, so every later poll would fail. Only the returned entries are checked. |
| Text outputs | On the connector, a text output (`feedTitle`, `feedLink`, ...) longer than `string-variable-limit` fails the call, because an output mapping would store it as a string variable the database cannot hold; the delegate stores such text as a JSON object value instead. |
| HTML in entries | `title` and `summary` are untrusted text of the feed's publisher, taken as they are, and may contain HTML (`summary` especially). **Escape them before you show them in a web page, a task form or an e-mail**; treat them as untrusted input from the feed's publisher. |
| Idempotency | The connector only reads. A retried task reads the feed again and returns the same entries for the same marker. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.rss</groupId>
  <artifactId>rss-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Replace `VERSION` with the version you install (the latest release is in the catalog and on Maven Central).

Register the plugin next to the connect plugin (the order does not matter). It validates the settings at startup, makes the `rss-fetch` connector use them and exposes the `rss` delegate bean:

```java
RssPlugin rss = new RssPlugin();
rss.setAllowedHosts("www.regulator.example,*.status.example.com,feeds.example.net:8443");   // downloads are off without this
rss.setMaxFeedBytes(2 * 1024 * 1024);
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(rss);
```

Without the plugin the `rss-fetch` connector still works with the default settings (no host allowed, so no download) and logs a warning once; the delegate needs the plugin. The Operaton Connect registry keeps one connector instance per JVM, but the connector looks up the plugin of the engine that runs the call, so **every engine of a JVM keeps its own settings**.

The delegate stores a text output longer than `string-variable-limit` (a very long feed title or link) as a JSON object value, which needs Spin JSON in the engine (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`); without it that one case fails with an explanation. Nothing else needs Spin.

Spring Boot: the starter configures everything from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.rss</groupId>
  <artifactId>rss-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Shared engine or distribution: put `rss-connector` and its dependencies (`rome`, `rome-utils`, `jdom2`, `httpclient5`, `httpcore5`, `httpcore5-h2`, `slf4j-api`) into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and register the plugin in `bpm-platform.xml`. The connector takes no credentials, so every setting can be a plugin property:

```xml
<plugin>
  <class>io.github.kthoms.operaton.connector.rss.RssPlugin</class>
  <properties>
    <property name="allowedHosts">www.regulator.example,*.status.example.com</property>
    <property name="maxFeedBytes">2097152</property>
    <property name="requestTimeoutMillis">20000</property>
  </properties>
</plugin>
```

`PluginConfigurationTest` runs an embedded engine with a plugin configured through these setters only.

**Closing.** The plugin owns the feed service it creates and the executor threads of its HTTP client (daemon threads). Call `rss.close()` after `engine.close()` where an engine is closed and the JVM keeps running (tests, redeployments); the Spring Boot starter closes the plugin with the application context. Closing is idempotent, and a closed plugin refuses use with an `IllegalStateException`.

## Usage

Connector (`operaton:connector`, id `rss-fetch`):

```xml
<bpmn:serviceTask id="readFeed" name="Read the new notices">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="url">https://www.regulator.example/notices/feed.xml</operaton:inputParameter>
        <operaton:inputParameter name="sinceId">${sinceId}</operaton:inputParameter>
        <operaton:inputParameter name="etag">${etag}</operaton:inputParameter>
        <operaton:inputParameter name="lastModified">${lastModified}</operaton:inputParameter>
        <operaton:outputParameter name="notices">${entries}</operaton:outputParameter>
        <operaton:outputParameter name="sinceId">${nextSinceId}</operaton:outputParameter>
        <operaton:outputParameter name="etag">${etag}</operaton:outputParameter>
        <operaton:outputParameter name="lastModified">${lastModified}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>rss-fetch</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

On the first call `sinceId`, `etag` and `lastModified` are `null` and every entry is returned (the variables must exist with the value `null`: the expressions `${sinceId}` fail on an unset variable, so initialise them as the [example](example/) does); keep the outputs (in the process, or wherever the next poll reads them, as the [example](example/) does) and pass them to the next call.

Delegate (`operaton:delegateExpression="${rss}"`): the same parameters as local input parameters of the service task; the outputs are set as local variables named `rss` + the output name with a capital (`rssEntries`, `rssEntryCount`, `rssNotModified`, `rssHasMore`, `rssMarkerFound`, `rssNextSinceId`, `rssNextSinceDate`, `rssEtag`, `rssLastModified`, `rssFeedTitle`, `rssFeedLink`, `rssFeedType`), which output parameters map into the process:

```xml
<bpmn:serviceTask id="readFeed" name="Read the new standards" operaton:delegateExpression="${rss}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="url">https://standards.example.org/updates.atom</operaton:inputParameter>
      <operaton:inputParameter name="sinceDate">${lastSeen}</operaton:inputParameter>
      <operaton:outputParameter name="updates">${rssEntries}</operaton:outputParameter>
      <operaton:outputParameter name="lastSeen">${rssNextSinceDate}</operaton:outputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The connector fails on any parameter it does not know. The delegate reads only the parameters of the table below that the task declares as input parameters: a local variable the task does not declare (for example one an execution listener set, even one named `sinceId`) is ignored, but a declared input that is no parameter (a typo such as `sinceID`) fails the task; a declared input named like a credential (`password`, `token`, `apiKey`, ...) fails the task without quoting its value, because the connector takes no credentials (for a task without `inputOutput`, every local named like a credential fails it). From Java code (a Spring bean, a test), the starter's `FeedService` bean (or `RssPlugin.getService()`) reads a feed with the same settings: `service.fetch(new FetchRequest(url, sinceId, null, etag, lastModified, null))`.

### Parameters

The connector and the delegate take the same parameters; the delegate has no parameter of its own (its output names are fixed, see above).

| Parameter | Type | Required | Default | Meaning |
|---|---|---|---|---|
| `url` | text | yes | none | The feed address: `https` (`http` only with `allow-insecure-http`), on `allowed-hosts`, no user info. |
| `sinceId` | text | no | none: every entry | Return the entries above the entry with this id. Excludes `sinceDate`. |
| `sinceDate` | ISO-8601 date-time with offset or `Z`, `Date`, `Instant`, `OffsetDateTime`, `ZonedDateTime` | no | none: every entry | Return the entries dated strictly after it. Excludes `sinceId`. A text without an offset fails. |
| `etag` | text | no | none: no `If-None-Match` | The `etag` output of the last call, sent as `If-None-Match`. |
| `lastModified` | text | no | none: no `If-Modified-Since` | The `lastModified` output of the last call, sent as `If-Modified-Since`. |
| `maxResults` | integer (or its text) | no | none: every new entry | At most this many entries (the oldest new ones), 1 to `max-entries`. |

`sinceId`, `etag` and `lastModified` take at most 2048 characters and no control characters (a line break in `etag` cannot inject a header); `etag` and `lastModified` take only visible ASCII characters and spaces, as an HTTP header value must. `url` has no length limit of its own; it is checked against `allowed-hosts`. The ids and validators the connector returns are bounded by the shorter of 2048 and `string-variable-limit` (see [Behaviour worth knowing](#behaviour-worth-knowing)), so they can always be passed back. Any other parameter fails the call.

### Outputs

| Output | Type | Meaning |
|---|---|---|
| `entries` | list of maps | The new entries, oldest first (empty when `notModified`). |
| `entryCount` | integer | The number of `entries`. |
| `notModified` | boolean | The server answered `304 Not Modified`. |
| `hasMore` | boolean | `maxResults` left new entries out; the next call with `nextSinceId`/`nextSinceDate` returns them. |
| `markerFound` | boolean or null | With `sinceId`: whether the marker was in the feed. `null` without `sinceId` and when `notModified`. |
| `nextSinceId` | text or null | The id of the newest returned entry, else the `sinceId` of the call. |
| `nextSinceDate` | text or null | The newest date of the returned entries, else the `sinceDate` of the call (ISO-8601, UTC). |
| `etag`, `lastModified` | text or null | The validators of the answer, for the next call. `null` when `hasMore` is true: a page that left entries out must be followed by an unconditional call, or an unchanged feed would answer 304 and the rest would never be read. Validators are sent only to the host they came from, never to a redirect target of another origin. |
| `feedTitle`, `feedLink` | text or null | The feed's title and link (`null` when `notModified`). |
| `feedType` | text or null | ROME's name of the format, such as `rss_2.0` or `atom_1.0` (`null` when `notModified`). |

Each entry map has `id`, `title`, `link`, `published`, `updated`, `author`, `summary` (each only when the entry has it) and `categories` (a list, possibly empty).

## Configuration

Spring Boot properties under `operaton.extensions.connector.rss`; the plugin has a setter of the same meaning for each (`setMaxFeedBytes`, `setMaxEntries`, `setConnectTimeoutMillis`, `setRequestTimeoutMillis`, `setAllowedHosts` (comma-separated text), `setAllowInsecureHttp`, `setStringVariableLimit`, `setRegisterDelegateBean`). The plugin validates its configuration when the engine starts (an out-of-range value or a malformed host pattern stops the start) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `max-feed-size` | data size | `5MB` | Largest feed that is read; at most 64 MB (a bound on the memory one call can take). A larger one fails the call. |
| `max-entries` | integer | `1000` | Largest number of entries of a feed; at most `10000`. A feed with more fails the call. |
| `connect-timeout` | duration | `10s` | Longest wait for a connection to a feed server; 1 ms to 10 minutes. |
| `request-timeout` | duration | `30s` | Longest a download takes, from the request to the last byte of the body, redirects included; 1 ms to 10 minutes. |
| `allowed-hosts` | list of text | empty | Hosts a download may call: exact names or `*.suffix` (the suffix needs two labels: `*.example.com` yes, `*.com` no), each with an optional `:port`. **Without a port only the default port of the scheme is allowed (443 for https, 80 for http)**; with a port, only that port. Empty: downloads are off. |
| `allow-insecure-http` | boolean | `false` | Whether `http` URLs are accepted next to `https`. The connector logs a warning at startup when it is on. |
| `string-variable-limit` | integer | `2000` | Longest text the delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value. The default is the width of the text column of a string variable on Oracle (2000 characters); other databases hold 4000, so raise it only there. |

Plugin only: `registerDelegateBean` (default `true`) exposes the delegate as the expression bean `rss` through the engine's beans map; the starter sets it to `false` and registers the bean in the Spring context instead. There are no secrets to configure.

### Memory

A feed is held in memory per call, as bytes (at most `max-feed-size`) and as ROME's object tree (at most `max-entries` entries), and several job executor threads can run at once. Plan for about ten times `max-feed-size` per concurrent call (not measured), and lower `max-feed-size` and `max-entries` to what your largest legitimate feed needs: most feeds are well below 1 MB and 100 entries.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run on an embedded engine (H2) on each minor, with ROME 2.2.0. The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): a regulatory watch. A timer start event polls a regulator's notice feed every five minutes, reads only the notices published since the last poll (conditionally: an unchanged feed is a `304` with nothing to do) and starts a review per new notice for the compliance team, keeping the marker between polls in the history of the last poll.

## Development

```bash
cd connectors/rss          # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                          # needs Docker for the example's integration test
./mvnw -B -pl rss-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The tests of `rss-connector` need no container: they read feeds from a WireMock server on a dynamic port (`FeedServiceTest`, `ConditionalGetTest`, `FeedSecurityTest`) and run the connector and the delegate on an embedded engine (H2: `ProcessTest`, `StringVariableLimitEngineTest`, `NoPluginEngineTest`, `PluginConfigurationTest`, `PluginLifecycleTest`). The starter has a binding test per property and an engine-backed test (`StarterEngineTest`, a Spring Boot application with the Operaton engine). The example's integration test runs the polling process against PostgreSQL (Testcontainers) with the feed server played by WireMock.

**Tested against:** a real HTTP server (WireMock 3.13.2, in-process) serving RSS 2.0 and Atom 1.0 documents written in the shapes the specifications describe, with `ETag`, `Last-Modified` and `304` answers, redirects, a slow body and error statuses. A feed is a static document on a web server, so there is no vendor API or service to run in a container (TEST-6: WireMock is the web server here, not a stand-in for an API). Feeds of particular producers (WordPress, Medium, GitHub releases) are not recorded; their shapes are covered by the generic RSS 2.0 and Atom fixtures. The example's engine runs on PostgreSQL (Testcontainers, `postgres:17-alpine`).

Design notes and best-guess decisions:

- **One connector id `rss-fetch`** (CODE-7: `<name>-<operation>`), one delegate bean `rss`, the starter's property prefix `operaton.extensions.connector.rss`.
- **Why `url` is a call input.** A feed address carries no credentials (user info is refused and nothing is sent for authentication), it must be on `allowed-hosts` (host and port) and be `https`, so a process can only call hosts the operator named, and which public feed to read is legitimately process data. This deviates from CFG-12's configured endpoint; the allow-list is the control. Empty `allowed-hosts` switches downloads off.
- **Redirects** are followed up to 3 times (the HTTP client follows none itself), each target checked against the allow-list and the internal-address rule before it is called, and the validators (`If-None-Match`, `If-Modified-Since`) are sent again only to a target of the same origin (scheme, host, port), never to another one (a `304` from such a target is refused); https to another scheme is refused. Only the host of a `Location` is ever logged.
- **Limits fail, nothing is truncated**, like the other connectors: a silently shortened feed would lose entries without anyone noticing. `maxResults` is the explicit opt-in for paging, with `hasMore` and a marker that resumes where it stopped; in date mode it never cuts between entries of the same date (the next call, strictly after that date, would skip the rest).
- **Marker semantics.** `sinceId` is positional, because feeds list the newest entry first and RSS dates are often missing or wrong. A marker that scrolled out returns everything with `markerFound = false` instead of failing, because failing would stop the polling for good while returning everything only repeats entries (the example's review start is idempotent by business key). `sinceDate` is strictly after and uses `published`, else `updated`, so a re-dated Atom entry (an `updated` without `published`) comes again.
- **XML hardening.** ROME 2.2.0 refuses a `DOCTYPE` by default and turns off external entities and external DTD loading in its SAX builder; the connector sets `allowDoctypes = false` explicitly and adds a SAX filter that refuses elements nested deeper than 64 levels (SEC-10). Tests prove that a feed with an external file or http entity is refused without reading the file or calling the URL, that an entity-expansion bomb is refused, and that the HTML entities of real feeds (`&eacute;`, `&nbsp;`, which ROME's XML healer turns into characters without a DTD) are still read.
- **Internal addresses, resolved once.** Downloads use Apache HttpClient 5, whose connection manager resolves host names only through the connector's resolver: it resolves the name once, refuses the call when any address is internal (IPv4: 0/8, 10/8, 100.64/10, 127/8, 169.254/16 with the metadata address, 172.16/12, 192.0.0/24, 192.0.2/24, 192.168/16, 198.18/15, 198.51.100/24, 203.0.113/24, 224/4, 240/4; IPv6: unspecified, loopback, 100::/64, 2001:db8::/32, fc00::/7, fe80::/10, fec0::/10, ff00::/8 and the local-use NAT64 prefix 64:ff9b:1::/48; the IPv4 address inside IPv4-mapped, IPv4-compatible, NAT64 64:ff9b::/96, 6to4 2002::/16 and Teredo 2001::/32 addresses (server and client) is judged by the IPv4 rules), and the client connects to exactly the addresses it returned. The check and the connection therefore use the same DNS answer: DNS rebinding between the two is not possible (tested with a resolver stub that points an allowed name at 127.0.0.1: one lookup, no request). A host that `allowed-hosts` names as an IPv4 address or as `localhost` is the configured exception. The host policy started as a copy of the iCalendar connector's (without `webcal`); the extensions share no code. TLS keeps HttpClient's defaults: the JVM's trust store, host name verification and SNI (tested: a self-signed certificate is refused). **No proxy is used**: a proxy would resolve the name itself, past the check, so the connector connects directly and ignores the JVM's proxy settings. An engine that can leave its network only through a proxy cannot use this connector; allow it direct egress to the listed hosts.
- **Messages hide URLs and content.** Only the host appears in a message; an exception chained from ROME or JDOM is a copy with the class name and stack frames only, because their messages can quote feed content.
- **Text output.** The connector cannot store a long text as JSON (a connector response is not a process variable, and the type of a JSON object value does not survive an output mapping expression), so a text output over `string-variable-limit` fails the connector call, naming the output; the delegate stores such text as a JSON object value (CFG-9). Markers and validators are bounded by the shorter of 2048 and `string-variable-limit`, so they always fit a string variable and can always be passed back. The code that does it is a copy of the `LongText` class of the iCalendar connector, ported originally from CIB seven (Apache-2.0); see `NOTICE` and `origin.yml`. `entries` is an object variable (a list of maps) in both cases.
- **Ported code.** The only ported code is `LongText`, copied from `connectors/ical` of this repository, which carries the port from CIB seven `connect/ai-agent` (Apache-2.0); attribution in [`NOTICE`](NOTICE), the root `NOTICE` and [`origin.yml`](origin.yml). Everything else is new.
- **Library and licenses.** Apache HttpClient 5.6.5 with HttpCore 5.4.4 (Apache-2.0; the versions Spring Boot 4.2 manages) downloads the feeds. ROME 2.2.0 (Apache-2.0) parses them; it brings `rome-utils` (Apache-2.0) and **JDOM 2.0.6.1, under the JDOM license**, an Apache-1.1-style permissive license without the acknowledgment requirement (GitHub reports `NOASSERTION`). The maintainer approved it as an unmodified binary dependency (2026-12-31; see `docs/conventions/licensing-and-attribution.md`); its conditions (keep the copyright notice and disclaimer, do not use the name "JDOM" for endorsement or as a product name) are met by the extension's `NOTICE`. ROME cannot run without JDOM. No code was copied from ROME or JDOM.
- **Engine-internal API.** The connector uses `Context.getProcessEngineConfiguration()` (to find the plugin of the running engine), `CompositeProcessEnginePlugin` (to find the plugin inside the plugin list Spring Boot builds), `ProcessEngineConfigurationImpl` (`getBeans`, `setBeans`, `getProcessEnginePlugins`) and `AbstractProcessEnginePlugin`, as the other connectors of this repository do. The tests exercise all of them on every verified minor.
- **Known limitations and their mitigations.**
  - No authentication. Mitigation: read private feeds through a gateway the engine may reach, or with your own code; the connector refuses user info in a URL instead of sending it.
  - Entry content (`content:encoded`, Atom `content`), enclosures and extension modules are not mapped. Mitigation: `link` points to the full entry; read it with an HTTP connector.
  - No proxy support (a proxy would resolve the host past the address check). Mitigation: give the engine direct egress to the hosts of `allowed-hosts` only.
  - A feed whose entries have neither id nor link cannot be read with `sinceId`. Mitigation: the call fails naming the entry; use `sinceDate` for such a feed.

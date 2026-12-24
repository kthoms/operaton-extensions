# iCalendar connector

Create and parse iCalendar (RFC 5545) events and invitations, expand recurrences, compute free and busy times and fetch calendars from URLs in BPMN processes.

## When to use

- A process must **send a meeting invitation or a cancellation** (`METHOD:REQUEST` and `METHOD:CANCEL` of RFC 5546) or publish an event as a `.ics` file, built from process variables and delivered as a file variable that a mail, chat or portal step attaches. Times, time zone, attendees, a recurrence rule and exception dates are parameters; the connector writes the file with its time zone definition, so Outlook, Google Calendar and Apple Calendar read it the way it was meant.
- A process receives or downloads a **calendar file** (an invitation reply, an exported team calendar, a public holiday feed) and needs its events as process data: a list of maps with times already rendered in the zone the process works in.
- A process must know **when something happens or when somebody is free**: the occurrences of a recurring event in a window (a weekly stand-up, a monthly maintenance window with exceptions), or the busy and free intervals of a calendar inside working hours.
- A calendar is published at a **secret address** (a "subscribe" or "export" URL of a calendar service, `webcal://`) and the process reads it on a schedule.

Not for: talking to a calendar *server* (CalDAV `REPORT`/`PUT`, Microsoft Graph, Google Calendar API: use their connectors; this one does not implement CalDAV, see [Design notes](#development)); sending the invitation (it produces the file, a mail or chat step delivers it); reading attendee replies from a mailbox; to-do items, journals and alarms (they are ignored when reading and never written); free/busy *requests* (`VFREEBUSY` components are not produced or read: free and busy times are computed from events); calendars with credentials (a download carries no authentication, so it is for addresses that are secret by themselves or public).

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident, or the engine call fails and rolls back. There is no BPMN error. Messages name the parameter, the event (by UID) and the host. **Messages never contain calendar content, and never the path or query of a URL** (a calendar address often carries a secret token); a parser failure is reported by the library's exception class and, where known, the line number, and the stack trace keeps frames but neither message nor causes. The failures are deterministic (the same file fails again), so a retry only repeats them: give such a task a retry cycle of `R1`. |
| Times | A **date** (`2026-03-05`) is an all-day value, or, as the start of a window, midnight in `timeZone`. A date-time with an offset (`2026-03-05T09:00:00+01:00`, `...Z`) is an instant. A date-time without offset (`2026-03-05T09:00:00`) is read in `timeZone` (default UTC); `CREATE_EVENT` requires `timeZone` for it. Parameters also accept `java.util.Date`, `Instant`, `OffsetDateTime`, `ZonedDateTime`, `LocalDate`, `LocalDateTime` and `Calendar`. Results are `yyyy-MM-dd'T'HH:mm:ssXXX` in `timeZone` (default UTC, written `Z`), and plain `yyyy-MM-dd` for all-day values. The default time zone of the JVM is never used. Fractions of a second are dropped. |
| Recurrence | RRULE, RDATE, EXRULE, EXDATE and `RECURRENCE-ID` overrides are expanded in the time zone of the event, so a weekly 09:00 meeting stays at 09:00 local time across a daylight-saving change (the offset in the result changes). A `RECURRENCE-ID` replaces that occurrence of its master event; an override or master with `STATUS:CANCELLED` is dropped. `RANGE=THISANDFUTURE` is not supported and fails the call instead of being misread. A rule without `COUNT` or `UNTIL` is cut by the window. |
| Windows | A window is half-open: `[from, to)`. An occurrence is in it when it overlaps it (it started before `from` and is still running at `from` counts; one that starts exactly at `to` does not). A window longer than `max-window-days` fails; so does a result with more than `max-occurrences` occurrences, **before** the engine builds them (an adversarial `FREQ=SECONDLY` fails in milliseconds). |
| Free and busy | Busy time is the union of the occurrences in the window, clipped to it, overlapping and touching intervals merged. Events with `TRANSP:TRANSPARENT` ("free") and `STATUS:CANCELLED` and events of zero length do not block time. All-day events block the whole day. Free time is the rest of the window, optionally limited to working days and hours in `timeZone` and to gaps of at least `minimumFreeDuration`. |
| Output | Lists of maps with `String`, `Integer`, `Long` and `Boolean` values only, stored by the engine as an object variable in the Java serialization format (works with the default engine configuration). A key that the calendar does not have is absent from the map, not `null`. |
| Effects | No operation has an effect on an external system that a retry would repeat (the download is a read), so there is no confirmed-effect case: every failure fails the task, and no result variable is left unset after success. |
| Idempotency | No operation changes anything outside the process; `FETCH` and a `url` source only read. A retried task is safe. `CREATE_EVENT` without `uid` makes a new random UID per call: give a `uid` (for example one derived from the business key) so a retried or repeated task produces the same event for the recipients. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.ical</groupId>
  <artifactId>ical-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin next to the connect plugin (the order does not matter). It validates the settings at startup, makes the `ical` connector use them and exposes the `ical` delegate bean:

```java
IcalConnectorPlugin ical = new IcalConnectorPlugin();
ical.setAllowedHosts("calendar.example.com,*.cal.example.org");   // downloads are off without this
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(ical);
```

Without the plugin the `ical` connector still works with the default settings (no downloads) and logs a warning once; the delegate needs the plugin. The Operaton Connect registry keeps one connector instance per JVM, but the connector looks up the plugin of the engine that runs the call, so **every engine of a JVM keeps its own settings**.

The delegate stores a result text longer than `string-variable-limit` (the `text` output, see below) as a JSON object value, which needs Spin JSON in the engine (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`); without it that one case fails with an explanation. Nothing else needs Spin.

Spring Boot: the starter configures everything from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.ical</groupId>
  <artifactId>ical-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Shared engine or distribution: put `ical-connector` and its dependencies (`ical4j`, `commons-lang3`, `commons-codec`, `threeten-extra`, `slf4j-api`) into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and add the plugin to `bpm-platform.xml` (a `ProcessEnginePlugin` entry with class `io.github.kthoms.operaton.connector.ical.IcalConnectorPlugin`). Every plugin property is a text, `int`, `long` or `boolean` setter (the host list is one comma-separated text), so `bpm-platform.xml` can express all of them and no plugin subclass is needed:

```xml
<plugin>
  <class>io.github.kthoms.operaton.connector.ical.IcalConnectorPlugin</class>
  <properties>
    <property name="allowedHosts">calendar.example.com,*.cal.example.org</property>
    <property name="requestTimeoutMillis">20000</property>
  </properties>
</plugin>
```

## Usage

One connector id `ical` with an `operation` parameter (see [Development](#development) for why). The delegate `${ical}` takes the same parameters as input parameters of the service task and returns its outputs as local variables named `ical` plus the capitalized output name: `icalDocument`, `icalUid`, `icalMethod`, `icalSize`, `icalText`, `icalEvents`, `icalEventCount`, `icalOccurrences`, `icalOccurrenceCount`, `icalBusy`, `icalFree`, `icalBusyMinutes`, `icalFreeMinutes`. (Do not name a process variable `ical`: it would shadow the delegate bean in expressions.)

### Create an invitation (`CREATE_EVENT`)

```xml
<serviceTask id="createInvitation" name="Create the invitation">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">CREATE_EVENT</operaton:inputParameter>
        <operaton:inputParameter name="method">REQUEST</operaton:inputParameter>
        <operaton:inputParameter name="summary">${meetingTitle}</operaton:inputParameter>
        <operaton:inputParameter name="start">${slotStart}</operaton:inputParameter>
        <operaton:inputParameter name="duration">PT1H</operaton:inputParameter>
        <operaton:inputParameter name="timeZone">Europe/Berlin</operaton:inputParameter>
        <operaton:inputParameter name="organizer">alice@example.com</operaton:inputParameter>
        <operaton:inputParameter name="attendees">${attendees}</operaton:inputParameter>
        <operaton:inputParameter name="uid">${businessKey}@example.com</operaton:inputParameter>
        <operaton:inputParameter name="resultVariable">invitation</operaton:inputParameter>
        <operaton:outputParameter name="invitationUid">${uid}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>ical</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

- **Time.** A date `start` makes an all-day event; its `end` is the day *after* the last day (RFC 5545), default one day; `duration` must then be whole days (`P2D`). A timed event needs `end` or `duration`, not both. A `start` without offset needs `timeZone`; an instant or offset time without `timeZone` is written in UTC (`Z`). A `timeZone` must be a region (`Europe/Berlin`), not a fixed offset, because the file carries the region's time zone definition (VTIMEZONE, from the iCal4j registry, without a download URL) and its daylight-saving rules.
- **Methods.** `PUBLISH` (default) is an event without attendees. `REQUEST` and `CANCEL` need `organizer` (an e-mail address) and `attendees`. A list of addresses, a comma-separated string, or a list of maps with the keys `email`, `name`, `role` (`CHAIR`, `REQ-PARTICIPANT` (default), `OPT-PARTICIPANT`, `NON-PARTICIPANT`) and `rsvp`. A `REQUEST` asks every attendee for an answer (`PARTSTAT=NEEDS-ACTION`, `RSVP` as given, default `TRUE`). `CANCEL` needs the `uid` of the event to cancel and a `sequence` higher than the last one sent for it (RFC 5546), and writes `STATUS:CANCELLED`. To **update** an event send a `REQUEST` with the same `uid` and a higher `sequence`.
- **Recurrence.** `recurrence` is an RRULE value (`FREQ=WEEKLY;BYDAY=MO;COUNT=10`), `exceptionDates` the occurrences that do not take place (dates or date-times of the same kind as `start`).
- **Text.** Line breaks in `description` and `location` are content and are escaped; a control character, or any line break in `summary`, `uid` or a name, fails the call, so a value from outside the process cannot add properties or attendees to the file.

### Parse, expand and free/busy

```xml
<operaton:inputParameter name="operation">EXPAND</operaton:inputParameter>
<operaton:inputParameter name="documentVariable">teamCalendar</operaton:inputParameter>
<operaton:inputParameter name="from">2026-03-01</operaton:inputParameter>
<operaton:inputParameter name="to">2026-04-01</operaton:inputParameter>
<operaton:inputParameter name="timeZone">Europe/Berlin</operaton:inputParameter>
<operaton:outputParameter name="meetings">${occurrences}</operaton:outputParameter>
```

```xml
<operaton:inputParameter name="operation">FREE_BUSY</operaton:inputParameter>
<operaton:inputParameter name="url">${calendarUrl}</operaton:inputParameter>
<operaton:inputParameter name="from">${windowStart}</operaton:inputParameter>
<operaton:inputParameter name="to">${windowEnd}</operaton:inputParameter>
<operaton:inputParameter name="workdayStart">09:00</operaton:inputParameter>
<operaton:inputParameter name="workdayEnd">17:00</operaton:inputParameter>
<operaton:inputParameter name="minimumFreeDuration">PT1H</operaton:inputParameter>
<operaton:outputParameter name="slots">${free}</operaton:outputParameter>
```

The calendar is given as exactly one of `document` (bytes, a stream, the calendar text, or an expression such as `${upload}`, which resolves a file variable to its content), `documentVariable` (the name of a process variable that holds it; with the delegate prefer this one) or `url` (downloaded as `FETCH` does). The default for a missing `timeZone` is UTC.

An event map (`PARSE`) has `uid`, `start`, `end`, `allDay`, `attendees` (a list, possibly empty), `recurring` and, when the calendar has them, `summary`, `description`, `location`, `timeZone`, `status`, `transparency`, `sequence`, `organizer`, `organizerName`, `recurrence` (the RRULE value) and `recurrenceId`; an attendee map has `email` and, when present, `name`, `role`, `status` (`PARTSTAT`) and `rsvp`. An occurrence map (`EXPAND`) has `uid`, `start`, `end`, `allDay`, `recurring` and, when present, `summary`, `location`, `status`, `transparency`. A busy or free interval has `start`, `end` and `minutes`.

### Download (`FETCH`)

```xml
<operaton:inputParameter name="operation">FETCH</operaton:inputParameter>
<operaton:inputParameter name="url">webcal://calendar.example.com/team/9f3c.ics</operaton:inputParameter>
<operaton:inputParameter name="fileName">team.ics</operaton:inputParameter>
<operaton:inputParameter name="resultVariable">teamCalendar</operaton:inputParameter>
```

What a process author can reach (SSRF): **only hosts listed in `allowed-hosts`**. A pattern is an exact host name or `*.suffix` (the suffix itself is not matched); an empty list switches downloads off, and every download then fails with a message that says so. The URL must be `https` (or `webcal`, read as `https`), `http` only with `allow-insecure-http=true`; user info (`user:password@`) is refused; no other scheme is accepted. A redirect is followed only to the **same host** and at most three times, and never from https to http. The body is cut off at `max-document-size` (the connection is dropped, not read to the end), the whole exchange including the body must finish within `request-timeout`, and the body must start with `BEGIN:VCALENDAR`. No request header carries credentials, cookies or the process's identity. The check is by host name: a name on the list that resolves to an internal address is still called, so list only hosts you trust (see [Development](#development)).

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | all | `CREATE_EVENT`, `PARSE`, `EXPAND`, `FREE_BUSY` or `FETCH` (case-insensitive). Required. |
| `document` / `documentVariable` / `url` | `PARSE`, `EXPAND`, `FREE_BUSY` | The calendar. Exactly one. |
| `url` | `FETCH` | The address to download. Required. |
| `timeZone` | `PARSE`, `EXPAND`, `FREE_BUSY`, `CREATE_EVENT` | Region id such as `Europe/Berlin`, or `UTC`. Reads times without zone, renders results, midnight of a date window bound, working hours. Default UTC. |
| `from`, `to` | `EXPAND`, `FREE_BUSY` | The half-open window. Required. |
| `minimumFreeDuration` | `FREE_BUSY` | ISO-8601 duration; shorter free gaps are not reported. Default: every gap. |
| `workdayStart`, `workdayEnd` | `FREE_BUSY` | Local times such as `09:00`; both or neither. Free time is limited to these hours. |
| `workdays` | `FREE_BUSY` | List or comma-separated weekdays (`MON,TUE`, `MONDAY`); default `MON` to `FRI`; needs the working hours. |
| `summary` | `CREATE_EVENT` | Required; at most 1000 characters. |
| `start` | `CREATE_EVENT` | Required, see above. |
| `end` / `duration` | `CREATE_EVENT` | End, or ISO-8601 duration (`PT1H`); one of them for a timed event. |
| `location`, `description` | `CREATE_EVENT` | Text, at most 1000 and 20000 characters. |
| `uid` | `CREATE_EVENT` | UID of the event; default `<random UUID>@operaton`; required for `CANCEL`. |
| `sequence` | `CREATE_EVENT` | Revision, default 0; required for `CANCEL`. |
| `status` | `CREATE_EVENT` | `CONFIRMED`, `TENTATIVE` or `CANCELLED`. |
| `method` | `CREATE_EVENT` | `PUBLISH` (default), `REQUEST` or `CANCEL`. |
| `organizer`, `organizerName` | `CREATE_EVENT` | E-mail address and display name. |
| `attendees` | `CREATE_EVENT` | See above. |
| `recurrence`, `exceptionDates` | `CREATE_EVENT` | RRULE value; dates of the occurrences to leave out. |
| `fileName` | `CREATE_EVENT`, `FETCH` | Name of the file value, without a path or control characters. Default `event.ics` / `calendar.ics`. |
| `resultVariable` | `CREATE_EVENT`, `FETCH` | Process variable that receives the file value. |
| `includeText` | `CREATE_EVENT` | Also return the calendar as the `text` output. Default `false`. |

Outputs, each also with `operation`: `CREATE_EVENT`: `document` (a file value, `text/calendar`, UTF-8), `uid`, `method`, `size` (bytes) and, with `includeText`, `text`. `PARSE`: `events`, `eventCount` and `method` when the calendar has one. `EXPAND`: `occurrences`, `occurrenceCount`. `FREE_BUSY`: `busy`, `free`, `busyMinutes`, `freeMinutes`. `FETCH`: `document`, `size`. With `resultVariable` the document is also stored as a file variable of that name (filename and mime type kept); an output mapping `${document}` alone stores only the content, as a byte array, because expressions resolve a file value to its content.

A parameter that is unknown, or does not apply to the operation (`from` in a `PARSE`), fails the task. The `${ical}` delegate reads only the parameter names listed above from the local variables of the activity and ignores every other local variable: a misspelled input parameter is not reported there, it is missing (a required one then fails the task).

The `text` output exists for the delegate and for small calendars: **the connector's response cannot store a text longer than the string-variable limit as a JSON value**, so on the connector `text` is a plain string and the engine fails to store one longer than the database column holds (4000 characters, 2000 on Oracle). The delegate stores a `text` longer than `string-variable-limit` as a JSON object value that reads back as the same `String`. An output mapping of the **typed** value keeps it a JSON object value (`${execution.getVariableLocalTyped('icalText')}`); mapping `${icalText}` unwraps it into a plain string that the database cannot hold. Use the file variable for anything that is passed around.

## Configuration

Spring Boot properties under `operaton.extensions.connector.ical`; the plugin has a setter of the same meaning for each (`setMaxDocumentBytes`, `setMaxEvents`, `setMaxOccurrences`, `setMaxWindowDays`, `setConnectTimeoutMillis`, `setRequestTimeoutMillis`, `setAllowedHosts`, `setAllowInsecureHttp`, `setStringVariableLimit`, `setProdId`, `setRegisterDelegateBean`). The plugin validates its configuration when the engine starts (an out-of-range value, a malformed host pattern stops the start) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `max-document-size` | data size | `5MB` | Largest calendar accepted as input, downloaded or produced. |
| `max-events` | integer | `5000` | Largest number of events (`VEVENT`) of a calendar that is read; at most `1000000`. |
| `max-occurrences` | integer | `5000` | Largest number of occurrences of one expansion or free/busy calculation; at most `1000000`. |
| `max-window-days` | integer | `3660` | Longest window of an expansion or free/busy calculation in days; at most `36600`. |
| `connect-timeout` | duration | `10s` | Longest wait for a connection to a calendar server; at most 10 minutes. |
| `request-timeout` | duration | `30s` | Longest a download takes, from the request to the last byte of the body, redirects included; at most 10 minutes. |
| `allowed-hosts` | list of text | empty | Hosts a download may call: exact names or `*.suffix`. Empty: downloads are off. |
| `allow-insecure-http` | boolean | `false` | Whether `http` URLs are accepted next to `https`. The connector logs a warning at startup when it is on. |
| `string-variable-limit` | integer | `2000` | Longest text the delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value. The default is the width of the text column of a string variable on Oracle (2000 characters); other databases hold 4000, so raise it only there. |
| `prod-id` | text | `-//Operaton Extensions//iCalendar connector//EN` | The `PRODID` of the calendars the connector creates. |

Plugin only: `registerDelegateBean` (default `true`) exposes the delegate as the expression bean `ical` through the engine's beans map; the starter sets it to `false` and registers the bean in the Spring context instead. No secret is configured, stored or logged by this extension.

### Memory

Everything is held in memory, per call, and several job executor threads can run at once: a calendar is parsed into an object model of `max-events` events at most, and a result holds at most `max-occurrences` occurrences. The defaults need a few tens of MiB at the limits (not measured: plan for the size of the document times about ten); lower `max-document-size` and `max-events` to what your largest legitimate calendar needs.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run on an embedded engine (H2) on each minor and against iCal4j 4.5.2; calendars from other producers are covered by hand-written fixtures in the style of Outlook and Google Calendar, not by recorded exports. The starter is built against the Spring Boot version of the parent POM.

## Example

[`example/`](example/): a meeting scheduling process that reads a team calendar from a calendar server, finds the first free hour inside working hours, creates the invitation as a `.ics` file and ends without an invitation when the day is booked solid.

## Development

```bash
cd connectors/ical          # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                         # needs Docker for the example
./mvnw -B -pl ical-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The artifact's tests need no container: they build calendars line by line, run the operations, the connector and the delegate on an embedded engine (H2) and download from a WireMock server. The example's integration test runs the process against PostgreSQL (Testcontainers) with the team calendar played by WireMock.

**Tested against:** no external system is involved except an HTTP server for downloads, which WireMock plays as a real HTTP server (status codes, redirects, slow and oversized bodies); there is no hosted vendor API, and CalDAV is not implemented, so there is no calendar server to run in a container. The example's engine runs on PostgreSQL (Testcontainers, `postgres:17-alpine`).

Design notes and best-guess decisions:

- **Library.** iCal4j 4.5.2 (BSD-3-Clause, "iCal4j - License") parses and writes. Its transitive dependencies are `commons-lang3`, `commons-codec`, `threeten-extra` and `slf4j-api`; the optional ones (`caffeine`, `jparsec`, `groovy`) are not needed. iCal4j's time zone updater, which downloads definitions from a `TZURL`, is **off by default and is not switched on**: a test proves that a calendar with a `TZURL` causes no request. Fresh implementation; no code was ported from another calendar project.
- **Test fixtures.** The `Ics` test helper writes calendars by hand in the shapes RFC 5545 and RFC 5546 describe (including the kind of `VTIMEZONE` Outlook writes), because no calendar server is needed to read or write a file. The one network feature, the download, is tested against WireMock; there is no hosted vendor API behind it. CalDAV is not implemented, so there is no server to run in a container.
- **One connector id `ical` with an `operation` parameter**, like the spreadsheet, PDF and Redis connectors, plus a delegate with the same parameters, and a starter. The convention `CODE-7` suggests an id per operation; one id keeps the parameter validation (unknown and inapplicable parameters fail) in one place, and the operations share the calendar source, time zone and window parameters.
- **CalDAV is not implemented.** The issue named CalDAV `REPORT` as optional "if it fits". A CalDAV client needs WebDAV XML (`PROPFIND`, `REPORT` with a time-range filter), authentication (Basic or OAuth), discovery of calendar collections, paging and `ETag`/`sync-token` handling: a connector of its own, with credentials and a calendar server in its tests. What the connector covers is the read-only case that needs no credentials: a calendar published at an address (`FETCH`, or a `url` source). Reading from a CalDAV server needs that other connector (a proposal, not built here); an `.ics` export URL of a CalDAV server works today when it is allowed. Writing to a calendar server is out of scope.
- **Downloads are off by default and bound to named hosts** (`allowed-hosts`), https only, with no credentials: the allow-list is the control, because a URL taken from process data is attacker-influenced input. The same checks as the DocuSign connector's host policy, adapted (the connector shares no code with it). **Known limitation: DNS rebinding.** The host name is checked, the connection resolves it again; a name on the list whose DNS answer is switched to an internal address would be called. Mitigation: list only hosts you control or trust, and restrict the engine's network egress; the connector does not resolve and pin addresses.
- **Messages hide URLs.** Only the host appears in a message, never the path or query, because "secret address" calendar URLs carry their token there. An address of a download is never logged.
- **Times.** The default time zone of the JVM is never used: no `timeZone` means UTC. An all-day value is a date, never midnight. A local time without a zone is *floating* in RFC 5545; the connector reads it in `timeZone` (best guess; there is no other zone to choose). Results carry the offset of `timeZone`.
- **`CREATE_EVENT` writes one event.** An invitation with several events, `VALARM`, attachments, `URL`, `CATEGORIES` and `GEO` are not written; reading ignores them. A time zone must be a region with a registry definition; fixed offsets would need a hand-made `VTIMEZONE`.
- **`RRULE` with `RANGE=THISANDFUTURE`** (a "this and all future" override) is rejected rather than approximated, because a wrong expansion would send people to the wrong meeting.
- **Limits fail, nothing is truncated.** Bytes, events, occurrences and window length are bounded; exceeding one fails the task. The occurrence bound is passed to iCal4j's recurrence generation (`RecurrenceSet.Builder.maxPeriods`), which stops with an error as soon as a rule would produce more, and the connector counts what it keeps in the window, so the cost of a hostile rule is bounded, not just its result.
- **Text output.** The connector cannot store a long `text` as JSON (a connector response is not a process variable), so `includeText` is an opt-in that defaults to `false`; the file variable is the intended carrier. The delegate applies `string-variable-limit`. The code that does it is a copy of the `LongText` class of the PDF connector, ported originally from CIB seven (Apache-2.0); see `NOTICE` and `origin.yml`.
- **WireMock instead of a CalDAV or calendar server.** The only network feature is a plain HTTPS download; WireMock reproduces status codes, redirects, slow and oversized bodies deterministically. The example's `compose.yaml` serves the same mappings with `wiremock/wiremock:3.13.2`.
- **Engine-internal API.** The connector uses `Context.getProcessEngineConfiguration()` and `Context.getBpmnExecutionContext()` (to find the plugin of the running engine, and the process variables for `documentVariable` and `resultVariable`), `CompositeProcessEnginePlugin` (to find the plugin inside the plugin list Spring Boot builds), `ProcessEngineConfigurationImpl` (`getBeans`, `setBeans`, `getProcessEnginePlugins`) and `AbstractProcessEnginePlugin`. The tests exercise all of them on every verified minor.
- **Known limitations.** No CalDAV; no credentials for a download; to-do items, journals, alarms and free/busy components are ignored; one event per created calendar; no `RANGE=THISANDFUTURE`; the DNS rebinding case above; times with a time zone that iCal4j cannot resolve (a non-standard `TZID` without a `VTIMEZONE`) are read as written, in the zone of the reader.

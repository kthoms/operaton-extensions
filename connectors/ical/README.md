# iCalendar connector

Create and parse iCalendar (RFC 5545) events and invitations, expand recurrences, compute free and busy times and fetch calendars from URLs or CalDAV servers in BPMN processes.

## When to use

- A process must **send a meeting invitation or a cancellation** (`METHOD:REQUEST` and `METHOD:CANCEL` of RFC 5546) or publish an event as a `.ics` file, built from process variables and delivered as a file variable that a mail, chat or portal step attaches. Times, time zone, attendees, a recurrence rule and exception dates are parameters; the connector writes the file with its time zone definition, so Outlook, Google Calendar and Apple Calendar read it the way it was meant.
- A process receives or downloads a **calendar file** (an invitation reply, an exported team calendar, a public holiday feed) and needs its events as process data: a list of maps with times already rendered in the zone the process works in.
- A process must know **when something happens or when somebody is free**: the occurrences of a recurring event in a window (a weekly stand-up, a monthly maintenance window with exceptions), or the busy and free intervals of a calendar inside working hours.
- A calendar is published at a **secret address** (a "subscribe" or "export" URL of a calendar service, `webcal://`) or behind **Basic or Bearer authentication**, and the process reads it on a schedule: the address and the credentials are a named *calendar source* in the configuration, never process data.
- A process needs the events of a window from a **CalDAV server** (Nextcloud, Radicale, Baikal, iCloud, Google's CalDAV endpoint): `CALDAV_REPORT` sends a calendar-query `REPORT` with a time-range filter to a configured collection and returns the events.

Not for: writing to a calendar server (CalDAV `PUT`/`DELETE`, Microsoft Graph, Google Calendar API: use their connectors); discovering calendar collections (`PROPFIND`, `.well-known/caldav`: configure the collection URL), `sync-token` synchronisation and paging; sending the invitation (it produces the file, a mail or chat step delivers it); reading attendee replies from a mailbox; to-do items, journals and alarms (they are ignored when reading and never written); free/busy *requests* (`VFREEBUSY` components are not produced or read: free and busy times are computed from events); OAuth flows (a bearer token is configured, not obtained).

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident, or the engine call fails and rolls back. There is no BPMN error. Messages name the parameter, the event (by UID) and the host. **Messages never contain calendar content, credentials, and never the path or query of a URL** (a calendar address often carries a secret token); a parser failure is reported by the library's exception class and, where known, the line number, and the stack trace keeps frames but neither message nor causes (the engine log at `DEBUG` level keeps the library's original exception for the operator, which can quote calendar content; leave the logger `io.github.kthoms.operaton.connector.ical` at `INFO` or higher where that matters). Failures of the operations that work on data in the process (`CREATE_EVENT`, `PARSE`, `EXPAND`, `FREE_BUSY` with a `document` or `documentVariable`) are deterministic (the same input fails again), so a retry only repeats them: give such a task a retry cycle of `R1`. **A `FETCH`, a `source` or `url` read and a `CALDAV_REPORT` can fail for a transient reason** (a timeout, an HTTP 5xx or 429 of the calendar server, a dropped connection): give those tasks `<operaton:failedJobRetryTimeCycle>R3/PT1M</operaton:failedJobRetryTimeCycle>` (three retries, a minute apart; the task must be asynchronous, `operaton:asyncBefore="true"`, for the job executor to retry it) so a network blip does not become an incident at once. The connector does not classify failures and does not retry by itself: every failure is still an exception, and an HTTP 4xx other than 429 (a wrong address, a refused login) fails every retry the same way and ends as an incident. |
| Times | A **date** (`2026-03-05`) is an all-day value, or, as the start of a window, midnight in `timeZone`. A date-time with an offset (`2026-03-05T09:00:00+01:00`, `...Z`) is an instant. A date-time without offset (`2026-03-05T09:00:00`) is read in `timeZone` (default UTC); `CREATE_EVENT` requires `timeZone` for it. Parameters also accept `java.util.Date`, `Instant`, `OffsetDateTime`, `ZonedDateTime`, `LocalDate`, `LocalDateTime` and `Calendar`. Results are `yyyy-MM-dd'T'HH:mm:ssXXX` in `timeZone` (default UTC, written `Z`), and plain `yyyy-MM-dd` for all-day values. The default time zone of the JVM is never used. Fractions of a second are dropped. |
| Recurrence | RRULE, RDATE, EXRULE, EXDATE and `RECURRENCE-ID` overrides are expanded in the time zone of the event, so a weekly 09:00 meeting stays at 09:00 local time across a daylight-saving change (the offset in the result changes). A `RECURRENCE-ID` replaces that occurrence of its master event; an override or master with `STATUS:CANCELLED` is dropped. `RANGE=THISANDFUTURE` is not supported and fails the call instead of being misread. A rule without `COUNT` or `UNTIL` is cut by the window. The cost of a hostile rule is bounded: a `FREQ=SECONDLY` rule starting in 1900, a `FREQ=MINUTELY` one, and a rule that never matches (`FREQ=SECONDLY;BYMONTH=2;BYMONTHDAY=30`) over the longest window all finish in milliseconds in the tests (`RecurrenceBoundTest`, each under a 5 s preemptive timeout), because iCal4j generates the occurrences from the window, not from `DTSTART`. The occurrence limit is applied to the window widened by one day on each side (so a time zone rounding cannot lose an occurrence): a sub-daily rule that has more than `max-occurrences` occurrences within that widened window fails, even for a window of a few minutes. |
| Windows | A window is half-open: `[from, to)`. An occurrence is in it when it overlaps it (it started before `from` and is still running at `from` counts; one that starts exactly at `to` does not). A window longer than `max-window-days` fails; so does a result with more than `max-occurrences` occurrences, **before** the engine builds them (an adversarial `FREQ=SECONDLY` fails in milliseconds, see Recurrence). |
| Free and busy | Busy time is the union of the occurrences in the window, clipped to it, overlapping and touching intervals merged. Events with `TRANSP:TRANSPARENT` ("free") and `STATUS:CANCELLED` and events of zero length do not block time. All-day events block the whole day. Free time is the rest of the window, optionally limited to working days and hours in `timeZone` and to gaps of at least `minimumFreeDuration`. |
| Output | Lists of maps whose values are `String`, `Integer`, `Long` and `Boolean`, or (the `attendees` of an event) lists of such maps, stored by the engine as an object variable in the Java serialization format (works with the default engine configuration). A key that the calendar does not have is absent from the map, not `null`. |
| Effects | No operation has an effect on an external system that a retry would repeat (the download is a read), so there is no confirmed-effect case: every failure fails the task, and no result variable is left unset after success. |
| Idempotency | No operation changes anything outside the process; `FETCH`, `CALDAV_REPORT` and a `url` or `source` input only read (a `REPORT` is a query). A retried task is safe. `CREATE_EVENT` without `uid` makes a new random UID per call: give a `uid` (for example one derived from the business key) so a retried or repeated task produces the same event for the recipients. |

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
ical.setAllowedHosts("calendar.example.com,*.cal.example.org,cal.example.net:8443");   // downloads are off without this
ical.addCalendarSource(new CalendarSource(                     // a named source: URL and credentials from configuration
        "team", "https://calendar.example.com/team.ics", CalendarSource.Auth.BEARER, null, System.getenv("TEAM_CAL_TOKEN")));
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

Shared engine or distribution: put `ical-connector` and its dependencies (`ical4j`, `commons-lang3`, `commons-codec`, `threeten-extra`, `slf4j-api`) into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and register a plugin in `bpm-platform.xml`. The plugin's settings are plain setters, but the calendar sources carry secrets, which must not be written into `bpm-platform.xml` (a file that is checked in, backed up and readable by every operator): register a small subclass of `IcalConnectorPlugin` whose constructor reads the host list and the credentials from environment variables (or from your secret store) and adds the sources, and name that class in `bpm-platform.xml`:

```java
public class EnvIcalConnectorPlugin extends IcalConnectorPlugin {
    public EnvIcalConnectorPlugin() {
        setAllowedHosts(System.getenv("ICAL_ALLOWED_HOSTS"));         // calendar.example.com,*.cal.example.org
        addCalendarSource(new CalendarSource(
                "team",
                System.getenv("ICAL_TEAM_URL"),                       // https://calendar.example.com/team.ics
                CalendarSource.Auth.BEARER,
                null,
                System.getenv("ICAL_TEAM_TOKEN")));
        addCalendarSource(new CalendarSource(
                "work",
                System.getenv("ICAL_WORK_URL"),                       // https://calendar.example.com/dav/alice/work/
                CalendarSource.Auth.BASIC,
                System.getenv("ICAL_WORK_USER"),
                System.getenv("ICAL_WORK_PASSWORD")));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvIcalConnectorPlugin</class>
  <properties>
    <property name="requestTimeoutMillis">20000</property>
  </properties>
</plugin>
```

A variable that is not set stops the engine from starting (`CalendarSource` refuses a missing URL, user, password or token) instead of leaving the source out. Other settings can stay plugin properties. `CalendarSource` is in `io.github.kthoms.operaton.connector.ical.calendar`. Without a subclass, `setCalendarSources` takes the same sources as one text in the properties format (`team.url=...`, `team.auth=bearer`, `team.token=...`); use it only where the text comes from a secret store, never as a literal in a file. `EnvPluginEngineTest` registers such a subclass on an embedded engine with no property and runs a process through it.

## Usage

One connector id `ical` with an `operation` parameter (see [Development](#development) for why). The delegate `${ical}` takes the same parameters as input parameters of the service task and returns its outputs as local variables named `ical` plus the capitalized output name: `icalDocument`, `icalUid`, `icalMethod`, `icalSize`, `icalText`, `icalEvents`, `icalEventCount`, `icalOccurrences`, `icalOccurrenceCount`, `icalBusy`, `icalFree`, `icalBusyMinutes`, `icalFreeMinutes`. (Do not name a process variable `ical`: it would shadow the delegate bean in expressions.)

Calling the delegate from a service task, here cancelling an invitation (the parameters are the ones of the connector; a `CANCEL` repeats the event's `summary` and times, and `uid`, `sequence`, `organizer` and `attendees` identify the event to cancel):

```xml
<serviceTask id="cancelInvitation" name="Cancel the invitation" operaton:delegateExpression="${ical}">
  <extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">CREATE_EVENT</operaton:inputParameter>
      <operaton:inputParameter name="method">CANCEL</operaton:inputParameter>
      <operaton:inputParameter name="summary">${meetingTitle}</operaton:inputParameter>
      <operaton:inputParameter name="start">${slotStart}</operaton:inputParameter>
      <operaton:inputParameter name="duration">PT1H</operaton:inputParameter>
      <operaton:inputParameter name="timeZone">Europe/Berlin</operaton:inputParameter>
      <operaton:inputParameter name="uid">${invitationUid}</operaton:inputParameter>
      <operaton:inputParameter name="sequence">${invitationSequence + 1}</operaton:inputParameter>
      <operaton:inputParameter name="organizer">alice@example.com</operaton:inputParameter>
      <operaton:inputParameter name="attendees">${attendees}</operaton:inputParameter>
      <operaton:inputParameter name="resultVariable">cancellation</operaton:inputParameter>
      <operaton:outputParameter name="cancelledUid">${icalUid}</operaton:outputParameter>
      <operaton:outputParameter name="cancelMethod">${icalMethod}</operaton:outputParameter>
    </operaton:inputOutput>
  </extensionElements>
</serviceTask>
```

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
        <operaton:inputParameter name="uid">${execution.processBusinessKey}@example.com</operaton:inputParameter>
        <operaton:inputParameter name="resultVariable">invitation</operaton:inputParameter>
        <operaton:outputParameter name="invitationUid">${uid}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>ical</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

- **Time.** A date `start` makes an all-day event; its `end` is the day *after* the last day (RFC 5545), default one day; `duration` must then be whole days (`P2D`). A timed event needs `end` or `duration`, not both. A `start` without offset needs `timeZone`; an instant or offset time without `timeZone` is written in UTC (`Z`). A `timeZone` must be a region (`Europe/Berlin`), not a fixed offset, because the file carries the region's time zone definition (VTIMEZONE, from the iCal4j registry, without a download URL) and its daylight-saving rules.
- **Methods.** `PUBLISH` (default) is an event without attendees. **Every method needs `organizer`** (an e-mail address; RFC 5546, section 3.2.1), and `REQUEST` and `CANCEL` also need `attendees`. A list of addresses, a comma-separated string, or a list of maps with the keys `email`, `name`, `role` (`CHAIR`, `REQ-PARTICIPANT` (default), `OPT-PARTICIPANT`, `NON-PARTICIPANT`) and `rsvp`. A `REQUEST` asks every attendee for an answer (`PARTSTAT=NEEDS-ACTION`, `RSVP` as given, default `TRUE`). `CANCEL` needs the `uid` of the event to cancel and a `sequence` higher than the last one sent for it (RFC 5546), and writes `STATUS:CANCELLED`. To **update** an event send a `REQUEST` with the same `uid` and a higher `sequence`.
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

What a process author can reach (SSRF): **only hosts listed in `allowed-hosts`**. A pattern is an exact host name or `*.suffix` (the suffix itself is not matched, and the suffix needs two labels: `*.com` is refused at startup), each with an optional `:port`; without a port only the default port of the scheme is allowed (443 for https, 80 for http), with one only that port, so an admin port of an allowed host is not reachable; an empty list switches downloads off, and every download then fails with a message that says so. The URL must be `https` (or `webcal`, read as `https`), `http` only with `allow-insecure-http=true`; user info (`user:password@`) is refused; no other scheme is accepted. A redirect is followed only to the **same host and port** and at most three times, and never from https to http. The body is cut off at `max-document-size` (the connection is dropped, not read to the end), the whole exchange including the body must finish within `request-timeout`, and the body must start with `BEGIN:VCALENDAR`. A `url` given by the process carries no credentials, cookies or the process's identity (credentials exist only for a named [calendar source](#calendar-sources-with-credentials-source)). The check is by host name: a name on the list that resolves to an internal address is still called, so list only hosts you trust (see [Development](#development)).

### Calendar sources with credentials (`source`)

A calendar behind a login, or at an address that is a secret, is a **named calendar source** of the configuration: its URL and, optionally, Basic or Bearer credentials. A process refers to it by name (`source`), so the URL and the secret never are process data (they cannot be read from or written to a process variable, appear in history, or be chosen by a process author who can only start processes):

```yaml
operaton:
  extensions:
    connector:
      ical:
        allowed-hosts: calendar.example.com, cal.example.net:8443
        calendar-sources:
          team:                                  # a published ics, bearer token
            url: https://calendar.example.com/team.ics
            auth: bearer
            token: ${TEAM_CAL_TOKEN}
          work:                                  # a CalDAV collection, basic auth
            url: https://cal.example.net:8443/dav/alice/work/
            auth: basic
            username: alice
            password: ${ALICE_CAL_PASSWORD}
          holidays:                              # no credentials: only a stable name for the address
            url: https://calendar.example.com/holidays.ics
```

```xml
<operaton:inputParameter name="operation">PARSE</operaton:inputParameter>
<operaton:inputParameter name="source">team</operaton:inputParameter>
```

`source` replaces `document`, `documentVariable` and `url` in `PARSE`, `EXPAND`, `FREE_BUSY` and `FETCH` (exactly one of them). `auth` is `none` (default), `basic` (needs `username` and `password`) or `bearer` (needs `token`). Rules: the URL must be on `allowed-hosts` (a source on another host, or port, stops the start); the `Authorization` header goes only to that source's own host and port, and a redirect is followed only to the same host and port (so the credentials never leave); a `url` given by a process gets **no** credentials, even for the host of a source; a source with credentials needs an `https` URL even when `allow-insecure-http` is on (a loopback host excepted); the secret is never logged, never part of a message and is hidden in `toString()` of the source, of the settings and of the starter's properties (Spring's `configprops` endpoint sanitises the `password` and `token` keys too). Keep the secrets in the environment or a secret store, not in a committed file. The plugin takes the sources by `addCalendarSource(new CalendarSource(...))` or, for XML configuration, as `calendarSources` text in the properties format (`<name>.url`, `<name>.auth`, `<name>.username`, `<name>.password`, `<name>.token`).

### CalDAV query (`CALDAV_REPORT`)

```xml
<operaton:inputParameter name="operation">CALDAV_REPORT</operaton:inputParameter>
<operaton:inputParameter name="source">work</operaton:inputParameter>
<operaton:inputParameter name="from">${windowStart}</operaton:inputParameter>
<operaton:inputParameter name="to">${windowEnd}</operaton:inputParameter>
<operaton:inputParameter name="timeZone">Europe/Berlin</operaton:inputParameter>
<operaton:outputParameter name="events">${events}</operaton:outputParameter>
```

Sends a `calendar-query` `REPORT` (RFC 4791, section 7.8) with `Depth: 1` and a `time-range` filter on `VEVENT` to the URL of the configured source, which must be a CalDAV calendar collection, and reads the `calendar-data` of the `207` multistatus answer. The result is `events` and `eventCount`: the events the server returns for the window `[from, to)` in the shape of `PARSE` (a recurring event once, with its `recurrence`; the server applies the time range, the connector does not expand). It uses the same host policy (host and port on the allow-list), authentication, `max-document-size`, `request-timeout` and `max-events` as a download. Only a status of `207` is accepted; a redirect is refused (configure the final URL of the collection); the XML is parsed without DTD support (no external entity, no entity expansion) and within the size limit; calendar data that is not a calendar fails the task without being quoted. `propstat` entries with a status other than `200` (a resource without calendar data) are skipped.

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | all | `CREATE_EVENT`, `PARSE`, `EXPAND`, `FREE_BUSY`, `FETCH` or `CALDAV_REPORT` (case-insensitive). Required. |
| `document` / `documentVariable` / `url` / `source` | `PARSE`, `EXPAND`, `FREE_BUSY` | The calendar. Exactly one. `source` is the name of a configured calendar source. |
| `url` / `source` | `FETCH` | The address to download, or the name of a configured source. Exactly one. |
| `source` | `CALDAV_REPORT` | The name of a configured source whose URL is a CalDAV calendar collection. Required. |
| `timeZone` | `PARSE`, `EXPAND`, `FREE_BUSY`, `CREATE_EVENT`, `CALDAV_REPORT` | Region id such as `Europe/Berlin`, or `UTC`. Reads times without zone, renders results, midnight of a date window bound, working hours. Default UTC. |
| `from`, `to` | `EXPAND`, `FREE_BUSY`, `CALDAV_REPORT` | The half-open window. Required. |
| `minimumFreeDuration` | `FREE_BUSY` | ISO-8601 duration; shorter free gaps are not reported. Default: every gap. |
| `workdayStart`, `workdayEnd` | `FREE_BUSY` | Local times such as `09:00`; both or neither. Free time is limited to these hours. |
| `workdays` | `FREE_BUSY` | List or comma-separated weekdays (`MON,TUE`, `MONDAY`); default `MON` to `FRI`; needs the working hours. |
| `summary` | `CREATE_EVENT` | Required; at most 1000 characters. |
| `start` | `CREATE_EVENT` | Required, see above. |
| `end` / `duration` | `CREATE_EVENT` | End, or ISO-8601 duration (`PT1H`); one of them for a timed event. |
| `location`, `description` | `CREATE_EVENT` | Text, at most 1000 and 20000 characters. |
| `uid` | `CREATE_EVENT` | UID of the event; default `<random UUID>@operaton` when absent; a blank value fails; required for `CANCEL`. |
| `sequence` | `CREATE_EVENT` | Revision, default 0; required for `CANCEL`. |
| `status` | `CREATE_EVENT` | `CONFIRMED`, `TENTATIVE` or `CANCELLED`. |
| `method` | `CREATE_EVENT` | `PUBLISH` (default), `REQUEST` or `CANCEL`. |
| `organizer`, `organizerName` | `CREATE_EVENT` | E-mail address and display name. The address must be valid inside a `mailto:` URI (ASCII letters, digits and `. _ ~ ! $ ' * + = & -`, a dotted host name; an international domain in punycode) or the call fails. `organizer` is **required for every method**, `PUBLISH` included (RFC 5546, section 3.2.1). |
| `attendees` | `CREATE_EVENT` | See above. |
| `recurrence`, `exceptionDates` | `CREATE_EVENT` | RRULE value; dates of the occurrences to leave out. |
| `fileName` | `CREATE_EVENT`, `FETCH` | Name of the file value, without a path or control characters. Default `event.ics` / `calendar.ics`. |
| `resultVariable` | `CREATE_EVENT`, `FETCH` | Process variable that receives the file value. |
| `includeText` | `CREATE_EVENT` | Also return the calendar as the `text` output. Default `false`. |

Outputs, each also with `operation`: `CREATE_EVENT`: `document` (a file value, `text/calendar`, UTF-8), `uid`, `method`, `size` (bytes) and, with `includeText`, `text`. `PARSE`: `events`, `eventCount` and `method` when the calendar has one. `EXPAND`: `occurrences`, `occurrenceCount`. `FREE_BUSY`: `busy`, `free`, `busyMinutes`, `freeMinutes`. `FETCH`: `document`, `size`. `CALDAV_REPORT`: `events`, `eventCount`. With `resultVariable` the document is also stored as a file variable of that name (filename and mime type kept); an output mapping `${document}` alone stores only the content, as a byte array, because expressions resolve a file value to its content.

A parameter that is unknown, or does not apply to the operation (`from` in a `PARSE`), fails the task. The `${ical}` delegate reads only the parameter names listed above, and, when the service task has an `inputOutput` element, only the ones it declares as input parameters: every other local variable is ignored, whatever its name. An **input parameter** named like a credential (`password`, `token`, `secret`, `apiKey`, `authorization`, `username`, compared case-insensitively) fails the task, as the connector rejects such a name as an unknown parameter: credentials are configured in the calendar sources, never call input. A misspelled input parameter is not reported by the delegate, it is missing (a required one then fails the task). A service task **without** an `inputOutput` element reads the parameter-named local variables of its scope, and the credential-name check then looks at all of them (as the n8n connector's delegate does): always declare the inputs.

The `text` output exists for the delegate and for small calendars: **the connector's response cannot store a text longer than the string-variable limit as a JSON value**, so on the connector `text` is a plain string and the engine fails to store one longer than the database column holds (4000 characters, 2000 on Oracle). The delegate stores a `text` longer than `string-variable-limit` as a JSON object value that reads back as the same `String`. An output mapping of the **typed** value keeps it a JSON object value (`${execution.getVariableLocalTyped('icalText')}`); mapping `${icalText}` unwraps it into a plain string that the database cannot hold. Use the file variable for anything that is passed around.

## Configuration

Spring Boot properties under `operaton.extensions.connector.ical`; the plugin has a setter of the same meaning for each (`setMaxDocumentBytes`, `setMaxEvents`, `setMaxOccurrences`, `setMaxWindowDays`, `setConnectTimeoutMillis`, `setRequestTimeoutMillis`, `setAllowedHosts`, `setAllowInsecureHttp`, `setCalendarSources` (text) and `addCalendarSource`, `setStringVariableLimit`, `setProdId`, `setRegisterDelegateBean`). The plugin validates its configuration when the engine starts (an out-of-range value, a malformed host pattern stops the start) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `max-document-size` | data size | `5MB` | Largest calendar accepted as input, downloaded or produced; at most 2047 MB (2^31-9 bytes). |
| `max-events` | integer | `5000` | Largest number of events (`VEVENT`) of a calendar that is read; at most `1000000`. |
| `max-occurrences` | integer | `5000` | Largest number of occurrences of one expansion or free/busy calculation; at most `1000000`. |
| `max-window-days` | integer | `3660` | Longest window of an expansion or free/busy calculation in days; at most `36600`. |
| `connect-timeout` | duration | `10s` | Longest wait for a connection to a calendar server; at most 10 minutes. |
| `request-timeout` | duration | `30s` | Longest a download takes, from the request to the last byte of the body, redirects included; at most 10 minutes. |
| `allowed-hosts` | list of text | empty | Hosts a download may call: exact names or `*.suffix` (the suffix needs two labels: `*.example.com` yes, `*.com` no), each with an optional `:port`. **Without a port only the default port of the scheme is allowed (443 for https, 80 for http when `allow-insecure-http` is on)**; with a port, only that port. Empty: downloads are off. |
| `calendar-sources.<name>.url` | text | none | The address of a calendar or CalDAV collection (see [Calendar sources](#calendar-sources-with-credentials-source)). Must be on `allowed-hosts`. The name is 1 to 64 letters, digits, `-` or `_`. |
| `calendar-sources.<name>.auth` | text | `none` | `none`, `basic` or `bearer`. |
| `calendar-sources.<name>.username` / `.password` / `.token` | text | none | Basic user and password, or the bearer token. Never logged, hidden in `toString()`. |
| `allow-insecure-http` | boolean | `false` | Whether `http` URLs are accepted next to `https`, for calendars without credentials. **A calendar source with `basic` or `bearer` auth never uses `http`, whatever this says**: the engine refuses to start with such a source unless its URL is `https` (an exception: a loopback host, `localhost`, `127.x.y.z` or `[::1]`, where the traffic does not leave the machine, which is how the tests reach a container). The connector logs a warning at startup when the setting is on. |
| `string-variable-limit` | integer | `2000` | Longest text the delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value. The default is the width of the text column of a string variable on Oracle (2000 characters); other databases hold 4000, so raise it only there. |
| `prod-id` | text | `-//Operaton Extensions//iCalendar connector//EN` | The `PRODID` of the calendars the connector creates. |

Plugin only: `registerDelegateBean` (default `true`) exposes the delegate as the expression bean `ical` through the engine's beans map; the starter sets it to `false` and registers the bean in the Spring context instead. The only secrets are the credentials of the calendar sources: they are kept in memory only, never stored in the process, never logged and hidden in `toString()`, and they are sent only over `https` (or to a loopback host).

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
./mvnw -B verify                                         # needs Docker for the CalDAV and example integration tests
./mvnw -B -pl ical-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The unit tests (`mvn test`) need no container: they build calendars line by line, run the operations, the connector and the delegate on an embedded engine (H2) and download from a WireMock server. `ical-connector` also has an integration test (`CalDavRadicaleIT`, run by the failsafe plugin in `verify`) against a real CalDAV server in a container, and the starter has an engine-backed test (`StarterEngineTest`, a Spring Boot application with the Operaton engine). The example's integration test runs the process against PostgreSQL (Testcontainers) with the team calendar played by WireMock.

**Tested against:** a real CalDAV server, Radicale 3.9.4 (`tomsquest/docker-radicale:3.9.4.0`, HTTP Basic authentication with an htpasswd file, in Testcontainers): `CalDavRadicaleIT` creates a calendar collection with `MKCALENDAR`, stores a recurring event, an all-day event and an event outside the window with `PUT`, and asserts that `CALDAV_REPORT` through a configured source returns exactly the two events of the window with their fields, that an empty window is an empty result and that a wrong password fails with the status and without the password or the URL. Other servers (Nextcloud, Google Calendar, iCloud) are not tested; their answers are covered by hand-written multistatus fixtures only. The error shapes that a real server does not produce on demand (status codes, redirects, slow and oversized bodies, a DTD, deeply nested XML, an element inside `calendar-data`) and the plain downloads are tested against WireMock as a real HTTP server. There is no hosted vendor API. The example's engine runs on PostgreSQL (Testcontainers, `postgres:17-alpine`).

**Why `url` is a call input.** The `url` parameter of `PARSE`, `EXPAND`, `FREE_BUSY` and `FETCH` stays a parameter of the call, while everything with credentials is a configured source: a `url` carries no credentials (a URL with user info is refused and the `Authorization` header is never sent for it), it must be on `allowed-hosts` (host and port) and be `https` (`http` only with `allow-insecure-http`), so a process can only call hosts the operator named, and the address of a public feed (a holiday calendar) is legitimately process data. A secret address (a "subscribe" URL with a token in it) or any authentication needs a calendar source. Empty `allowed-hosts` switches downloads off, sources included.

Design notes and best-guess decisions:

- **Undeclared credential-named locals are ignored, not refused, when `inputOutput` is present.** The delegate reads only the input parameters the service task declares; a local variable that the task does not declare (for example one set by an upstream listener, or a `password` of another task in the scope) is never read as a parameter, so it cannot reach the connector, and refusing it would fail tasks for variables that have nothing to do with the call. An input parameter named like a credential does fail the task. This deviates from CFG-12 (a credential-named name is refused wherever it is found); the credential-name check applies to all locals only for a service task without `inputOutput`.
- **DNS lookups and proxies.** The `request-timeout` starts with the request: the name lookup before it (the address check above, and the lookup of the HTTP client) is bounded only by the resolver of the JVM. The connector keeps the JDK's default proxy selection (`http.proxyHost`, `https.proxyHost`, `ProxySelector`), because forcing a direct connection would break engines that can only leave through a proxy. With a proxy configured the address check applies to the resolution of the target host name on the engine, not to what the proxy resolves or reaches: restrict the egress of the proxy as well.
- **`localhost` is trusted by name.** `localhost` (and `127.x.y.z`, `[::1]`) counts as loopback without being resolved, both for the rule that credentials go over `http` only to loopback hosts and for the internal-address check; a hosts file that points `localhost` elsewhere is a configuration of the machine, not of a process. Only configuration can name a source or an allowed host, a process cannot.
- **Time zone registration.** iCal4j 4.5.2 builds a new `TimeZoneRegistryImpl` for every parse (the connector builds a parser per call), and the registry has JVM-wide static state: the table of built-in zones (fixed) and a `ZoneRulesProviderImpl` with a pool of zone ids that parsed calendars register, sized by `net.fortuna.ical4j.timezone.id.registry.max` (default 100; read from the class files of the jar). Whether that pool evicts or refuses past its limit, and whether a long-running engine's heap stays flat under calendars with many distinct zone ids, is **not verified**. Mitigation: `max-document-size` and `max-events` bound one call, and a TZID that no VTIMEZONE defines and that is no known region fails the task; watch the heap of an engine that reads calendars from many unknown producers, and set the property above to a value that suits you.
- **Output size and logging.** A recurring event copies its text (`uid`, `summary`, `location`, `status`, `transparency`) into every occurrence of an `EXPAND` result; the total of that text is bounded by `max-document-size` (characters), and a larger result fails the task (narrow the window). The `recurrence` parameter takes no control characters, like `summary`. Messages never carry values of the calendar or of the process: the cause chained to an error is a copy with the class name and stack frames only, and the DEBUG log of the connector names the class of the original failure, not its message. A calendar source password or token is masked in `toString()`, but `getPassword()` and `getToken()` of the starter's properties return them: keep Spring Boot's `management.endpoint.configprops.show-values` and `env.show-values` at `never` (the default).
- **Hostile input is scanned before the parser.** The connector reads the unfolded lines first and refuses a calendar whose components nest deeper than 64 levels, and an `ATTENDEE` whose `RSVP` is neither `TRUE` nor `FALSE` (iCal4j would turn any other value into `FALSE`). iCal4j 4.5.2 itself already refuses more than 12 nested components; the connector's limit does not depend on that.
- **Library.** iCal4j 4.5.2 (BSD-3-Clause, "iCal4j - License") parses and writes. Its transitive dependencies are `commons-lang3`, `commons-codec`, `threeten-extra` and `slf4j-api`; the optional ones (`caffeine`, `jparsec`, `groovy`) are not needed. iCal4j's time zone updater, which downloads definitions from a `TZURL`, is **off by default and is switched off explicitly**: the service sets `net.fortuna.ical4j.timezone.update.enabled=false` when it is created and **refuses to start** when an `ical4j.properties` or a system property switches it on (a calendar from outside could otherwise make the engine call any host named in a `TZURL`, past the allow-list); a test proves that a calendar with a `TZURL` causes no request. The connector sets `net.fortuna.ical4j.timezone.update.enabled=false` JVM-wide when the property is unset, and refuses to start when it is set to anything else. Fresh implementation; no code was ported from another calendar project.
- **Test fixtures.** The `Ics` test helper writes calendars by hand in the shapes RFC 5545 and RFC 5546 describe (including the kind of `VTIMEZONE` Outlook writes), because no calendar server is needed to read or write a file. The CalDAV `REPORT` is tested against Radicale in a container and, for error shapes, against WireMock; the plain download against WireMock; there is no hosted vendor API behind them.
- **One connector id `ical` with an `operation` parameter**, like the spreadsheet, PDF and Redis connectors, plus a delegate with the same parameters, and a starter. The convention `CODE-7` suggests an id per operation; one id keeps the parameter validation (unknown and inapplicable parameters fail) in one place, and the operations share the calendar source, time zone and window parameters.
- **CalDAV is read-only and by `REPORT`.** `CALDAV_REPORT` is a calendar-query `REPORT` against a configured collection, with Basic or Bearer authentication. Discovery (`PROPFIND`, `.well-known`), paging, `ETag` and `sync-token` handling, free-busy-query reports and writing (`PUT`, `DELETE`) are not implemented. The multistatus is parsed with the JDK's XML parser with DTDs disabled (no new dependency); the answer is bounded by `max-document-size`. The multistatus is read with a depth limit of 64 elements and `calendar-data` and `status` must hold text only (an element inside is refused), so hostile nesting cannot overflow the stack. It is tested against Radicale in a container (`CalDavRadicaleIT`) and with WireMock answering like a CalDAV server (a realistic multistatus with ETag, escaped and CDATA calendar data, a 404 propstat, deep nesting).
- **Downloads are off by default and bound to named hosts** (`allowed-hosts`), https only, credentials only from named calendar sources: the allow-list (host and port) is the control, because a URL taken from process data is attacker-influenced input. The same checks as the DocuSign connector's host policy, adapted (the connector shares no code with it). **Internal addresses.** Before every request the connector resolves the host name and refuses the call when any address is loopback, link-local (this includes the cloud metadata address 169.254.169.254), private (10/8, 172.16/12, 192.168/16, fc00::/7), carrier-grade NAT (100.64/10), `0.0.0.0/8`, multicast or reserved (the IPv6 loopback, unspecified, fe80::/10 and multicast too; an IPv6 address that embeds an IPv4 one, as IPv4-mapped `::ffff:a.b.c.d`, IPv4-compatible, NAT64 `64:ff9b::/96` or 6to4 `2002::/16`, is judged by the IPv4 rules on the embedded address; Teredo is not unwrapped), so a name on the list or under a `*.suffix` that DNS points inside is not called. The exception is a host that `allowed-hosts` names as an IPv4 address or as `localhost`: listing it is the configured intent. **Known limitation: DNS rebinding.** The check resolves the name once and the connection resolves it again, so a DNS answer that changes between the two is not caught. Mitigation: list only hosts you control or trust, and restrict the engine's network egress; the connector does not pin the checked address.
- **Messages hide URLs.** Only the host appears in a message, never the path or query, because "secret address" calendar URLs carry their token there. An address of a download is never logged.
- **Times.** The default time zone of the JVM is never used: no `timeZone` means UTC. An all-day value is a date, never midnight. A local time without a zone is *floating* in RFC 5545; the connector reads it in `timeZone` (best guess; there is no other zone to choose). Results carry the offset of `timeZone`.
- **`CREATE_EVENT` writes one event.** An invitation with several events, `VALARM`, attachments, `URL`, `CATEGORIES` and `GEO` are not written; reading ignores them. A time zone must be a region with a registry definition; fixed offsets would need a hand-made `VTIMEZONE`.
- **`RRULE` with `RANGE=THISANDFUTURE`** (a "this and all future" override) is rejected rather than approximated, because a wrong expansion would send people to the wrong meeting.
- **Limits fail, nothing is truncated.** Bytes, events, occurrences and window length are bounded; exceeding one fails the task. The occurrence bound is passed to iCal4j's recurrence generation (`RecurrenceSet.Builder.maxPeriods`), which stops with an error as soon as a rule would produce more, and the connector counts what it keeps in the window, so the cost of a hostile rule is bounded, not just its result.
- **Text output.** The connector cannot store a long `text` as JSON (a connector response is not a process variable), so `includeText` is an opt-in that defaults to `false`; the file variable is the intended carrier. The delegate applies `string-variable-limit`. The code that does it is a copy of the `LongText` class of the PDF connector, ported originally from CIB seven (Apache-2.0); see `NOTICE` and `origin.yml`.
- **WireMock next to the CalDAV container.** A plain HTTPS download and the error shapes of a CalDAV `REPORT` (status codes, redirects, slow and oversized bodies, headers, deep nesting) are reproduced deterministically by WireMock; the happy path of the `REPORT` runs against Radicale. The example's `compose.yaml` serves the team calendar with `wiremock/wiremock:3.13.2`.
- **Engine-internal API.** The connector uses `Context.getProcessEngineConfiguration()` and `Context.getBpmnExecutionContext()` (to find the plugin of the running engine, and the process variables for `documentVariable` and `resultVariable`), `CompositeProcessEnginePlugin` (to find the plugin inside the plugin list Spring Boot builds), `ProcessEngineConfigurationImpl` (`getBeans`, `setBeans`, `getProcessEnginePlugins`) and `AbstractProcessEnginePlugin`. The tests exercise all of them on every verified minor.
- **`PUBLISH` needs an organizer.** RFC 5546 section 3.2.1 requires an `ORGANIZER` in a `PUBLISH`, so `CREATE_EVENT` fails without `organizer` for every method. Names (`organizerName`, an attendee's `name`) with `;`, `,` or `:` are written as quoted parameter values and read back unchanged (tested).
- **Known limitations and their mitigations.**
  - A `DTSTART`, `DTEND` or `RECURRENCE-ID` with a `TZID` that no `VTIMEZONE` of the calendar defines and that is not a known region fails the task, naming the event (by `UID`) and the property but not the `TZID` value. Mitigation: the task fails with an incident naming the event; fix the feed or add its VTIMEZONE. A `TZID` that has a `VTIMEZONE` (even a non-standard one) is read with that definition.
  - No `RANGE=THISANDFUTURE`. Mitigation: the call fails instead of misreading; expand such a calendar outside the engine or ask the producer for single overrides.
  - One event per created calendar. Mitigation: create one file per event.
  - To-do items, journals, alarms and free/busy components are ignored. Mitigation: read them from the document file variable with your own code.
  - No CalDAV discovery. Mitigation: configure the collection URL as a calendar source.
  - Credentials are only Basic or a configured Bearer token. Mitigation: Basic or a Bearer token from a configured source; obtain OAuth tokens outside and set them through the environment subclass.
  - No CalDAV sync or writing. Mitigation: use the CalDAV server's own client or API outside the engine.
  - DNS rebinding (the address is checked before the request and resolved again for it): list only hosts you control or trust and restrict the engine's network egress.

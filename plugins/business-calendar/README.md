# Business Calendar Plugin

Makes ISO 8601 durations of Operaton timers and task due dates count working time, with holidays, split shifts and time zones.

## When to use

Service levels are promised in working time: "answer within 8 working hours", "escalate after 2 working days". Operaton resolves `PT8H` in a timer or in `operaton:dueDate` as wall-clock time, so a task created on Friday 16:00 is due on Saturday 00:00. This plugin registers a business calendar so that the same expression yields Monday 16:00.

- Several named calendars (support desk in Berlin, plant in Chicago), chosen per element.
- Working hours per weekday with any number of ranges (lunch break, shifts), a time zone, and holidays from a list of dates, recurring dates, Easter-relative dates and iCalendar (`.ics`) files.
- Installing it changes nothing until a model selects a calendar or you configure a default.
- A Java API computes the same deadlines in delegates and tests.

Not covered: cron and repeating timers (`timeCycle`, `R3/PT1H`) stay wall-clock (see [Limitations](#limitations)); per-user or per-tenant calendars; resource calendars with availability or absences. Use a timer on a variable date that your own code computes if you need those.

## Installation

Plain engine (the artifact is a `ProcessEnginePlugin`, Operaton stays `provided`):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.business-calendar</groupId>
  <artifactId>business-calendar-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

```java
BusinessCalendarPlugin plugin = new BusinessCalendarPlugin();
plugin.setDefaultCalendar("support");                 // optional
plugin.setCalendarsLines("""
        support.time-zone=Europe/Berlin
        support.working-hours.MON-FRI=08:00-12:00,13:00-17:00
        support.holidays=12-24,12-25,easter+1
        """);
configuration.getProcessEnginePlugins().add(plugin);  // or plugin.addCalendar(WorkingCalendar.builder("support")...build())
```

Spring Boot (auto-configures the plugin from `application.yaml`; the Operaton Spring Boot starter registers every `ProcessEnginePlugin` bean). The starter is active as soon as it is on the classpath and **the engine refuses to start without at least one configured calendar** (a missing configuration is an error, not a silent no-op); set `operaton.extensions.plugin.business-calendar.enabled=false` to switch it off:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.business-calendar</groupId>
  <artifactId>business-calendar-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Shared engine or distribution: put `business-calendar-plugin-0.1.0.jar` into the container's `lib/` and add to `bpm-platform.xml`:

```xml
<plugin>
  <class>io.github.kthoms.operaton.plugin.businesscalendar.BusinessCalendarPlugin</class>
  <properties>
    <property name="defaultCalendar">support</property>
    <property name="calendarsResource">file:/etc/operaton/calendars.properties</property>
  </properties>
</plugin>
```

## Usage

A calendar applies to ISO 8601 durations. Select it in the model with a prefix `@<calendar>:` in the duration, or configure a default calendar for all durations without prefix:

```xml
<!-- default calendar: eight working hours from now -->
<userTask id="handleTicket" name="Handle ticket" operaton:dueDate="PT8H" />

<!-- explicit calendar: the second following working day, same time of day -->
<boundaryEvent id="escalationDue" attachedToRef="handleTicket">
  <timerEventDefinition><timeDuration>@support:P2D</timeDuration></timerEventDefinition>
</boundaryEvent>

<!-- wall-clock time although a default calendar is configured -->
<timeDuration>@none:PT30S</timeDuration>

```

### Choosing the calendar per process

The engine hands the calendar only the duration text, no process definition, so there is no per-process setting. The supported way is an expression that builds the text from a process variable, set when the instance starts:

```xml
<userTask id="handleTicket" operaton:dueDate="${calendarPrefix}PT8H" />
<timeDuration>${calendarPrefix}PT2H</timeDuration>
```

Start with `calendarPrefix` = `@support:` for the support calendar, `@night:` for another, `@none:` for wall-clock time, or `""` to leave the default calendar in charge (tested for due dates and timers). The variable must exist when the element is entered. A timer start event is resolved at deployment without variables, so it needs the prefix written into the model.

It works wherever the engine resolves a duration: timer start events (process and event subprocess), intermediate and boundary events, task listener timeouts, `operaton:dueDate` and `operaton:followUpDate` of user tasks, and `timeDate` with a duration such as `P1D`.

### How durations are counted

| Unit | Meaning |
|---|---|
| `H`, `M` (minutes), `S` | working time: only time inside the working ranges counts; `PT8H` at Friday 16:00 ends Monday 16:00 for a 08:00-12:00, 13:00-17:00 calendar |
| `D` | working days: the same time of day on the n-th following working day (counted from the local date of the start, also when that is a weekend), moved to the next opening if that time is outside the working hours |
| `W`, `M` (months), `Y` | calendar arithmetic in the calendar's time zone, then moved to the next opening if the result is outside the working hours |

Units combine in the order `Y/M/W`, then `D`, then time: `P1DT4H` is one working day, then four working hours. Details that are pinned by tests:

- A range includes its start and excludes its end. Adding working time may end exactly at closing time (16:00 + `PT1H` for a day that closes at 17:00 is 17:00); starting at closing time counts from the next opening.
- A zero duration (`PT0S`, `P0D`) returns the start unchanged, even on a holiday.
- Ranges are measured in elapsed time, so a range that spans a daylight saving change is an hour shorter or longer; days keep the local time of day.
- Absolute dates (`2026-03-07T10:00:00`) and anything that is not a duration are passed to the engine unchanged and are not moved into working time.
- Whenever a calendar applies (selected by prefix, or the default), everything except an absolute date (text starting with a four digit year) is a duration for it. Negative durations (`-PT1H`), lowercase (`pt1h`), fractions other than on seconds and any other malformed text fail with the offending text in the message and never turn into a wall-clock time. An unknown calendar name fails the command that tried to schedule the timer (a process start, an entered activity, a deployment with a timer start event, which then rolls back whole) and rolls it back. Only with `@none:` or without any calendar does the engine's own parser see the text.

### Java API

`WorkingCalendar` is immutable and usable without an engine:

```java
WorkingCalendar support = WorkingCalendar.builder("support")
        .timeZone(ZoneId.of("Europe/Berlin"))
        .workingHours(List.of(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY),
                List.of(TimeRange.parse("08:00-12:00"), TimeRange.parse("13:00-17:00")))
        .holiday(Holidays.parse("12-25"))
        .holidays(IcsHolidays.parse("holidays.ics", text))
        .build();

Instant due = support.plus(Instant.now(), "PT8H");            // same arithmetic as the engine
Instant open = support.nextWorkingInstant(Instant.now());
Duration used = support.workingTimeBetween(created, Instant.now());
boolean working = support.isWorkingTime(Instant.now());
```

In a delegate or a test, `WorkingCalendars.of(processEngine)` returns the calendars of a running engine, `plugin.getCalendars()` those of the plugin you registered:

```java
Instant deadline = WorkingCalendars.of(processEngine).get("support").plus(ClockUtil.getCurrentTime().toInstant(), "PT8H");
```

`WorkingCalendars.of` does not touch the engine's thread-bound `Context`, so it works inside and outside a command on every supported Operaton version.

## Configuration

Plugin properties (setters of `BusinessCalendarPlugin`, all text so that `bpm-platform.xml` can set them):

| Property | Default | Meaning |
|---|---|---|
| `defaultCalendar` | none | Name of the calendar for durations without `@name:`. Without it, only prefixed durations change. |
| `calendarsLines` | none | Calendars as lines of `key=value` (format below). |
| `calendarsResource` | none | Location of a file in the same format: `classpath:/calendars.properties`, `file:/path` or a path. |

Calendars can also be added in code with `addCalendar(WorkingCalendar)`. Calendar names are unique across all three sources, consist of letters, digits, `_` and `-`, and may not be `none`. At least one calendar is required; an invalid configuration fails the engine start.

Spring Boot properties (`operaton.extensions.plugin.business-calendar.*`):

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Registers the plugin. |
| `default-calendar` | string | none | Same as `defaultCalendar`. |
| `calendars.<name>.time-zone` | zone id | required | Zone of the working hours and holidays, for example `Europe/Berlin`. There is no default: an implicit JVM zone would make due dates depend on the host. |
| `calendars.<name>.working-hours.<days>` | ranges | at least one entry | See below. |
| `calendars.<name>.holidays` | list | none | See below. |
| `calendars.<name>.holiday-files` | list | none | `.ics` locations: `classpath:/x.ics`, `file:/x.ics` or a path. |

Format of `calendarsLines` and `calendarsResource` (`#` starts a comment line):

```properties
support.time-zone=Europe/Berlin
support.working-hours.MON-THU=08:00-12:00,13:00-17:00
support.working-hours.FRI=08:00-12:00
support.holidays=2026-12-24,12-25,easter+1,2026-12-28..2027-01-01
support.holiday-files=classpath:/company-closures.ics
```

- `<days>` is a day (`MON` or `MONDAY`), a range of days (`MON-FRI`, ascending; write two entries to wrap over the weekend) or a comma separated list of these. Days without an entry are non-working; a day may appear in only one entry.
- A value is comma separated `HH:mm-HH:mm` ranges that must not overlap; `24:00` is allowed as an end; `off` marks days explicitly as closed.
- Holiday entries: `2026-12-24` (one date), `2026-12-24..2027-01-02` (inclusive range), `12-25` (every year), `easter`, `easter+1`, `easter-2` (relative to Easter Sunday in the Gregorian calendar, at most 100 days away).

### iCalendar files

`IcsHolidays` reads the subset of RFC 5545 that holiday feeds use, and fails loudly on anything in an event that would change which days are holidays:

- `VEVENT` with an all-day `DTSTART` (`DTSTART;VALUE=DATE:20261225` or `DTSTART:20261225`);
- an optional all-day `DTEND` (exclusive, as in the RFC) for multi-day holidays;
- an optional `RRULE` that is exactly `FREQ=YEARLY` (with `INTERVAL=1`, and `BYMONTH`/`BYMONTHDAY` equal to the start date): repeats every year from the start year on;
- `STATUS:CANCELLED` events are skipped; other properties (`SUMMARY`, `UID`, alarms) are ignored.

Timed events, `DURATION`, `RDATE`, `EXDATE`, `EXRULE`, `COUNT`, `UNTIL` and any other `RRULE` are rejected with the file and event named; a file without a `VEVENT` is rejected.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `BusinessCalendarPlugin` | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the `preInit` and `postInit` hooks, where the plugin installs its manager; `WorkingCalendars.of` also reads the manager of a running engine | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.calendar.BusinessCalendar` | interface implemented by `WorkingTimeBusinessCalendar`, which wraps the engine's calendars for the `duration` and `dueDate` types | none: the public API has no business calendar type | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.BusinessCalendarManager` | interface implemented by `WorkingTimeBusinessCalendarManager`, which the plugin installs in place of the engine's manager | none: the public API has no business calendar manager | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar` | `WallClockCycleBusinessCalendar` extends it, because the engine casts its `cycle` calendar to this class | none: the public API has no business calendar type | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.DueDateBusinessCalendar` | the `NAME` constant, to register the wrapped `dueDate` calendar | none: the public API has no business calendar type | no (grandfathered) |
| `org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar` | the `NAME` constant, to register the wrapped `duration` calendar | none: the public API has no business calendar type | no (grandfathered) |
| `org.operaton.bpm.engine.impl.util.ClockUtil` | the start of a working-time duration when no start date is given: the engine clock's current time | none: no clock in the public API | no (grandfathered) |

## Example

[`example/`](example/): a support desk whose tickets are due in 8 working hours and escalate after 2 working days, configured through the Spring Boot starter and run against PostgreSQL. From the extension's root: `cd plugins/business-calendar`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify`.

## Development

```bash
cd plugins/business-calendar   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl business-calendar-plugin -am verify -Doperaton.version=2.1.6   # another minor
```

Unit tests (`WorkingCalendarTest`, `DaylightSavingTest`, `HolidaysTest`, `IcsHolidaysTest`, `CalendarSettingsTest`) are table tests of the arithmetic; the engine tests (`BusinessCalendarEngineTest`, `EngineWithoutDefaultCalendarTest`) run a real embedded engine on H2 with `ClockUtil` fixed to a Friday afternoon and move the clock to the computed instant to let the timer fire.

### Design notes

**How the engine resolves durations (Operaton 2.0, 2.1, 2.2).** There is no per-element calendar name in the engine. Timers call `BusinessCalendarManager#getBusinessCalendar(type.calendarName)` with the timer type (`duration`, `dueDate`, `cycle`) and then `resolveDuedate(String)` or `resolveDuedate(String, Date)` (`TimerDeclarationImpl#resolveAndSetDuedate`); task due and follow-up dates call the `dueDate` calendar with `resolveDuedate(String, Task)` (`TaskDecorator`); a cycle timer's next date calls the `cycle` calendar and casts it to `CycleBusinessCalendar` (`TimerEntity#calculateNewDueDate`). The manager is created in `ProcessEngineConfigurationImpl#initBusinessCalendarManager` and can be replaced with `setBusinessCalendarManager`. The plugin replaces it in `postInit` with a manager that wraps the `duration` and `dueDate` calendars and hands every other reference (including `cycle`, because of that cast) to the engine's own manager.

**Selection by prefix.** The calendar methods receive only the duration text, no execution, process or element (a start timer is resolved at deployment, when no execution exists), so the only context that is the same on every version is the text itself. Hence `@name:`. Reading the current execution from the engine's thread-bound `Context` was rejected: `Context.getProcessEngineConfiguration()` returns null outside a command in Operaton 2.0 and 2.1 and throws `IllegalStateException` in 2.2, and the plugin never calls it.

**Guesses**
- Default calendar is off unless configured, so adding the plugin cannot change the retry or reminder timers of existing models.
- Time zone is mandatory per calendar; working hours are mandatory per calendar.
- Unit semantics (days as working days, weeks/months/years as calendar arithmetic) follow the usual SLA reading; the engine has no precedent.
- Cycle timers stay wall-clock instead of getting a working-time implementation (see Limitations).
- Failing loudly everywhere: an unknown calendar, an unsupported `.ics` construct or an invalid duration throws; nothing falls back to wall-clock time silently.

### Sources and attribution

Fresh implementation; no code is ported (the Easter computation is the public Gregorian computus), so there is no NOTICE.

### Limitations

- `timeCycle` (cron, `R3/PT1H`) is wall-clock, also with a default calendar. A prefix on a cycle expression is rejected with a message that says so, so a model cannot ask for something that is not done.
- The calendar is chosen by the text of the expression, not by process definition or tenant; per process, use a process variable in the expression (see above), per tenant the same.
- A range boundary inside the hour that a daylight saving change skips is the moment of the change; inside the repeated hour it is the first occurrence.
- Spring Boot `working-hours.MON-FRI` cannot be given as an environment variable (`..._WORKINGHOURS_MON_FRI` yields the key `MON_FRI`, which is rejected); use `application.yaml` or a properties source.
- The plugin uses Operaton engine internals (`org.operaton.bpm.engine.impl.calendar`), which are not stable API; that is why every minor is verified by the build before it is claimed.
- One plugin instance serves one engine.
- One scan is bounded by `WorkingCalendar.MAX_SCAN_DAYS` (36 600 days, about 100 years); a calendar without working days in that span fails instead of looping.
- Holidays of the Gregorian calendar only (Easter by the Gregorian rule); `.ics` is the subset above.

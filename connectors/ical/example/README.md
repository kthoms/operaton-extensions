# iCalendar connector - example

A project coordinator asks for a one-hour meeting with colleagues: the process reads the team calendar from the calendar server, finds the first free hour inside working hours (recurring stand-ups count, "free" focus time does not), creates the invitation as a `.ics` file and hands it to a person to send, or ends because the day is booked solid.

## What it shows

Reading a calendar from a URL under the connector's allow-list, computing free time from recurring and one-off events (`FREE_BUSY` with working hours and a minimum duration), creating an invitation (`CREATE_EVENT` with `METHOD:REQUEST`, time zone and attendees) as a file variable, and a calendar host that is not allowed being refused before any request is made.

## Process model

![Meeting scheduling](src/main/resources/bpmn/meeting-scheduling.png)

"Find a free slot in the team calendar" is the `ical` connector with `FREE_BUSY`: it downloads `calendarUrl`, takes the working hours 09:00-17:00 in `timeZone` and the minimum duration `PT1H`, and maps the first free interval to `slotStart` and the number of intervals to `freeSlotCount`. The gateway "Slot found?" checks the count. "Create the invitation" is the `ical` connector with `CREATE_EVENT`: it writes the invitation for that slot to the file variable `invitation`. "Send the invitation to the attendees" is a user task: in production a mail or chat step attaches the file.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper. The compose file starts PostgreSQL (`operaton`/`operaton`, throwaway credentials, loopback only) and a WireMock stand-in for the team calendar on `http://localhost:8089` (it serves `wiremock/__files/team.ics`, see `wiremock/mappings`):

```bash
cd connectors/ical
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
ICAL_ALLOW_INSECURE_HTTP=true ./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080/operaton/app/ (demo / demo)
```

The calendar server of the stand-in speaks plain HTTP on `localhost:8089`, and the connector refuses plain HTTP unless it is allowed. That is why the run command above sets `ICAL_ALLOW_INSECURE_HTTP=true`, and why the integration test sets `allow-insecure-http=true` for its WireMock on loopback: those two are the only places that switch it on. `application.yaml` itself defaults to `allow-insecure-http: false` and `allowed-hosts: localhost:8089` (an entry without a port allows only the default port of the scheme, so the stand-in's port is listed). With the flag on, the connector logs a warning at startup. **To use a real calendar**, leave `ICAL_ALLOW_INSECURE_HTTP` unset, set `ICAL_ALLOWED_HOSTS` to its host (for example `calendar.example.com`; `calendar.example.com:8443` for another port) and start the process with the https address (or `webcal://` address) as `calendarUrl`. A calendar address that is secret by itself is a credential: do not commit it; for one that needs a login or a token use a named calendar source (see the connector's README) instead of putting the secret into the URL.

If port 8080 or 5432 is taken, set `SERVER_PORT` and `SPRING_DATASOURCE_URL` (with the compose port mapping changed to match) before `spring-boot:run` and use that port in the URLs below.

## Walkthrough

The stand-in calendar (all times Europe/Berlin): a daily stand-up 09:30-09:45 on workdays, sprint planning on Monday 2026-03-02 10:00-12:00, focus time that day 13:00-15:00 marked as free, and a team offsite on Tuesday 2026-03-03 09:00-17:00.

1. Happy path. Start "Meeting scheduling" for Monday through the REST API (`/engine-rest` is unauthenticated, loopback only):

   ```bash
   curl -s -X POST http://localhost:8080/engine-rest/process-definition/key/meeting-scheduling/start \
     -H 'Content-Type: application/json' -d '{"variables":{
       "calendarUrl":{"value":"http://localhost:8089/calendars/team.ics"},
       "windowStart":{"value":"2026-03-02"},"windowEnd":{"value":"2026-03-03"},
       "timeZone":{"value":"Europe/Berlin"},"meetingTitle":{"value":"Architecture review"},
       "organizer":{"value":"alice@example.test"},"attendees":{"value":"bob@example.test, carol@example.test"}}}'
   ```

   The instance waits at "Send the invitation to the attendees" in Tasklist. Its variables: `slotStart` is `2026-03-02T12:00:00+01:00` (09:00-09:30 and 09:45-10:00 are shorter than an hour, 10:00-12:00 is planning, the focus time does not block), `busyMinutes` is `135`, and `invitation` is the file `invitation.ics` (download it in Cockpit: `METHOD:REQUEST`, the three addresses, `DTSTART;TZID=Europe/Berlin:20260302T120000`). Complete the task to end the process as "Invitation sent".
2. No free slot. Start again with `"windowStart":"2026-03-03","windowEnd":"2026-03-04"`: the offsite blocks the working day, the gateway takes "no" and the process ends as "No free slot" without an invitation.
3. Error path: set `calendarUrl` to `http://127.0.0.1:8089/calendars/team.ics?token=abc` (a host that is not allowed). The start request fails with `The host '127.0.0.1' is not in allowedHosts`; the stand-in receives no request (`curl http://localhost:8089/__admin/requests`), and the message and the log do not contain the path or the `token`.

## How it works

- `src/main/resources/bpmn/meeting-scheduling.bpmn`: the model; both connector calls are configured by input parameters.
- `src/main/resources/application.yaml`: the connector's configuration (`allowed-hosts`, `allow-insecure-http`, off unless set).
- `wiremock/`: the canned team calendar and its mapping, served by `compose.yaml` and by the integration test. `team.ics` is stored with LF line ends (git normalises text files); the connector reads LF and CRLF alike.
- `IcalApplication`: the plain Spring Boot application; the starter registers the plugin.
- `MeetingSchedulingIT`: the process end to end (below).

## Run the tests

```bash
./mvnw verify   # from connectors/ical: the extension's tests and the example's Testcontainers integration test, Docker required
```

`MeetingSchedulingIT` uses PostgreSQL (Testcontainers) and, because the example's calendar server is only a stand-in, WireMock inside the test with the same mappings as the compose file. It covers the happy path (the slot, the busy minutes, the invitation file), the booked-solid day and the refused host.

# Business Calendar Plugin - example

A support desk in Berlin handles tickets that are due after 8 working hours and escalate to the support leads after 2 working days; the desk works Monday to Friday 08:00-12:00 and 13:00-17:00 and is closed on public holidays.

## What it shows

- The starter (`business-calendar-plugin-spring-boot-starter`) configured only through `application.yaml`: the calendar `support` is the default, so `operaton:dueDate="PT8H"` means eight working hours.
- A boundary timer that selects the calendar explicitly with `@support:P2D` (two working days) and fires at the computed instant.

## Process model

![Support ticket](src/main/resources/bpmn/support-ticket.png)

`src/main/resources/bpmn/support-ticket.bpmn`: Ticket received, Handle ticket (due in `PT8H`) with an interrupting boundary timer `@support:P2D` leading to Review escalated ticket (due in `PT2H`), and the end events Ticket resolved and Ticket escalated.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd plugins/business-calendar                                  # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL :5432 (operaton / operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Happy path: start `support-ticket` in Cockpit on a Friday at 16:00. The task "Handle ticket" is due on Monday 16:00 (1 hour on Friday, 7 hours on Monday), the escalation job on Tuesday 16:00. Completing the task ends the instance and removes the timer.
Escalation path: leave the task open; the timer fires on Tuesday 16:00, the task is replaced by "Review escalated ticket", due 2 working hours later (Wednesday 09:00).
Error path: a model that names a calendar that does not exist (`@suport:PT1H`) is refused with the known names in the message: at deployment when it is on a timer start event (the only timer resolved then, and what the IT deploys), when the process or activity with the timer or due date is started otherwise (the instance start fails and rolls back).

The integration test fixes the clock to Friday 2026-03-06 16:00 (Berlin) with `ClockUtil`, so the dates above are exact.

## How it works

| Where | What |
|---|---|
| `support-ticket.bpmn`, `handleTicket` | `operaton:dueDate="PT8H"`, resolved with the default calendar |
| `support-ticket.bpmn`, `escalationDue` | `<timeDuration>@support:P2D</timeDuration>`, resolved with the named calendar |
| `application.yaml` | `operaton.extensions.plugin.business-calendar.*`: default calendar, working hours, holidays |
| `ExampleApplicationIT` | the three scenarios above against PostgreSQL |

## Run the tests

```bash
# from the extension's root: the extension's tests and the example's integration tests
./mvnw verify          # Testcontainers (PostgreSQL); on Colima export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

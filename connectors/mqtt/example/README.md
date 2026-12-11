# MQTT connector — example

A cold-chain monitor: a temperature reading published by a sensor starts a process; a reading above 8 °C publishes an alarm to MQTT after the engine transaction committed and waits for a technician to acknowledge it with another MQTT message.

## What it shows

- an inbound subscription that starts the process from `coldchain/+/reading` and takes business key, variables and the sensor name (the second topic level) from the message (`application.yaml`); a message that is not a reading goes to `deadletter/readings`;
- the `mqtt-publish` connector publishing the alarm with QoS 1 and a JSON body after the commit; the broker receives it with the process properties as MQTT 5 user properties (`Task_PublishAlarm`);
- a second subscription that correlates the acknowledgement message to the waiting process by business key (`Catch_AlarmAcknowledged`);
- that the engine acknowledges an MQTT message only after the process was started or the message correlated.

## Process model

![Cold-chain reading](src/main/resources/bpmn/cold-chain-reading.png)

Start with a reading, a gateway on the temperature, an alarm publication for a reading above the limit followed by the wait for the acknowledgement message, and two end events (`src/main/resources/bpmn/cold-chain-reading.bpmn`).

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/mqtt                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), Mosquitto 1883 (anonymous, example only)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Watch the alarms in one terminal (any MQTT client works; this one runs in the broker container):

```bash
docker compose -f example/compose.yaml exec mosquitto mosquitto_sub -t 'coldchain/alerts' -t 'deadletter/#' -v
```

Happy path, a reading within limits ends at once, a reading above the limit raises an alarm and waits:

```bash
docker compose -f example/compose.yaml exec mosquitto mosquitto_pub -q 1 -t coldchain/freezer-1/reading -m '{"readingId":"r-1","celsius":-18.2}'
docker compose -f example/compose.yaml exec mosquitto mosquitto_pub -q 1 -t coldchain/dock-2/reading -m '{"readingId":"r-2","celsius":9.7}'
```

The second reading shows up as the message on `coldchain/alerts` and as a running instance `r-2` in Cockpit (waiting at "Alarm acknowledged"). Acknowledge it:

```bash
docker compose -f example/compose.yaml exec mosquitto mosquitto_pub -q 1 -t coldchain/ack -m '{"readingId":"r-2"}'
```

Error path, a message that is not a reading is poison: it is parked on the dead-letter topic with the reason as a user property, and the subscription goes on:

```bash
docker compose -f example/compose.yaml exec mosquitto mosquitto_pub -q 1 -t coldchain/dock-3/reading -m 'temperature is high'
```

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.mqtt` | the broker and the `readings` and `acknowledgements` subscriptions |
| `cold-chain-reading.bpmn`, `Task_PublishAlarm` | the `mqtt-publish` connector |
| `cold-chain-reading.bpmn`, `Catch_AlarmAcknowledged` | the message the second subscription correlates |
| `ColdChainIT` | the three scenarios above end to end |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL, Mosquitto) integration test, Docker required
```

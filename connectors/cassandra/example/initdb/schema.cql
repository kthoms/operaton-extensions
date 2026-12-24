-- Copyright 2026 the Operaton Extensions contributors
-- SPDX-License-Identifier: Apache-2.0

-- Schema and reference data of the example: a keyspace for one cold-chain monitoring service.
CREATE KEYSPACE IF NOT EXISTS sensors WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 1};

CREATE TABLE IF NOT EXISTS sensors.devices (
    device_id text PRIMARY KEY,
    name text,
    alert_above double
);

CREATE TABLE IF NOT EXISTS sensors.events_seen (
    event_id text PRIMARY KEY,
    device_id text,
    status text
);

CREATE TABLE IF NOT EXISTS sensors.readings (
    device_id text,
    ts timestamp,
    reading double,
    PRIMARY KEY ((device_id), ts)
) WITH CLUSTERING ORDER BY (ts DESC);

CREATE TABLE IF NOT EXISTS sensors.latest_readings (
    device_id text PRIMARY KEY,
    ts timestamp,
    reading double
);

INSERT INTO sensors.devices (device_id, name, alert_above) VALUES ('d-100', 'Cold room', 8.0);
INSERT INTO sensors.devices (device_id, name, alert_above) VALUES ('d-200', 'Boiler', 90.0);

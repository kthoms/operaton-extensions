/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra.example;

import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.config.DefaultDriverOption;
import com.datastax.oss.driver.api.core.config.DriverConfigLoader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.cassandra.CassandraContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the sensor-reading-intake process end to end: PostgreSQL for the engine, Cassandra (schema from initdb) for the data. */
@SpringBootTest
@Testcontainers
// close the context (engine, job executor, sessions) before the containers stop: no kill of the forked JVM at shutdown
@DirtiesContext
class ExampleApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static CassandraContainer cassandra = new CassandraContainer("cassandra:5")
            .withEnv("MAX_HEAP_SIZE", "512M")
            .withEnv("HEAP_NEWSIZE", "128M");

    static CqlSession admin;

    /** Runs before the Spring context exists: the connector's session needs the keyspace to be there. */
    @DynamicPropertySource
    static void businessDatabase(DynamicPropertyRegistry registry) throws IOException {
        admin = CqlSession.builder()
                .addContactPoint(cassandra.getContactPoint())
                .withLocalDatacenter(cassandra.getLocalDatacenter())
                .withConfigLoader(DriverConfigLoader.programmaticBuilder()
                        .withDuration(DefaultDriverOption.REQUEST_TIMEOUT, Duration.ofMinutes(2))
                        .build())
                .build();
        String script = Files.readString(Path.of("initdb", "schema.cql"));
        Arrays.stream(script.split(";"))
                .map(ExampleApplicationIT::withoutComments)
                .filter(statement -> !statement.isBlank())
                .forEach(admin::execute);
        String prefix = "operaton.extensions.connector.cassandra.connections.default.";
        registry.add(
                prefix + "contact-points",
                () -> cassandra.getContactPoint().getHostString() + ":"
                        + cassandra.getContactPoint().getPort());
        registry.add(prefix + "local-datacenter", cassandra::getLocalDatacenter);
        // the container is reached over the Docker host's address, which is not always loopback
        registry.add(prefix + "allow-insecure-transport", () -> "true");
    }

    private static String withoutComments(String statement) {
        return Arrays.stream(statement.split("\n"))
                .filter(line -> !line.strip().startsWith("--"))
                .reduce("", (a, b) -> a + b + "\n")
                .strip();
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @AfterAll
    static void closeAdmin() {
        admin.close();
    }

    @BeforeEach
    void resetData() {
        admin.execute("TRUNCATE sensors.events_seen");
        admin.execute("TRUNCATE sensors.readings");
        admin.execute("TRUNCATE sensors.latest_readings");
    }

    private ProcessInstance receive(String eventId, String deviceId, String ts, double reading) {
        return runtimeService.startProcessInstanceByKey(
                "sensor-reading-intake",
                Map.of("eventId", eventId, "deviceId", deviceId, "ts", ts, "reading", reading));
    }

    private String endEvent(ProcessInstance instance) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .filter(id -> Arrays.asList("readingStored", "alertRaised", "duplicateIgnored", "deviceRejected")
                        .contains(id))
                .findFirst()
                .orElseThrow();
    }

    private long readings(String deviceId) {
        return admin.execute("SELECT count(*) FROM sensors.readings WHERE device_id = '" + deviceId + "'")
                .one()
                .getLong(0);
    }

    @Test
    void aReadingWithinTheLimitIsStoredInBothTables() {
        String eventId = "evt-" + UUID.randomUUID();

        ProcessInstance instance = receive(eventId, "d-100", "2026-12-24T10:15:30Z", 4.5);

        assertThat(instance.isEnded()).isTrue();
        assertThat(endEvent(instance)).isEqualTo("readingStored");
        assertThat(readings("d-100")).isEqualTo(1);
        var latest = admin.execute("SELECT ts, reading FROM sensors.latest_readings WHERE device_id = 'd-100'")
                .one();
        assertThat(latest.getInstant("ts")).isEqualTo(Instant.parse("2026-12-24T10:15:30Z"));
        assertThat(latest.getDouble("reading")).isEqualTo(4.5);
        var claim = admin.execute(
                        "SELECT device_id, status FROM sensors.events_seen WHERE event_id = '" + eventId + "'")
                .one();
        assertThat(claim.getString("device_id")).isEqualTo("d-100");
        assertThat(claim.getString("status")).isEqualTo("STORED");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("markedStored")
                        .singleResult()
                        .getValue())
                .isEqualTo(true);
    }

    @Test
    void aReadingOverTheLimitOfTheDeviceRaisesAnAlertAndIsStoredAsWell() {
        ProcessInstance instance = receive("evt-" + UUID.randomUUID(), "d-100", "2026-12-24T10:20:00Z", 11.25);

        assertThat(endEvent(instance)).isEqualTo("alertRaised");
        assertThat(readings("d-100")).isEqualTo(1);
    }

    @Test
    void theLimitIsPerDevice() {
        // 11.25 alerts the cold room (limit 8) but is nothing for the boiler (limit 90)
        ProcessInstance boiler = receive("evt-" + UUID.randomUUID(), "d-200", "2026-12-24T10:20:00Z", 11.25);

        assertThat(endEvent(boiler)).isEqualTo("readingStored");
    }

    @Test
    void aRedeliveredEventIsIgnoredAndWritesNothingTwice() {
        // a retry after a lost acknowledgement runs the process again with the same event id
        String eventId = "evt-" + UUID.randomUUID();
        receive(eventId, "d-100", "2026-12-24T10:15:30Z", 4.5);

        ProcessInstance again = receive(eventId, "d-100", "2026-12-24T10:15:30Z", 4.5);

        assertThat(endEvent(again)).isEqualTo("duplicateIgnored");
        assertThat(readings("d-100")).isEqualTo(1);
    }

    @Test
    void aClaimedButUnfinishedEventIsCompletedByItsRedelivery() {
        // an earlier attempt claimed the event and then failed before it wrote the reading; the claim is written as
        // the process writes it, a lightweight transaction (a plain write mixed with LWTs on one row can lose to the
        // Paxos timestamp when the clocks of client and server differ)
        String eventId = "evt-" + UUID.randomUUID();
        assertThat(admin.execute("INSERT INTO sensors.events_seen (event_id, device_id, status) VALUES ('" + eventId
                                + "', 'd-100', 'RECEIVED') IF NOT EXISTS")
                        .wasApplied())
                .isTrue();
        assertThat(readings("d-100")).isZero();

        ProcessInstance retry = receive(eventId, "d-100", "2026-12-24T10:15:30Z", 4.5);

        assertThat(endEvent(retry)).isEqualTo("readingStored");
        assertThat(readings("d-100")).isEqualTo(1);
        assertThat(admin.execute("SELECT status FROM sensors.events_seen WHERE event_id = '" + eventId + "'")
                        .one()
                        .getString(0))
                .isEqualTo("STORED");
        // and now it is a duplicate
        assertThat(endEvent(receive(eventId, "d-100", "2026-12-24T10:15:30Z", 4.5)))
                .isEqualTo("duplicateIgnored");
        assertThat(readings("d-100")).isEqualTo(1);
    }

    @Test
    void anUnknownDeviceIsRejectedBeforeTheEventIsClaimed() {
        String eventId = "evt-" + UUID.randomUUID();

        ProcessInstance instance = receive(eventId, "d-999", "2026-12-24T10:15:30Z", 1.0);

        assertThat(endEvent(instance)).isEqualTo("deviceRejected");
        assertThat(readings("d-999")).isZero();
        assertThat(admin.execute("SELECT event_id FROM sensors.events_seen WHERE event_id = '" + eventId + "'")
                        .all())
                .isEmpty();
    }

    @Test
    void newerReadingsOfADeviceAreKeptNewestFirst() {
        receive("evt-" + UUID.randomUUID(), "d-100", "2026-12-24T10:00:00Z", 1.0);
        receive("evt-" + UUID.randomUUID(), "d-100", "2026-12-24T11:00:00Z", 2.0);

        var rows = admin.execute("SELECT reading FROM sensors.readings WHERE device_id = 'd-100'")
                .all();

        assertThat(rows).extracting(row -> row.getDouble("reading")).containsExactly(2.0, 1.0);
    }
}

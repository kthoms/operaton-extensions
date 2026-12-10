/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.auditexport.internal.EventEncoder;
import io.github.kthoms.operaton.plugin.auditexport.internal.SyslogSettings;
import io.github.kthoms.operaton.plugin.auditexport.internal.SyslogTcpSink;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/** Receiver that stops reading, receiver that refuses for good, shutdown in the middle of a batch, crash before the cursor write. */
class DeliveryFailureModesTest {

    private final TestEngines engines = new TestEngines();

    @AfterEach
    void tearDown() {
        engines.close();
    }

    private static AuditEvent bigEvent(int i, String padding) {
        return new AuditEvent(
                "id-" + i,
                Instant.parse("2026-12-10T08:15:30Z"),
                "default",
                "op",
                "alice",
                "Admin",
                "Task",
                "Claim",
                "assignee",
                padding,
                padding,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    @Test
    void aTcpReceiverThatAcceptsButNeverReadsFailsTheBatchAtTheDeadlineAndFreesTheWriter() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            List<Socket> accepted = new ArrayList<>();
            Thread acceptor = new Thread(() -> {
                try {
                    while (true) {
                        accepted.add(silent.accept()); // held open, never read
                    }
                } catch (java.io.IOException e) {
                    // server closed at the end of the test
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            EventEncoder encoder =
                    new EventEncoder(AuditFormat.JSON, new SyslogSettings(13, 5, "operaton", "node-1"), "2.x");
            SyslogTcpSink sink = new SyslogTcpSink(
                    "127.0.0.1", silent.getLocalPort(), encoder, SyslogTcpSink.Framing.NEWLINE, Duration.ofSeconds(2));
            String padding = "x".repeat(60_000);
            List<AuditEvent> batch = new ArrayList<>();
            for (int i = 0; i < 400; i++) { // about 48 MB: larger than any loopback socket buffer
                batch.add(bigEvent(i, padding));
            }

            long start = System.nanoTime();
            assertThatThrownBy(() -> sink.send(batch))
                    .isInstanceOf(AuditExportException.class)
                    .hasMessageContaining("exceeded 2000 ms");
            long tookMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertThat(tookMillis).isBetween(1_900L, 10_000L);
            // the blocked writer was released by the close: a second send runs on the same single writer thread
            // and hits the deadline again instead of queueing forever behind the first
            long second = System.nanoTime();
            assertThatThrownBy(() -> sink.send(batch)).isInstanceOf(AuditExportException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - second).toMillis()).isLessThan(10_000L);
            sink.close();
            for (Socket s : accepted) {
                s.close();
            }
        }
    }

    @Test
    void aReceiverThatRefusesPermanentlyKeepsTheCursorAndEveryCycleFailsTheSameWay() {
        AuditExportPlugin plugin = new AuditExportPlugin();
        plugin.setInitialPosition("oldest");
        plugin.setCommitLagMillis(0);
        plugin.setPollIntervalMillis(3_600_000);
        plugin.setMaxBackoffMillis(3_600_000);
        plugin.setSinkType("syslog-tcp");
        plugin.setSyslogHost("127.0.0.1");
        plugin.setSyslogPort(1);
        plugin.setSyslogTimeoutMillis(1000);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        String cursor = engine.getManagementService().getProperties().get("audit-export.cursor.default");

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(plugin::exportNow)
                    .isInstanceOf(AuditExportException.class)
                    .hasMessageContaining("127.0.0.1:1");
        }

        assertThat(engine.getManagementService().getProperties().get("audit-export.cursor.default"))
                .isEqualTo(cursor);
    }

    @Test
    void aCrashBetweenSendAndCursorWriteSendsTheBatchAgainWithTheSameIds() {
        RecordingSink sink = new RecordingSink();
        AuditExportPlugin plugin = ExportCursorTest.plugin(sink);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        String before = engine.getManagementService().getProperties().get("audit-export.cursor.default");

        int first = plugin.exportNow();
        // the crash: the sink got the batch, the cursor write did not happen (restored without an authenticated
        // user, so the engine logs no operation log row for the restore itself)
        engine.getManagementService().setProperty("audit-export.cursor.default", before);
        int second = plugin.exportNow();

        assertThat(first).isPositive();
        assertThat(second).isEqualTo(first);
        List<String> ids = sink.ids();
        assertThat(ids.subList(0, first)).containsExactlyElementsOf(ids.subList(first, ids.size()));
        assertThat(sink.events().subList(0, first)).isEqualTo(sink.events().subList(first, ids.size()));
    }

    /** A sink that blocks inside send until it is interrupted, like a write stuck on a full socket buffer. */
    private static final class BlockingSink implements AuditSink {
        final CountDownLatch entered = new CountDownLatch(1);
        volatile boolean interrupted;
        volatile boolean closed;

        @Override
        public String describe() {
            return "blocking";
        }

        @Override
        public void send(List<AuditEvent> batch) {
            entered.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                interrupted = true;
                Thread.currentThread().interrupt();
                throw new AuditExportException("interrupted by shutdown", e);
            }
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    @Test
    void closingTheEngineWhileASendIsBlockedInterruptsItAndReturnsWithinTheShutdownBound() throws Exception {
        BlockingSink sink = new BlockingSink();
        AuditExportPlugin plugin = new AuditExportPlugin();
        plugin.setSink(sink);
        plugin.setInitialPosition("oldest");
        plugin.setCommitLagMillis(0);
        plugin.setPollIntervalMillis(50);
        plugin.setMaxBackoffMillis(200);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        assertThat(sink.entered.await(30, TimeUnit.SECONDS)).isTrue();
        String threadName = "audit-export-" + engine.getName();

        long start = System.nanoTime();
        engine.close();
        long tookMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

        assertThat(tookMillis).isLessThan(20_000L);
        assertThat(sink.interrupted).isTrue();
        assertThat(sink.closed).isTrue();
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(Thread.getAllStackTraces().keySet())
                        .noneMatch(t -> t.getName().equals(threadName)));
    }
}

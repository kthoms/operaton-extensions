/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.UserOperationLogEntry;

/** The sinks end to end: a real engine's operation log arrives at an in-test receiver in every format and transport. */
class TransportExportTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode parse(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("not JSON: " + json, e);
        }
    }

    private final TestEngines engines = new TestEngines();
    private final List<AutoCloseable> receivers = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        engines.close();
        for (AutoCloseable receiver : receivers) {
            receiver.close();
        }
    }

    private <T extends AutoCloseable> T track(T receiver) {
        receivers.add(receiver);
        return receiver;
    }

    private static AuditExportPlugin base() {
        AuditExportPlugin plugin = new AuditExportPlugin();
        plugin.setInitialPosition("oldest");
        plugin.setCommitLagMillis(0);
        plugin.setPollIntervalMillis(3_600_000);
        plugin.setMaxBackoffMillis(3_600_000);
        plugin.setSyslogHostname("node-1");
        plugin.setCefDeviceVersion("2.x");
        return plugin;
    }

    private static List<String> rowIds(ProcessEngine engine) {
        return engine.getHistoryService().createUserOperationLogQuery().list().stream()
                .filter(e -> !"audit-export".equals(e.getUserId()))
                .map(UserOperationLogEntry::getId)
                .toList();
    }

    private ProcessEngine engineWithActivity(AuditExportPlugin plugin) {
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        TestEngines.runApproval(engine, "alice");
        TestEngines.grantRead(engine, "admin", "bob");
        return engine;
    }

    @Test
    void httpJsonDeliversTheBatchWithTheCredentialsAndHeaders() {
        HttpReceiver receiver = track(new HttpReceiver());
        AuditExportPlugin plugin = base();
        plugin.setHttpUrl(receiver.url("/siem/events?index=audit"));
        plugin.setHttpAuthorization("Splunk s3cret");
        plugin.setHttpHeadersLines("X-Tenant=acme");
        ProcessEngine engine = engineWithActivity(plugin);

        plugin.exportNow();

        assertThat(receiver.requests).hasSize(1);
        HttpReceiver.Request request = receiver.requests.get(0);
        assertThat(request.path()).isEqualTo("/siem/events?index=audit");
        assertThat(request.contentType()).isEqualTo("application/json");
        assertThat(request.authorization()).isEqualTo("Splunk s3cret");
        assertThat(request.headers().get("X-tenant")).containsExactly("acme");
        JsonNode events = parse(request.body());
        List<String> ids = new ArrayList<>();
        events.forEach(e -> ids.add(e.get("id").asText()));
        assertThat(ids).containsExactlyInAnyOrderElementsOf(rowIds(engine));
        JsonNode authorization = java.util.stream.StreamSupport.stream(events.spliterator(), false)
                .filter(e -> e.get("entityType").asText().equals("Authorization")
                        && e.get("property").asText().equals("permissions"))
                .findFirst()
                .orElseThrow();
        assertThat(authorization.get("userId").asText()).isEqualTo("admin");
        assertThat(authorization.get("operationType").asText()).isEqualTo("Create");
    }

    @Test
    void anHttpErrorKeepsTheCursorSoTheSameEventsArriveAgainAndNeverAfterwards() {
        HttpReceiver receiver = track(new HttpReceiver());
        AuditExportPlugin plugin = base();
        plugin.setHttpUrl(receiver.url("/ingest"));
        ProcessEngine engine = engineWithActivity(plugin);
        receiver.failNext(2, 503);

        assertThatThrownBy(plugin::exportNow)
                .isInstanceOf(AuditExportException.class)
                .hasMessageContaining("status 503")
                .hasMessageContaining("/ingest");
        assertThatThrownBy(plugin::exportNow).isInstanceOf(AuditExportException.class);
        int delivered = plugin.exportNow();
        int again = plugin.exportNow();

        assertThat(receiver.requests).hasSize(3);
        assertThat(receiver.requests.get(0).body())
                .isEqualTo(receiver.requests.get(2).body());
        assertThat(delivered).isEqualTo(rowIds(engine).size());
        assertThat(again).isZero();
        assertThat(receiver.requests).hasSize(3);
    }

    @Test
    void aRedirectIsAFailureAndCredentialsAreNotForwarded() {
        HttpReceiver receiver = track(new HttpReceiver());
        AuditExportPlugin plugin = base();
        plugin.setHttpUrl(receiver.url("/ingest"));
        plugin.setHttpAuthorization("Bearer t");
        engineWithActivity(plugin);
        receiver.failNext(1, 302);

        assertThatThrownBy(plugin::exportNow).hasMessageContaining("status 302");
        assertThat(receiver.requests).hasSize(1);
    }

    @Test
    void anUnreachableReceiverIsAFailureNamingTheHostButNotTheQuery() {
        AuditExportPlugin plugin = base();
        plugin.setHttpUrl("http://127.0.0.1:1/ingest?token=topsecret");
        plugin.setHttpTimeoutMillis(2000);
        engineWithActivity(plugin);

        assertThatThrownBy(plugin::exportNow)
                .isInstanceOf(AuditExportException.class)
                .hasMessageContaining("127.0.0.1:1/ingest")
                .satisfies(e -> assertThat(String.valueOf(e.getMessage())).doesNotContain("topsecret"));
    }

    @Test
    void httpCefSendsOneLinePerEvent() {
        HttpReceiver receiver = track(new HttpReceiver());
        AuditExportPlugin plugin = base();
        plugin.setHttpUrl(receiver.url("/cef"));
        plugin.setFormat("cef");
        ProcessEngine engine = engineWithActivity(plugin);

        plugin.exportNow();

        HttpReceiver.Request request = receiver.requests.get(0);
        assertThat(request.contentType()).startsWith("text/plain");
        List<String> lines = request.body().lines().toList();
        assertThat(lines)
                .hasSize(rowIds(engine).size())
                .allSatisfy(l -> assertThat(l).startsWith("CEF:0|Operaton|"));
        assertThat(lines).anyMatch(l -> l.contains("|Authorization.Create|") && l.contains("suser=admin"));
    }

    @Test
    void syslogTcpOctetCountingFramesEachRfc5424MessageWithItsByteLength() {
        TcpSyslogReceiver receiver = track(new TcpSyslogReceiver());
        AuditExportPlugin plugin = base();
        plugin.setSinkType("syslog-tcp");
        plugin.setSyslogHost("127.0.0.1");
        plugin.setSyslogPort(receiver.port());
        plugin.setFormat("rfc5424");
        ProcessEngine engine = engineWithActivity(plugin);

        plugin.exportNow();

        await().atMost(Duration.ofSeconds(10)).until(() -> receiver.connections.size() == 1);
        List<String> messages = TcpSyslogReceiver.octetCounted(receiver.connections.get(0));
        assertThat(messages).hasSize(rowIds(engine).size());
        assertThat(messages)
                .allSatisfy(m -> assertThat(m)
                        .matches("^<109>1 \\S+ node-1 operaton - \\S+ \\[operatonAudit@32473 id=\\\"\\d+\\\".*\\]$"));
    }

    @Test
    void syslogTcpNewlineFramingCarriesJsonAsTheMessage() {
        TcpSyslogReceiver receiver = track(new TcpSyslogReceiver());
        AuditExportPlugin plugin = base();
        plugin.setSinkType("syslog-tcp");
        plugin.setSyslogHost("127.0.0.1");
        plugin.setSyslogPort(receiver.port());
        plugin.setSyslogTcpFraming("newline");
        plugin.setSyslogFacility(4);
        plugin.setSyslogSeverity(6);
        ProcessEngine engine = engineWithActivity(plugin);

        plugin.exportNow();

        await().atMost(Duration.ofSeconds(10)).until(() -> receiver.connections.size() == 1);
        List<String> lines = receiver.connections.get(0).lines().toList();
        assertThat(lines)
                .hasSize(rowIds(engine).size())
                .allSatisfy(l -> assertThat(l).startsWith("<38>1 "));
        assertThat(lines).allSatisfy(l -> {
            assertThat(l).doesNotContain("[operatonAudit@");
            String json = l.substring(l.indexOf(" - {") + 3);
            assertThat(parse(json).get("id").asText()).isNotBlank();
        });
    }

    @Test
    void anUnreachableSyslogTcpReceiverFailsTheCycle() {
        AuditExportPlugin plugin = base();
        plugin.setSinkType("syslog-tcp");
        plugin.setSyslogHost("127.0.0.1");
        plugin.setSyslogPort(1);
        plugin.setSyslogTimeoutMillis(2000);
        engineWithActivity(plugin);

        assertThatThrownBy(plugin::exportNow)
                .isInstanceOf(AuditExportException.class)
                .hasMessageContaining("syslog TCP send to 127.0.0.1:1");
    }

    @Test
    void syslogUdpSendsOneDatagramPerEvent() {
        UdpSyslogReceiver receiver = track(new UdpSyslogReceiver());
        AuditExportPlugin plugin = base();
        plugin.setSinkType("syslog-udp");
        plugin.setSyslogHost("127.0.0.1");
        plugin.setSyslogPort(receiver.port());
        plugin.setFormat("cef");
        ProcessEngine engine = engineWithActivity(plugin);

        plugin.exportNow();

        await().atMost(Duration.ofSeconds(10))
                .until(() -> receiver.messages.size() == rowIds(engine).size());
        assertThat(receiver.messages)
                .allSatisfy(m -> assertThat(m).startsWith("<109>1 ").contains(" CEF:0|Operaton|"));
    }

    @Test
    void anEventLargerThanTheUdpLimitFailsInsteadOfBeingCut() {
        UdpSyslogReceiver receiver = track(new UdpSyslogReceiver());
        AuditExportPlugin plugin = base();
        plugin.setSinkType("syslog-udp");
        plugin.setSyslogHost("127.0.0.1");
        plugin.setSyslogPort(receiver.port());
        plugin.setSyslogMaxMessageBytes(480);
        ProcessEngine engine = engines.build(TestEngines.newDatabase(), plugin);
        TestEngines.deployTaskProcess(engine);
        engine.getIdentityService().setAuthenticatedUserId("alice");
        try {
            engine.getRuntimeService().startProcessInstanceByKey("approval");
            String taskId =
                    engine.getTaskService().createTaskQuery().singleResult().getId();
            engine.getTaskService().setAssignee(taskId, "x".repeat(240));
            engine.getTaskService().setOwner(taskId, "y".repeat(240));
        } finally {
            engine.getIdentityService().clearAuthentication();
        }

        assertThatThrownBy(plugin::exportNow)
                .isInstanceOf(AuditExportException.class)
                .hasMessageContaining("syslogMaxMessageBytes=480");
    }
}

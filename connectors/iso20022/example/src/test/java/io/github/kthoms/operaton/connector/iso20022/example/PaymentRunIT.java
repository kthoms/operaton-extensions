/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The month-end payment run end to end against PostgreSQL: the process is started and its payment file downloaded over
 * the engine's REST API, the bank statement is imported through the engine services.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class PaymentRunIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Value("${local.server.port}")
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private final HttpClient http = HttpClient.newHttpClient();

    private URI rest(String path) {
        return URI.create("http://127.0.0.1:" + port + "/engine-rest" + path);
    }

    private String startRunOverRest() throws Exception {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(rest("/process-definition/key/month-end-payment-run/start"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        String body = response.body();
        int start = body.indexOf("\"id\":\"") + 6;
        return body.substring(start, body.indexOf('"', start));
    }

    private Task task(String instanceId, String key) {
        Task task = taskService
                .createTaskQuery()
                .processInstanceId(instanceId)
                .taskDefinitionKey(key)
                .singleResult();
        assertThat(task).as("user task " + key).isNotNull();
        return task;
    }

    /** Runs the process to the statement import and returns the instance id. */
    private String runToStatementImport() throws Exception {
        String instance = startRunOverRest();
        taskService.complete(task(instance, "sendToBank").getId());
        task(instance, "importStatement");
        return instance;
    }

    private void importStatement(String instance, byte[] statement) {
        runtimeService.setVariable(
                instance,
                "statement",
                Variables.fileValue("camt053.xml").file(statement).create());
        taskService.complete(task(instance, "importStatement").getId());
    }

    private static byte[] fixture() throws IOException {
        try (InputStream in = PaymentRunIT.class.getResourceAsStream("/camt053-month-end.xml")) {
            return in.readAllBytes();
        }
    }

    private Object historicVariable(String instance, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance)
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private boolean finished(String instance) {
        return historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance)
                        .finished()
                        .count()
                == 1;
    }

    @Test
    void generatesAValidPaymentFileThatTheRestApiServes() throws Exception {
        String instance = startRunOverRest();

        assertThat(runtimeService.getVariable(instance, "paymentCount")).isEqualTo(5);
        assertThat((BigDecimal) runtimeService.getVariable(instance, "controlSum"))
                .isEqualByComparingTo("2130.15");
        HttpResponse<String> file = http.send(
                HttpRequest.newBuilder(rest("/process-instance/" + instance + "/variables/paymentFile/data"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(file.statusCode()).isEqualTo(200);
        assertThat(file.body())
                .contains("urn:iso:std:iso:20022:tech:xsd:pain.001.001.09")
                .contains("<MsgId>RUN-2026-12</MsgId>")
                .contains("<NbOfTxs>5</NbOfTxs>")
                .contains("<CtrlSum>2130.15</CtrlSum>")
                .contains("<EndToEndId>INV-2026-1005</EndToEndId>")
                .contains("<IBAN>DE89370400440532013000</IBAN>");
        assertThat(task(instance, "sendToBank")).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void reconcilesTheStatementAndHandsTheDifferencesToAccounting() throws Exception {
        String instance = runToStatementImport();

        importStatement(instance, fixture());

        assertThat(runtimeService.getVariable(instance, "entryCount")).isEqualTo(6);
        assertThat(runtimeService.getVariable(instance, "matchedCount")).isEqualTo(4);
        assertThat((List<String>) runtimeService.getVariable(instance, "unmatchedPayments"))
                .containsExactly("INV-2026-1005");
        assertThat((List<String>) runtimeService.getVariable(instance, "unmatchedEntries"))
                .containsExactly("0004", "0005");
        assertThat(runtimeService.getVariable(instance, "differenceCount")).isEqualTo(3);
        Task clear = task(instance, "clearDifferences");
        assertThat(finished(instance)).isFalse();

        taskService.complete(clear.getId());

        assertThat(finished(instance)).isTrue();
    }

    @Test
    void aStatementThatMatchesEveryPaymentEndsTheRunWithoutAReview() throws Exception {
        String instance = runToStatementImport();
        StringBuilder entries = new StringBuilder();
        String[][] debits = {
            {"INV-2026-1001", "1250.00"},
            {"INV-2026-1002", "99.90"},
            {"INV-2026-1003", "100.00"},
            {"INV-2026-1004", "200.00"},
            {"INV-2026-1005", "480.25"}
        };
        for (int i = 0; i < debits.length; i++) {
            entries.append("""
                    <Ntry><NtryRef>%d</NtryRef><Amt Ccy="EUR">%s</Amt><CdtDbtInd>DBIT</CdtDbtInd>
                      <Sts><Cd>BOOK</Cd></Sts><BookgDt><Dt>2026-12-29</Dt></BookgDt>
                      <NtryDtls><TxDtls><Refs><EndToEndId>%s</EndToEndId></Refs></TxDtls></NtryDtls></Ntry>
                    """.formatted(i + 1, debits[i][1], debits[i][0]));
        }
        String statement = """
                <?xml version="1.0" encoding="UTF-8"?>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08"><BkToCstmrStmt>
                  <GrpHdr><MsgId>STMT-CLEAN</MsgId></GrpHdr>
                  <Stmt><Id>1</Id><Acct><Id><IBAN>DE89370400440532013000</IBAN></Id></Acct>
                  %s
                  </Stmt></BkToCstmrStmt></Document>
                """.formatted(entries);

        importStatement(instance, statement.getBytes(StandardCharsets.UTF_8));

        // the run ends without a review, so the counts are read from history, not the runtime
        assertThat(finished(instance)).isTrue();
        assertThat(historicVariable(instance, "matchedCount")).isEqualTo(5);
        assertThat(historicVariable(instance, "differenceCount")).isEqualTo(0);
    }

    @Test
    void aHostileStatementFailsTheImportAndLeavesTheTaskOpenWithoutLeakingContent() throws Exception {
        String instance = runToStatementImport();
        byte[] hostile = """
                <?xml version="1.0"?>
                <!DOCTYPE d [<!ENTITY x SYSTEM "file:///etc/passwd">]>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08">&x;</Document>
                """.getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> importStatement(instance, hostile))
                .hasMessageContaining("DOCTYPE")
                .hasMessageNotContaining("passwd");

        // the import rolled back: the task is still there, the process has not moved on
        assertThat(task(instance, "importStatement")).isNotNull();
        assertThat(runtimeService.getVariable(instance, "entries")).isNull();
    }
}

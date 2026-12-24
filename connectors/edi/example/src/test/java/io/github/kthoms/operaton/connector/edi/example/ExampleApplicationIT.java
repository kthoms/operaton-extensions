/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The order intake end to end against PostgreSQL: an ORDERS comes in, a CONTRL and an ORDRSP go out. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ExampleApplicationIT {

    /**
     * A singleton container, started once and left to Ryuk: the cached Spring context is closed by the JVM shutdown
     * hook, so a container stopped when the class ends (a {@code @Container} field) would be gone while the engine
     * still closes its connection pool, which waits for the pool timeout and gets the fork killed. The data is in a
     * tmpfs, so no Docker volume is left behind.
     */
    @ServiceConnection
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    static {
        postgres.start();
    }

    @Value("${local.server.port}")
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private final HttpClient http = HttpClient.newHttpClient();

    private static String orders() throws IOException {
        try (InputStream in = ExampleApplicationIT.class.getResourceAsStream("/orders.edi")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private VariableMap order(String document) {
        return Variables.putValueTyped(
                "order",
                Variables.fileValue("order.edi")
                        .file(document.getBytes(StandardCharsets.UTF_8))
                        .mimeType("application/edifact")
                        .create());
    }

    private String text(String instance, String variable) throws IOException {
        FileValue file = runtimeService.getVariableTyped(instance, variable);
        try (InputStream in = file.getValue()) {
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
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
    void anOrderIsAcknowledgedAndAnswered() throws Exception {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("order-intake", order(orders()));
        String id = instance.getId();

        assertThat(text(id, "acknowledgement"))
                .startsWith("UNA:+.? 'UNB+UNOC:3+4098765000008:14+4012345000009:14+")
                .contains("UCI+IC-1001+4012345000009:14+4098765000008:14+7'");
        assertThat(runtimeService.getVariable(id, "accepted")).isEqualTo(true);
        assertThat(runtimeService.getVariable(id, "acknowledgementType")).isEqualTo("CONTRL");
        assertThat(text(id, "orderResponse"))
                .startsWith("UNA:+.? 'UNB+UNOC:3+4098765000008:14+4012345000009:14+261224:0830+ACK-")
                .contains("UNH+1+ORDRSP:D:96A:UN'")
                .contains("BGM+231+R-PO-1001+29'")
                .contains("LIN+2++4000000000028:EN'QTY+21:5.5'")
                .endsWith("'");
        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getName()).isEqualTo("Send ORDRSP to the buyer");
        taskService.complete(task.getId());
        assertThat(finished(id)).isTrue();
    }

    @Test
    void anOrderThatBreaksTheSchemaIsRejectedWithAContrlAndNotAnswered() throws Exception {
        String noParties = orders().replace("NAD+BY+4012345000009::9'", "")
                .replace("NAD+SU+4098765000008::9'", "")
                .replace("UNT+12", "UNT+10");

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("order-intake", order(noParties));
        String id = instance.getId();

        assertThat(finished(id)).isTrue();
        assertThat(historyVariable(id, "accepted")).isEqualTo(false);
        assertThat(historyVariable(id, "acknowledgementType")).isEqualTo("CONTRL");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("orderResponse")
                        .count())
                .isZero();
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(id)
                        .activityId("orderRejected")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aDocumentThatIsNoEdiEndsAtTheErrorBoundaryEvent() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("order-intake", order("hello"));
        assertThat(finished(instance.getId())).isTrue();
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("orderUnreadable")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void anX12PurchaseOrderIsAcknowledgedWith997AndAnsweredWith855() throws Exception {
        String purchaseOrder;
        try (InputStream in = ExampleApplicationIT.class.getResourceAsStream("/purchase-order.edi")) {
            purchaseOrder = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("order-intake-x12", order(purchaseOrder));
        String id = instance.getId();

        assertThat(runtimeService.getVariable(id, "accepted")).isEqualTo(true);
        assertThat(runtimeService.getVariable(id, "acknowledgementType")).isEqualTo("997");
        assertThat(text(id, "acknowledgement"))
                .startsWith("ISA*00*          *00*          *14*4098765000008  *14*4012345000009  *")
                // the control numbers count up over the tests of the JVM
                .containsPattern("\\*00000000[0-9]\\*0\\*T\\*>~GS\\*FA\\*")
                .contains("ST*997*0001~AK1*PO*905*004010~AK2*850*0001~AK5*A~AK9*A*1*1*1~");
        assertThat(text(id, "orderResponse"))
                .startsWith("ISA*00*          *00*          *14*4098765000008  *14*4012345000009  *")
                .containsPattern("\\*00000000[0-9]\\*0\\*T\\*>~GS\\*PR\\*4098765000008\\*4012345000009\\*")
                .contains("ST*855*0001~BAK*00*AC*PO-1001*20261224~PO1*1*10*EA*12.50**UP*4000000000011~ACK*IA*10*EA~")
                .contains("ACK*IA*5*EA~SE*7*0001~")
                .containsPattern("IEA\\*1\\*00000000[0-9]~$");
        Task task = taskService.createTaskQuery().processInstanceId(id).singleResult();
        assertThat(task.getName()).isEqualTo("Send 855 to the buyer");
        taskService.complete(task.getId());
        assertThat(finished(id)).isTrue();
    }

    @Test
    void anX12DocumentThatIsNoEdiEndsAtTheErrorBoundaryEvent() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("order-intake-x12", order("hello"));
        assertThat(finished(instance.getId())).isTrue();
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("orderUnreadable")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theProcessIsDeployedAndNeedsTheOrderVariable() throws Exception {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create(
                                "http://127.0.0.1:" + port + "/engine-rest/process-definition/key/order-intake"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"key\":\"order-intake\"");
        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("order-intake"))
                .hasMessageContaining("'order'");
    }

    private Object historyVariable(String instance, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance)
                .variableName(name)
                .singleResult()
                .getValue();
    }
}

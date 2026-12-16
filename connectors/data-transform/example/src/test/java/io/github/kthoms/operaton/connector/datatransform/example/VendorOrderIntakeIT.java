/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The vendor order intake process end to end against PostgreSQL: map, validate, correlate a carrier notice, notify. */
@SpringBootTest
@Testcontainers
class VendorOrderIntakeIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    private static final String VENDOR_ORDER = """
            {
              "orderId": "V-1001",
              "currency": "EUR",
              "customer": { "name": "Ada Lovelace", "country": "DE" },
              "lines": [
                { "sku": "A-1", "qty": 2, "price": 9.5 },
                { "sku": "B-7", "qty": 1, "price": 24.5 }
              ]
            }
            """;

    private static final String SHIPMENT_NOTICE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ShipmentNotice xmlns="http://example.org/carrier" orderRef="V-1001">
              <Status code="SHIPPED"/>
              <Tracking>
                <Number>1Z999AA10123456784</Number>
                <Url>https://track.example.org/1Z999AA10123456784</Url>
              </Tracking>
              <Parcels count="2"/>
            </ShipmentNotice>
            """;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private ProcessInstance start(String vendorOrder) {
        return runtimeService.startProcessInstanceByKey(
                "vendor-order-intake", Variables.putValue("vendorOrder", vendorOrder));
    }

    private boolean finished(ProcessInstance instance) {
        return historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count()
                == 1;
    }

    private static Map<String, Object> line(String sku, int quantity, double unitPrice, Number amount) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("sku", sku);
        line.put("quantity", quantity);
        line.put("unitPrice", unitPrice);
        line.put("amount", amount);
        return line;
    }

    @Test
    void mapsAValidOrderWaitsForTheCarrierAndWritesTheCustomerMessage() {
        ProcessInstance instance = start(VENDOR_ORDER);

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("orderId", "V-1001");
        expected.put("buyer", "Ada Lovelace");
        expected.put("country", "DE");
        expected.put("currency", "EUR");
        expected.put("lines", List.of(line("A-1", 2, 9.5, 19), line("B-7", 1, 24.5, 24.5)));
        expected.put("total", 43.5);
        assertThat(runtimeService.getVariable(instance.getId(), "order")).isEqualTo(expected);
        assertThat(runtimeService.getVariable(instance.getId(), "orderValid")).isEqualTo(true);
        assertThat(runtimeService
                        .createExecutionQuery()
                        .processInstanceId(instance.getId())
                        .messageEventSubscriptionName("shipment-notified")
                        .count())
                .isEqualTo(1);

        runtimeService
                .createMessageCorrelation("shipment-notified")
                .processInstanceId(instance.getId())
                .setVariable("shipmentNotice", SHIPMENT_NOTICE)
                .correlate();

        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("trackingNumber")
                        .singleResult()
                        .getValue())
                .isEqualTo("1Z999AA10123456784");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("customerMessage")
                        .singleResult()
                        .getValue())
                .isEqualTo("Dear Ada Lovelace,\n"
                        + "your order V-1001 has shipped in 2 parcel(s)."
                        + " Tracking number: 1Z999AA10123456784 (https://track.example.org/1Z999AA10123456784)");
        assertThat(finished(instance)).isTrue();
    }

    @Test
    void anOrderWithAnInvalidLineGoesToSalesForCorrection() {
        ProcessInstance instance = start(VENDOR_ORDER.replace("\"qty\": 1", "\"qty\": 0"));

        assertThat(runtimeService.getVariable(instance.getId(), "orderProblems"))
                .isEqualTo(List.of("Line 2: the quantity must be positive"));
        Task task = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(task.getTaskDefinitionKey()).isEqualTo("correctVendorOrder");
        assertThat(finished(instance)).isFalse();

        taskService.complete(task.getId());

        assertThat(finished(instance)).isTrue();
    }

    @Test
    void anOrderThatIsNotJsonFailsTheMappingNamingThePosition() {
        long before = runtimeService
                .createProcessInstanceQuery()
                .processDefinitionKey("vendor-order-intake")
                .count();

        assertThatThrownBy(() -> start("{\"orderId\": V-1001}"))
                .hasMessageContaining("The input is not valid JSON (line 1, column ");

        // the start is rolled back: no instance was created
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("vendor-order-intake")
                        .count())
                .isEqualTo(before);
    }

    @Test
    void aShipmentNoticeWithAnExternalEntityIsRefusedAndTheProcessKeepsWaiting() {
        ProcessInstance instance = start(VENDOR_ORDER);
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE n [<!ENTITY x SYSTEM \"file:///etc/hostname\">]>"
                + "<ShipmentNotice xmlns=\"http://example.org/carrier\" orderRef=\"&x;\"/>";

        assertThatThrownBy(() -> runtimeService
                        .createMessageCorrelation("shipment-notified")
                        .processInstanceId(instance.getId())
                        .setVariable("shipmentNotice", xxe)
                        .correlate())
                .hasMessageContaining("The input is not acceptable XML (line 1, column ");

        assertThat(finished(instance)).isFalse();
        assertThat(runtimeService
                        .createExecutionQuery()
                        .processInstanceId(instance.getId())
                        .messageEventSubscriptionName("shipment-notified")
                        .count())
                .isEqualTo(1);
    }
}

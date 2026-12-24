/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Both processes end to end against PostgreSQL: a supplier invoice is validated, read and routed to its approver, and
 * an order becomes a ZUGFeRD PDF. The job executor is off (every task runs synchronously), and the Spring context is
 * closed before the container stops, so that nothing writes to a database that is gone.
 */
@SpringBootTest(properties = "operaton.bpm.job-execution.enabled=false")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class InvoiceProcessesIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private static byte[] supplierInvoice() throws IOException {
        try (InputStream in = InvoiceProcessesIT.class.getResourceAsStream("/supplier-invoice.xml")) {
            return in.readAllBytes();
        }
    }

    private static FileValue file(byte[] content) {
        return Variables.fileValue("invoice.xml")
                .file(content)
                .mimeType("application/xml")
                .create();
    }

    private Task task(String instanceId) {
        return taskService.createTaskQuery().processInstanceId(instanceId).singleResult();
    }

    @Test
    void aValidInvoiceIsReadAndGoesToTheAccountingGroup() throws Exception {
        String instance = runtimeService
                .startProcessInstanceByKey(
                        "incoming-invoice",
                        Variables.createVariables().putValueTyped("invoiceDocument", file(supplierInvoice())))
                .getId();

        assertThat(runtimeService.getVariable(instance, "valid")).isEqualTo(true);
        assertThat(runtimeService.getVariable(instance, "profile")).isEqualTo("XRECHNUNG");
        assertThat((BigDecimal) runtimeService.getVariable(instance, "grossTotal"))
                .isEqualByComparingTo("1190.00");
        Task approve = task(instance);
        assertThat(approve.getName()).isEqualTo("Approve invoice");
        assertThat(taskService.getIdentityLinksForTask(approve.getId()))
                .anySatisfy(link -> assertThat(link.getGroupId()).isEqualTo("accounting"));
        taskService.complete(approve.getId());
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance)
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void anInvoiceOverTheLimitGoesToTheManagement() throws Exception {
        String big = new String(supplierInvoice(), StandardCharsets.UTF_8)
                .replace("<cbc:InvoicedQuantity unitCode=\"C62\">8", "<cbc:InvoicedQuantity unitCode=\"C62\">80")
                .replace("1000.00", "10000.00")
                .replace("190.00", "1900.00")
                .replace("1190.00", "11900.00");
        String instance = runtimeService
                .startProcessInstanceByKey(
                        "incoming-invoice",
                        Variables.createVariables()
                                .putValueTyped("invoiceDocument", file(big.getBytes(StandardCharsets.UTF_8))))
                .getId();

        assertThat(runtimeService.getVariable(instance, "approvalGroup")).isEqualTo("management");
        assertThat(taskService.getIdentityLinksForTask(task(instance).getId()))
                .anySatisfy(link -> assertThat(link.getGroupId()).isEqualTo("management"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void anInvoiceThatBreaksARuleIsReturnedToTheSupplierWithTheFindings() throws Exception {
        String broken = new String(supplierInvoice(), StandardCharsets.UTF_8)
                .replaceAll("(?s)<cbc:BuyerReference>.*?</cbc:BuyerReference>", "");
        String instance = runtimeService
                .startProcessInstanceByKey(
                        "incoming-invoice",
                        Variables.createVariables()
                                .putValueTyped("invoiceDocument", file(broken.getBytes(StandardCharsets.UTF_8))))
                .getId();

        assertThat(runtimeService.getVariable(instance, "valid")).isEqualTo(false);
        assertThat(task(instance).getName()).isEqualTo("Return invoice to supplier");
        List<Map<String, Object>> findings =
                (List<Map<String, Object>>) runtimeService.getVariable(instance, "findings");
        assertThat(findings).extracting(f -> f.get("rule")).containsExactly("BR-DE-15");
    }

    @Test
    void aDocumentThatIsNoInvoiceIsReturnedToTheSupplierToo() {
        String instance = runtimeService
                .startProcessInstanceByKey(
                        "incoming-invoice",
                        Variables.createVariables()
                                .putValueTyped(
                                        "invoiceDocument",
                                        file("<html>not an invoice</html>".getBytes(StandardCharsets.UTF_8))))
                .getId();

        assertThat(runtimeService.getVariable(instance, "valid")).isEqualTo(false);
        assertThat(task(instance).getName()).isEqualTo("Return invoice to supplier");
    }

    private static Map<String, Object> customer(boolean publicSector) {
        Map<String, Object> customer = new java.util.LinkedHashMap<>();
        customer.put("name", "Stadtverwaltung Beispielstadt");
        customer.put("street", "Rathausplatz 2");
        customer.put("postalCode", "10115");
        customer.put("city", "Berlin");
        customer.put("country", "DE");
        customer.put("endpointId", "rechnung@beispielstadt.example");
        if (publicSector) {
            customer.put("buyerReference", "04011000-12345-34");
        }
        return customer;
    }

    private String startOutgoing(Map<String, Object> customer, String dueDate) {
        Map<String, Object> line =
                Map.of("product", "Consulting day", "quantity", "3", "price", "1000.00", "vatRate", "19");
        var variables = Variables.createVariables()
                .putValue("orderNumber", "2026-0815")
                .putValue("invoiceDate", "2026-03-15")
                .putValue("customer", customer)
                .putValue("orderLines", List.of(line));
        if (dueDate != null) {
            variables.putValue("dueDate", dueDate);
        }
        return runtimeService
                .startProcessInstanceByKey("outgoing-invoice", variables)
                .getId();
    }

    @SuppressWarnings("unchecked")
    @Test
    void anOrderOfAPublicSectorCustomerBecomesAnXRechnungThatReadsBack() {
        String instance = startOutgoing(customer(true), "2026-04-14");

        FileValue xml = runtimeService.getVariableTyped(instance, "invoiceFile");
        assertThat(xml.getFilename()).isEqualTo("RE-2026-0815.xml");
        assertThat(xml.getMimeType()).isEqualTo("application/xml");
        Map<String, Object> totals = (Map<String, Object>) runtimeService.getVariable(instance, "invoiceTotals");
        assertThat((BigDecimal) totals.get("grandTotal")).isEqualByComparingTo("3570.00");
        assertThat(task(instance).getName()).isEqualTo("Send invoice to customer");
        // the XML is what the incoming process accepts: validate it with the same connector
        String check = runtimeService
                .startProcessInstanceByKey(
                        "incoming-invoice", Variables.createVariables().putValueTyped("invoiceDocument", xml))
                .getId();
        assertThat(runtimeService.getVariable(check, "valid")).isEqualTo(true);
        assertThat(runtimeService.getVariable(check, "profile")).isEqualTo("XRECHNUNG");
    }

    @SuppressWarnings("unchecked")
    @Test
    void anOrderOfAnotherCustomerBecomesAZugferdPdfThatReadsBack() {
        String instance = startOutgoing(customer(false), "2026-04-14");

        FileValue pdf = runtimeService.getVariableTyped(instance, "invoiceFile");
        assertThat(pdf.getFilename()).isEqualTo("RE-2026-0815.pdf");
        assertThat(pdf.getMimeType()).isEqualTo("application/pdf");
        Map<String, Object> totals = (Map<String, Object>) runtimeService.getVariable(instance, "invoiceTotals");
        assertThat((BigDecimal) totals.get("grandTotal")).isEqualByComparingTo("3570.00");
        assertThat(task(instance).getName()).isEqualTo("Send invoice to customer");
        String check = runtimeService
                .startProcessInstanceByKey(
                        "incoming-invoice", Variables.createVariables().putValueTyped("invoiceDocument", pdf))
                .getId();
        assertThat(runtimeService.getVariable(check, "valid")).isEqualTo(true);
        assertThat(runtimeService.getVariable(check, "profile")).isEqualTo("EN16931");
    }

    @Test
    void anOrderGivenAsJsonStringsLikeOverRestBecomesAnXRechnung() {
        var variables = Variables.createVariables()
                .putValue("orderNumber", "2026-0816")
                .putValue("invoiceDate", "2026-03-15")
                .putValue("dueDate", "2026-04-14")
                .putValue(
                        "customer",
                        "{\"name\": \"Stadtverwaltung Beispielstadt\", \"street\": \"Rathausplatz 2\", \"postalCode\": \"10115\", \"city\": \"Berlin\", \"country\": \"DE\", \"endpointId\": \"rechnung@beispielstadt.example\", \"buyerReference\": \"04011000-12345-34\"}")
                .putValue(
                        "orderLines",
                        "[{\"product\": \"Consulting day\", \"quantity\": \"3\", \"price\": \"1000.00\", \"vatRate\": \"19\"}]");

        String instance = runtimeService
                .startProcessInstanceByKey("outgoing-invoice", variables)
                .getId();

        FileValue xml = runtimeService.getVariableTyped(instance, "invoiceFile");
        assertThat(xml.getFilename()).isEqualTo("RE-2026-0816.xml");
        assertThat(task(instance).getName()).isEqualTo("Send invoice to customer");
    }

    @Test
    void anOrderVariableThatIsAStringButNotJsonFailsNamingTheVariableNotItsValue() {
        var variables = Variables.createVariables()
                .putValue("orderNumber", "2026-0817")
                .putValue("invoiceDate", "2026-03-15")
                .putValue("dueDate", "2026-04-14")
                .putValue("customer", "not json at all, secret-ish")
                .putValue("orderLines", "[]");

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("outgoing-invoice", variables))
                .hasMessageContaining("The order variable customer is a string that is not JSON")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-ish"));
    }

    private static final String CUSTOMER_JSON =
            "{\"name\": \"Stadtverwaltung Beispielstadt\", \"street\": \"Rathausplatz 2\", \"postalCode\": \"10115\", \"city\": \"Berlin\", \"country\": \"DE\", \"endpointId\": \"rechnung@beispielstadt.example\"}";

    private void startWith(Object customer, String orderLines) {
        runtimeService.startProcessInstanceByKey(
                "outgoing-invoice",
                Variables.createVariables()
                        .putValue("orderNumber", "2026-0818")
                        .putValue("invoiceDate", "2026-03-15")
                        .putValue("dueDate", "2026-04-14")
                        .putValue("customer", customer)
                        .putValue("orderLines", orderLines));
    }

    @Test
    void anOrderVariableOfTheWrongTypeNamesTheVariableAndTheTypeNotTheValue() {
        assertThatThrownBy(() -> startWith(4711L, "[]"))
                .hasMessageContaining("The order variable customer must be a JSON string or a map, got Long")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("4711"));
        assertThatThrownBy(() -> startWith(CUSTOMER_JSON, "[1, 2]"))
                .hasMessageContaining("The order variable orderLines must be a JSON string or a list of maps");
    }

    @Test
    void anOrderLineWithoutANumberOrWithATextThatIsNoneNamesTheKeyAndTheLine() {
        assertThatThrownBy(
                        () -> startWith(CUSTOMER_JSON, "[{\"product\": \"A\", \"price\": \"1\", \"vatRate\": \"19\"}]"))
                .hasMessageContaining("Order line 1 has no 'quantity'");
        assertThatThrownBy(
                        () -> startWith(
                                CUSTOMER_JSON,
                                "[{\"product\": \"A\", \"quantity\": \"1\", \"price\": \"1\", \"vatRate\": \"19\"},"
                                        + " {\"product\": \"B\", \"quantity\": \"1\", \"price\": \"1\", \"vatRate\": \"abc\"}]"))
                .hasMessageContaining("Order line 2 has a 'vatRate' that is not a number")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("abc"));
        assertThatThrownBy(() ->
                        startWith(CUSTOMER_JSON, "[{\"product\": \"A\", \"quantity\": \"1\", \"vatRate\": \"19\"}]"))
                .hasMessageContaining("Order line 1 has no 'price'");
    }

    @Test
    void anOrderWithoutADueDateFailsNamingTheRuleInsteadOfWritingTheTextNull() {
        // no due date and no payment terms: BR-CO-25 of the connector, not a date error about the text "null"
        assertThatThrownBy(() -> startOutgoing(customer(true), null))
                .hasMessageContaining("BR-CO-25")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("yyyy-MM-dd"));
    }
}

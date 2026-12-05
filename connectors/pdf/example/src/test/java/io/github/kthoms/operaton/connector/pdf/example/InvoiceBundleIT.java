/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The invoice bundle process end to end against PostgreSQL: generate, merge, extract, review. */
@SpringBootTest
@Testcontainers
class InvoiceBundleIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private static byte[] content(FileValue file) throws IOException {
        try (InputStream in = file.getValue()) {
            return in.readAllBytes();
        }
    }

    private static String text(byte[] pdf, int page) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(page);
            stripper.setEndPage(page);
            return stripper.getText(document);
        }
    }

    private static Map<String, Object> order(String orderId) {
        return Variables.putValue("orderId", orderId)
                .putValue("customer", "ACME Corp")
                .putValue("product", "Industrial widget")
                .putValue("quantity", 12)
                .putValue("unitPrice", 19.5);
    }

    @Test
    void orderBecomesAnInvoiceBundleThatIsReviewed() throws IOException {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("invoice-bundle", order("SO-1001"));

        FileValue invoice = runtimeService.getVariableTyped(instance.getId(), "invoice");
        assertThat(invoice.getFilename()).isEqualTo("invoice.pdf");
        assertThat(invoice.getMimeType()).isEqualTo("application/pdf");
        FileValue bundle = runtimeService.getVariableTyped(instance.getId(), "bundle");
        assertThat(bundle.getFilename()).isEqualTo("invoice-bundle.pdf");
        byte[] pdf = content(bundle);
        assertThat(runtimeService.getVariable(instance.getId(), "bundlePages")).isEqualTo(2);

        String invoicePage = text(pdf, 1);
        assertThat(invoicePage)
                .contains("Invoice SO-1001")
                .contains("ACME Corp")
                .contains("Industrial widget")
                .contains("234.00 EUR")
                .contains("44.46 EUR")
                .contains("278.46 EUR");
        assertThat(text(pdf, 2)).contains("Terms and conditions").contains("billing@example.com");

        assertThat((String) runtimeService.getVariable(instance.getId(), "archiveText"))
                .contains("Invoice SO-1001")
                .contains("Terms and conditions");

        Task review = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(review.getName()).isEqualTo("Review invoice bundle");
        taskService.complete(review.getId());
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void orderWithoutACustomerFailsLoudlyAndLeavesNoInstance() {
        Map<String, Object> incomplete = Variables.putValue("orderId", "SO-1002")
                .putValue("product", "Industrial widget")
                .putValue("quantity", 1)
                .putValue("unitPrice", 5);

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("invoice-bundle", incomplete))
                .hasMessageContaining("customer");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .variableValueEquals("orderId", "SO-1002")
                        .count())
                .isZero();
    }
}

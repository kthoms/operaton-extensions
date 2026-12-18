/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.cells;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.fixture;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.ordersWorkbook;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.part;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.withPart;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.xlsx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.connect.ConnectorRequestException;

/** The operations used from BPMN on a real embedded engine: connector and delegate, file variables, failures. */
class ProcessTest {

    static final SpreadsheetConnectorPlugin PLUGIN = new SpreadsheetConnectorPlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static byte[] bytes(FileValue file) {
        try (InputStream in = file.getValue()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private static List<Map<String, Object>> items() {
        return List.of(
                item("A-1", "Widget", new BigDecimal("9.90")),
                item("A-2", "=HYPERLINK(\"http://evil\")", new BigDecimal("2.50")));
    }

    private static Map<String, Object> item(String sku, String name, BigDecimal price) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("sku", sku);
        item.put("name", name);
        item.put("price", price);
        return item;
    }

    @Test
    @Deployment(resources = "bpmn/read-connector.bpmn")
    void connectorReadsAFileVariableIntoTypedRows() {
        FileValue upload = Variables.fileValue("products.csv")
                .file(fixture("products.csv"))
                .create();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("read-connector", Variables.putValueTyped("upload", upload));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> products = (List<Map<String, Object>>) variable(instance, "products");
        assertThat(products).hasSize(4);
        assertThat(products.get(0))
                .containsEntry("id", "A-1")
                .containsEntry("name", "Widget, large")
                .containsEntry("price", new BigDecimal("9.99"))
                .containsEntry("in_stock", true)
                .containsEntry("launched", LocalDate.of(2026, 1, 15))
                .containsEntry("updated", "2026-01-15T08:30:00");
        assertThat(variable(instance, "productCount")).isEqualTo(4);
        assertThat(variable(instance, "columns"))
                .isEqualTo(List.of("id", "name", "price", "in_stock", "launched", "updated"));
    }

    @Test
    @Deployment(resources = "bpmn/read-connector-stream.bpmn")
    void connectorReadsAnXlsxFromAnExpressionThatResolvesToTheContent() {
        FileValue upload =
                Variables.fileValue("orders.xlsx").file(ordersWorkbook()).create();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("read-connector-stream", Variables.putValueTyped("upload", upload));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> orders = (List<Map<String, Object>>) variable(instance, "orders");
        assertThat(orders).hasSize(3);
        assertThat(orders.get(0)).containsEntry("Order", "O-1").containsEntry("Amount", 12.5);
        assertThat(variable(instance, "sheetName")).isEqualTo("Orders");
    }

    @Test
    @Deployment(resources = "bpmn/read-delegate.bpmn")
    void delegateReadsAnXlsxWithPrefixedOutputsAndTheFormatFromTheFileName() {
        FileValue upload =
                Variables.fileValue("orders.xlsx").file(ordersWorkbook()).create();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("read-delegate", Variables.putValueTyped("upload", upload));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> orders = (List<Map<String, Object>>) variable(instance, "orders");
        assertThat(orders.get(1)).containsEntry("Shipped", LocalDateTime.of(2026, 3, 2, 14, 30, 5));
        assertThat(variable(instance, "sheetName")).isEqualTo("Orders");
        assertThat(variable(instance, "orderCount")).isEqualTo(3);
    }

    /** A workbook whose sheet is named {@code name} (POI refuses to write more than 31 characters: the XML is edited). */
    private static byte[] workbookWithSheetName(String name) {
        byte[] workbook = xlsx(book -> {
            var sheet = book.createSheet("Data");
            sheet.createRow(0).createCell(0).setCellValue("Order");
            sheet.getRow(0).createCell(1).setCellValue("Shipped");
            sheet.createRow(1).createCell(0).setCellValue("O-1");
        });
        String xml = part(workbook, "xl/workbook.xml");
        assertThat(xml).contains("name=\"Data\"");
        return withPart(workbook, "xl/workbook.xml", xml.replace("name=\"Data\"", "name=\"" + name + "\""));
    }

    /** TEST-9: the sheet name is stored without a limit because the format bounds it: 31 stored, 32 refused. */
    @Test
    @Deployment(resources = "bpmn/read-delegate.bpmn")
    void delegateStoresASheetNameOfThirtyOneCharactersAndRefusesThirtyTwo() {
        String edge = "n".repeat(31);
        FileValue ok = Variables.fileValue("orders.xlsx")
                .file(workbookWithSheetName(edge))
                .create();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("read-delegate", Variables.putValueTyped("upload", ok));

        assertThat(variable(instance, "sheetName")).isEqualTo(edge);
        assertThat(variable(instance, "orderCount")).isEqualTo(1);

        long before = engine.getRuntimeService().createProcessInstanceQuery().count();
        FileValue tooLong = Variables.fileValue("orders.xlsx")
                .file(workbookWithSheetName("n".repeat(32)))
                .create();
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("read-delegate", Variables.putValueTyped("upload", tooLong)))
                .hasStackTraceContaining("The sheet name has 32 characters; the XLSX format allows at most 31");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the refused read leaves no process instance")
                .isEqualTo(before);
    }

    @Test
    @Deployment(resources = "bpmn/write-connector.bpmn")
    void connectorWritesACsvFileVariableWithEscapedFormulas() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("write-connector", Variables.putValue("items", items()));

        FileValue export = engine.getRuntimeService().getVariableTyped(instance.getId(), "export");
        assertThat(export.getFilename()).isEqualTo("items.csv");
        assertThat(export.getMimeType()).isEqualTo("text/csv");
        assertThat(export.getEncoding()).isEqualTo("UTF-8");
        String csv = new String(bytes(export), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("SKU;name;price\r\n").contains("A-1;Widget;9.90\r\n");
        assertThat(csv).contains("'=HYPERLINK(\"\"http://evil\"\")\"");
        assertThat(csv).doesNotContain(";=HYPERLINK");
        assertThat(variable(instance, "exportSize")).isEqualTo((long) bytes(export).length);
        // an output mapping of ${document} keeps the content only
        assertThat((byte[]) variable(instance, "exportBytes")).isEqualTo(bytes(export));
    }

    @Test
    @Deployment(resources = "bpmn/write-delegate.bpmn")
    void delegateWritesAnXlsxFileVariable() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("write-delegate", Variables.putValue("items", items()));

        FileValue workbook = engine.getRuntimeService().getVariableTyped(instance.getId(), "workbook");
        assertThat(workbook.getFilename()).isEqualTo("items.xlsx");
        List<List<Object>> cells = cells(bytes(workbook));
        assertThat(cells.get(0)).containsExactly("sku", "name", "price");
        assertThat(cells).hasSize(3);
        assertThat(variable(instance, "exportRows")).isEqualTo(2);
    }

    @Test
    @Deployment(resources = {"bpmn/write-delegate.bpmn", "bpmn/read-delegate.bpmn"})
    void writtenWorkbookIsReadBackByAnotherProcess() {
        List<Map<String, Object>> items = List.of(
                Map.of("Order", "O-9", "Shipped", LocalDate.of(2026, 6, 1)),
                Map.of("Order", "O-10", "Shipped", LocalDate.of(2026, 6, 2)));
        ProcessInstance written = engine.getRuntimeService()
                .startProcessInstanceByKey("write-delegate", Variables.putValue("items", items));
        FileValue workbook = engine.getRuntimeService().getVariableTyped(written.getId(), "workbook");

        ProcessInstance read = engine.getRuntimeService()
                .startProcessInstanceByKey("read-delegate", Variables.putValueTyped("upload", workbook));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> orders = (List<Map<String, Object>>) variable(read, "orders");
        assertThat(orders).hasSize(2);
        assertThat(orders.get(0))
                .containsEntry("Order", "O-9")
                .containsEntry("Shipped", LocalDateTime.of(2026, 6, 1, 0, 0));
        assertThat(variable(read, "sheetName")).isEqualTo("Items");
    }

    @Test
    @Deployment(resources = "bpmn/read-connector.bpmn")
    void aMissingVariableFailsNamingItAndRollsBack() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("read-connector"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The process variable 'upload' does not exist");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/bad-parameter-connector.bpmn")
    void unknownParameterFails() {
        FileValue upload = Variables.fileValue("products.csv")
                .file(fixture("products.csv"))
                .create();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "bad-parameter-connector", Variables.putValueTyped("upload", upload)))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("Unknown parameter 'colour'");
    }

    @Test
    @Deployment(resources = "bpmn/read-connector-async.bpmn")
    void aCellThatDoesNotFitFailsTheJobAndCreatesAnIncidentWithoutTheValue() {
        FileValue upload = Variables.fileValue("products.csv")
                .file(fixture("products.csv"))
                .create();
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("read-connector-async", Variables.putValueTyped("upload", upload));
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();

        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .hasMessageContaining("Row 2, column B ('name'): the value is not an integer");
        }

        var incidents = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getIncidentMessage())
                .contains("Row 2, column B ('name'): the value is not an integer")
                .doesNotContain("Widget");
    }

    @Test
    @Deployment(resources = "bpmn/read-connector.bpmn")
    void rowsAreStoredAndReadBackWithTheDefaultEngineConfiguration() {
        // the default: Java serialization of variable values handed in as serialized data is off
        assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                        .isJavaSerializationFormatEnabled())
                .isFalse();
        FileValue upload = Variables.fileValue("products.csv")
                .file(fixture("products.csv"))
                .create();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("read-connector", Variables.putValueTyped("upload", upload));

        // stored as an object variable in the Java serialization format, read back by a separate command
        ObjectValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "products", false);
        assertThat(stored.isDeserialized()).isFalse();
        assertThat(stored.getSerializationDataFormat()).isEqualTo(Variables.SerializationDataFormats.JAVA.getName());
        assertThat(stored.getObjectTypeName()).isEqualTo("java.util.ArrayList");
        assertThat((List<?>) variable(instance, "products")).hasSize(4);
    }

    @Test
    void pluginRegistersTheDelegateBeanAndWiresTheConnector() {
        assertThat(engine.getProcessEngineConfiguration().getBeans())
                .containsKey(SpreadsheetConnectorPlugin.DELEGATE_BEAN);
        assertThat(PLUGIN.getService().settings().maxRows()).isEqualTo(100_000);
    }
}

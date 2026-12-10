/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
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

/** The price list import process end to end against PostgreSQL: read XLSX, validate, write CSV and XLSX, review. */
@SpringBootTest
@Testcontainers
class PriceListImportIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    /** A supplier price list; each row is {item number, description, unit price (Object), valid from}. */
    private static byte[] priceList(Object[]... rows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet cover = workbook.createSheet("Cover");
            cover.createRow(0).createCell(0).setCellValue("Supplier price list, July 2026");
            Sheet sheet = workbook.createSheet("Prices");
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd"));
            String[] header = {"Item no.", "Description", "Unit price", "Valid from"};
            Row head = sheet.createRow(0);
            for (int c = 0; c < header.length; c++) {
                head.createCell(c).setCellValue(header[c]);
            }
            int r = 1;
            for (Object[] values : rows) {
                Row row = sheet.createRow(r++);
                if (values[0] != null) {
                    row.createCell(0).setCellValue((String) values[0]);
                }
                row.createCell(1).setCellValue((String) values[1]);
                if (values[2] instanceof Number number) {
                    row.createCell(2).setCellValue(number.doubleValue());
                } else if (values[2] != null) {
                    row.createCell(2).setCellValue((String) values[2]);
                }
                Cell valid = row.createCell(3);
                valid.setCellValue((LocalDate) values[3]);
                valid.setCellStyle(date);
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] content(FileValue file) throws IOException {
        try (InputStream in = file.getValue()) {
            return in.readAllBytes();
        }
    }

    private ProcessInstance start(byte[] priceList) {
        FileValue file =
                Variables.fileValue("prices-2026-07.xlsx").file(priceList).create();
        return runtimeService.startProcessInstanceByKey(
                "price-list-import", Variables.putValueTyped("priceList", file));
    }

    private boolean finished(ProcessInstance instance) {
        return historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count()
                == 1;
    }

    @Test
    void importsTheGoodRowsAndHandsTheRejectedOnesToPurchasing() throws IOException {
        LocalDate july = LocalDate.of(2026, 7, 1);
        ProcessInstance instance = start(priceList(
                new Object[] {"SKU-100", "Bolt M8", 0.15, july},
                new Object[] {"SKU-101", "Nut M8", 0.05, july},
                new Object[] {"-5-pack", "Spring washers", 1.2, july},
                new Object[] {"SKU-103", "Washer", -1.0, july},
                new Object[] {null, "Mystery part", 2.0, july}));

        // the accepted rows are a CSV file for the ERP import: the data is written as it is, also the item number that
        // starts with a minus sign (escapeFormulas is for files that people open in a spreadsheet application)
        FileValue accepted = runtimeService.getVariableTyped(instance.getId(), "acceptedPrices");
        assertThat(accepted.getFilename()).isEqualTo("accepted-prices.csv");
        assertThat(new String(content(accepted), StandardCharsets.UTF_8))
                .isEqualTo("sku;price;validFrom\r\n"
                        + "SKU-100;0.15;2026-07-01\r\n"
                        + "SKU-101;0.05;2026-07-01\r\n"
                        + "-5-pack;1.2;2026-07-01\r\n");
        assertThat(runtimeService.getVariable(instance.getId(), "acceptedCount"))
                .isEqualTo(3);

        // the rejected rows are a workbook with the reason, and a user task waits for purchasing
        FileValue report = runtimeService.getVariableTyped(instance.getId(), "rejectionReport");
        assertThat(report.getFilename()).isEqualTo("rejected-prices.xlsx");
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content(report)))) {
            Sheet sheet = workbook.getSheet("Rejected");
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Item no.");
            assertThat(sheet.getRow(0).getCell(4).getStringCellValue()).isEqualTo("Reason");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("SKU-103");
            assertThat(sheet.getRow(1).getCell(4).getStringCellValue()).isEqualTo("Unit price must be positive");
            assertThat(sheet.getRow(2).getCell(0)).isNull();
            assertThat(sheet.getRow(2).getCell(4).getStringCellValue()).isEqualTo("Item number is missing");
            assertThat(sheet.getLastRowNum()).isEqualTo(2);
        }
        Task review = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(review.getTaskDefinitionKey()).isEqualTo("reviewRejectedRows");
        assertThat(finished(instance)).isFalse();

        taskService.complete(review.getId());

        assertThat(finished(instance)).isTrue();
    }

    @Test
    void aCleanPriceListFinishesWithoutAReview() throws IOException {
        ProcessInstance instance =
                start(priceList(new Object[] {"SKU-100", "Bolt M8", 0.15, LocalDate.of(2026, 7, 1)}));

        assertThat(finished(instance)).isTrue();
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("rejectionReport")
                        .count())
                .isZero();
    }

    @Test
    void aPriceThatIsNotANumberFailsTheImportNamingRowAndColumn() throws IOException {
        byte[] file = priceList(
                new Object[] {"SKU-100", "Bolt M8", 0.15, LocalDate.of(2026, 7, 1)},
                new Object[] {"SKU-101", "Nut M8", "on request", LocalDate.of(2026, 7, 1)});

        assertThatThrownBy(() -> start(file))
                .hasMessageContaining("Row 3, column C ('Unit price'): the value is not a number")
                .hasMessageNotContaining("on request");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("price-list-import")
                        .count())
                .isZero();
    }

    @Test
    void aZipBombIsRejectedBeforeItIsParsed() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] zeros = new byte[1 << 20];
            for (int i = 0; i < 30; i++) { // 30 MiB after decompression, a few dozen KiB in the file
                zip.write(zeros);
            }
            zip.closeEntry();
        }
        byte[] bomb = out.toByteArray();
        assertThat(bomb.length).isLessThan(200_000);

        assertThatThrownBy(() -> start(bomb)).hasMessageContaining("after decompression (maxUncompressedBytes)");
    }
}

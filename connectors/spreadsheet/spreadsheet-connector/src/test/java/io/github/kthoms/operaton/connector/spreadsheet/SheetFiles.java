/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** Fixture files for the tests: committed CSV files and XLSX files built with Apache POI. */
public final class SheetFiles {

    private SheetFiles() {}

    /** A committed file below {@code fixtures/}. */
    public static byte[] fixture(String name) {
        try (InputStream in = SheetFiles.class.getResourceAsStream("/fixtures/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test fixture " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** An XLSX file that the consumer fills. */
    public static byte[] xlsx(Consumer<XSSFWorkbook> filler) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            filler.accept(workbook);
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The order workbook: strings, numbers, dates, booleans, a formula, a blank row, a second sheet. */
    public static byte[] ordersWorkbook() {
        return xlsx(workbook -> {
            DataFormat formats = workbook.createDataFormat();
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(formats.getFormat("yyyy-mm-dd"));
            CellStyle dateTime = workbook.createCellStyle();
            dateTime.setDataFormat(formats.getFormat("yyyy-mm-dd hh:mm:ss"));
            CellStyle zip = workbook.createCellStyle();
            zip.setDataFormat(formats.getFormat("00000"));

            Sheet orders = workbook.createSheet("Orders");
            String[] header = {"Order", "Customer", "Amount", "Paid", "Shipped", "Zip", "Double"};
            Row head = orders.createRow(0);
            for (int c = 0; c < header.length; c++) {
                head.createCell(c).setCellValue(header[c]);
            }
            Row first = orders.createRow(1);
            first.createCell(0).setCellValue("O-1");
            first.createCell(1).setCellValue("ACME");
            first.createCell(2).setCellValue(12.5);
            first.createCell(3).setCellValue(true);
            Cell shipped = first.createCell(4);
            shipped.setCellValue(LocalDate.of(2026, 3, 1));
            shipped.setCellStyle(date);
            Cell zip1 = first.createCell(5);
            zip1.setCellValue(1234);
            zip1.setCellStyle(zip);
            first.createCell(6).setCellFormula("C2*2");
            Row second = orders.createRow(2);
            second.createCell(0).setCellValue("O-2");
            second.createCell(1).setCellValue("Beta");
            second.createCell(2).setCellValue(7);
            second.createCell(3).setCellValue(false);
            Cell shipped2 = second.createCell(4);
            shipped2.setCellValue(LocalDateTime.of(2026, 3, 2, 14, 30, 5));
            shipped2.setCellStyle(dateTime);
            second.createCell(5).setCellValue(5);
            second.createCell(6).setCellFormula("C3*2");
            orders.createRow(3); // blank row
            Row third = orders.createRow(4);
            third.createCell(0).setCellValue("O-3");
            third.createCell(1).setCellValue("Gamma");
            third.createCell(2).setBlank();

            Sheet other = workbook.createSheet("Second");
            Row otherHead = other.createRow(0);
            otherHead.createCell(0).setCellValue("a");
            otherHead.createCell(1).setCellValue("b");
            Row otherRow = other.createRow(1);
            otherRow.createCell(0).setCellValue("x");
            otherRow.createCell(1).setCellValue("y");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateAll();
        });
    }

    /** The cell values of the first sheet of an XLSX file as POI reads them: Strings, Doubles, Booleans, null. */
    public static List<List<Object>> cells(byte[] xlsx) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = workbook.getSheetAt(0);
            List<List<Object>> rows = new ArrayList<>();
            for (Row row : sheet) {
                List<Object> cells = new ArrayList<>();
                for (int c = 0; c < row.getLastCellNum(); c++) {
                    Cell cell = row.getCell(c);
                    cells.add(
                            cell == null
                                    ? null
                                    : switch (cell.getCellType()) {
                                        case STRING -> cell.getStringCellValue();
                                        case NUMERIC -> cell.getNumericCellValue();
                                        case BOOLEAN -> cell.getBooleanCellValue();
                                        default -> null;
                                    });
                }
                rows.add(cells);
            }
            return rows;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A ZIP archive of {@code entries} parts of {@code entrySize} zero bytes each (compresses about 1000:1). */
    public static byte[] zipOfZeros(int entries, int entrySize) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(out)) {
            byte[] zeros = new byte[Math.min(entrySize, 1 << 16)];
            for (int i = 0; i < entries; i++) {
                zip.putNextEntry(new ZipEntry("part" + i + ".xml"));
                for (int written = 0; written < entrySize; written += zeros.length) {
                    zip.write(zeros, 0, Math.min(zeros.length, entrySize - written));
                }
                zip.closeEntry();
            }
            zip.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A copy of the XLSX file with the XML of one part replaced by {@code xml}. */
    public static byte[] withPart(byte[] xlsx, String part, String xml) {
        try (ZipInputStreamHolder in = new ZipInputStreamHolder(xlsx);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(out)) {
            ZipEntry entry;
            while ((entry = in.zip.getNextEntry()) != null) {
                zip.putNextEntry(new ZipEntry(entry.getName()));
                if (entry.getName().equals(part)) {
                    zip.write(xml.getBytes(StandardCharsets.UTF_8));
                } else {
                    in.zip.transferTo(zip);
                }
                zip.closeEntry();
            }
            zip.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The XML of one part of an XLSX file. */
    public static String part(byte[] xlsx, String part) {
        try (ZipInputStreamHolder in = new ZipInputStreamHolder(xlsx)) {
            ZipEntry entry;
            while ((entry = in.zip.getNextEntry()) != null) {
                if (entry.getName().equals(part)) {
                    return new String(in.zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            throw new IllegalArgumentException("no part " + part);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A copy of {@code data} with every occurrence of {@code from} replaced by {@code to} (the same length). */
    public static byte[] replaceBytes(byte[] data, String from, String to) {
        byte[] needle = from.getBytes(StandardCharsets.UTF_8);
        byte[] replacement = to.getBytes(StandardCharsets.UTF_8);
        if (needle.length != replacement.length) {
            throw new IllegalArgumentException("the replacement must have the same length");
        }
        byte[] copy = data.clone();
        for (int i = 0; i + needle.length <= copy.length; i++) {
            if (java.util.Arrays.equals(copy, i, i + needle.length, needle, 0, needle.length)) {
                System.arraycopy(replacement, 0, copy, i, replacement.length);
            }
        }
        return copy;
    }

    private static final class ZipInputStreamHolder implements AutoCloseable {
        final java.util.zip.ZipInputStream zip;

        ZipInputStreamHolder(byte[] bytes) {
            this.zip = new java.util.zip.ZipInputStream(new ByteArrayInputStream(bytes));
        }

        @Override
        public void close() throws IOException {
            zip.close();
        }
    }
}

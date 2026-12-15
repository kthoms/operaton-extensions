/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.example;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Imports the rows of an order file (the file variable {@code sftpFile} that the inbound poller
 * stored) into the table {@code orders} and writes the report that the process uploads. Valid rows
 * are imported, invalid rows are listed in the report, and a row that was imported before (the
 * poller delivers at-least-once) is counted as a duplicate instead of failing. A file without the
 * expected header is not an order file and fails the task, which creates an incident.
 */
@Component("orderImporter")
public class OrderImporter implements JavaDelegate {

    static final String HEADER = "order_id;customer;sku;quantity";

    private final JdbcTemplate jdbc;

    public OrderImporter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void execute(DelegateExecution execution) throws IOException {
        FileValue file = execution.getVariableTyped("sftpFile");
        String fileName = (String) execution.getVariable("sftpFileName");
        String text;
        try (InputStream in = file.getValue()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String[] lines = text.split("\\R");
        if (lines.length == 0 || !HEADER.equals(lines[0].trim())) {
            throw new IllegalArgumentException(
                    "'" + fileName + "' is not an order file: the first line must be '" + HEADER + "'");
        }
        int imported = 0;
        int duplicates = 0;
        List<String> rejected = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            String[] fields = lines[i].split(";", -1);
            String problem = validate(fields);
            if (problem != null) {
                rejected.add("line " + (i + 1) + ": " + problem);
                continue;
            }
            int rows = jdbc.update(
                    "INSERT INTO orders (order_id, customer, sku, quantity, source_file) VALUES (?, ?, ?, ?, ?) "
                            + "ON CONFLICT (order_id) DO NOTHING",
                    fields[0].trim(),
                    fields[1].trim(),
                    fields[2].trim(),
                    Integer.parseInt(fields[3].trim()),
                    fileName);
            if (rows == 1) {
                imported++;
            } else {
                duplicates++;
            }
        }
        StringBuilder report = new StringBuilder()
                .append("Order file: ")
                .append(fileName)
                .append("\nImported: ")
                .append(imported)
                .append("\nDuplicates (already imported): ")
                .append(duplicates)
                .append("\nRejected: ")
                .append(rejected.size())
                .append('\n');
        rejected.forEach(line -> report.append("  ").append(line).append('\n'));
        execution.setVariable("importedRows", imported);
        execution.setVariable("rejectedRows", rejected.size());
        // a file variable, not a string: the list of rejected rows has no upper bound, and a string variable of
        // more than 2000 (Oracle) or 4000 characters cannot be stored by the engine
        execution.setVariable(
                "report",
                Variables.fileValue("report.txt")
                        .file(report.toString().getBytes(StandardCharsets.UTF_8))
                        .mimeType("text/plain")
                        .create());
    }

    private static String validate(String[] fields) {
        if (fields.length != 4) {
            return "expected 4 fields, found " + fields.length;
        }
        if (fields[0].isBlank() || fields[1].isBlank() || fields[2].isBlank()) {
            return "order_id, customer and sku are required";
        }
        try {
            if (Integer.parseInt(fields[3].trim()) <= 0) {
                return "quantity must be positive";
            }
        } catch (NumberFormatException e) {
            return "quantity '" + fields[3].trim() + "' is not a number";
        }
        return null;
    }
}

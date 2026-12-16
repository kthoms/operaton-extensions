/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.example;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Builds the payroll export of the process variable {@code period} ({@code YYYY-MM}) from the table
 * {@code payroll_line}: a semicolon separated file with one line per employee. The file becomes the file
 * variable {@code export}; {@code lineCount} and {@code total} (the sum as {@code 1234.50}) go with it, the
 * bank states the same total in its acknowledgement. A period without payroll lines is an error, never an
 * empty file.
 */
@Component("payrollExporter")
public class PayrollExporter implements JavaDelegate {

    static final String HEADER = "employee_id;name;amount";

    private final JdbcTemplate jdbc;

    public PayrollExporter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void execute(DelegateExecution execution) {
        String period = (String) execution.getVariable("period");
        if (period == null || !period.matches("\\d{4}-\\d{2}")) {
            throw new IllegalArgumentException("The process variable 'period' must look like 2026-12, was " + period);
        }
        List<Line> lines = jdbc.query(
                "SELECT employee_id, employee, amount_cents FROM payroll_line WHERE period = ? ORDER BY employee_id",
                (rs, row) -> new Line(rs.getString(1), rs.getString(2), rs.getLong(3)),
                period);
        if (lines.isEmpty()) {
            throw new IllegalStateException("There are no payroll lines for period " + period);
        }
        StringBuilder csv = new StringBuilder(HEADER).append('\n');
        long totalCents = 0;
        for (Line line : lines) {
            csv.append(line.employeeId())
                    .append(';')
                    .append(line.name())
                    .append(';')
                    .append(amount(line.cents()))
                    .append('\n');
            totalCents += line.cents();
        }
        execution.setVariable(
                "export",
                Variables.fileValue("payroll-" + period + ".csv")
                        .file(csv.toString().getBytes(StandardCharsets.UTF_8))
                        .mimeType("text/csv")
                        .create());
        execution.setVariable("lineCount", lines.size());
        execution.setVariable("total", amount(totalCents));
    }

    static String amount(long cents) {
        return String.format("%d.%02d", cents / 100, cents % 100);
    }

    private record Line(String employeeId, String name, long cents) {}
}

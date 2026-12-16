/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.example;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.stereotype.Component;

/**
 * Reads the bank's acknowledgement (the file variable {@code smbFile} that the inbound poller stored) and
 * sets {@code accepted} and, when the payroll is not accepted, {@code rejectionReason}. The file is one line of
 * {@code key=value} pairs separated by semicolons: {@code STATUS=ACCEPTED;TOTAL=13150.50} or {@code
 * STATUS=REJECTED;REASON=Account closed}. An accepted payroll whose total differs from the exported total
 * (variable {@code total}) is rejected. A file that is not an acknowledgement fails the task, which creates an
 * incident.
 */
@Component("acknowledgementEvaluator")
public class AcknowledgementEvaluator implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) throws IOException {
        FileValue file = execution.getVariableTyped("smbFile");
        String fileName = (String) execution.getVariable("smbFileName");
        String text;
        try (InputStream in = file.getValue()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
        Map<String, String> fields = parse(fileName, text);
        switch (fields.get("STATUS")) {
            case "ACCEPTED" -> {
                String bankTotal = fields.get("TOTAL");
                String exportedTotal = (String) execution.getVariable("total");
                if (bankTotal == null) {
                    throw invalid(fileName, "STATUS=ACCEPTED needs a TOTAL");
                }
                if (bankTotal.equals(exportedTotal)) {
                    execution.setVariable("accepted", true);
                } else {
                    execution.setVariable("accepted", false);
                    execution.setVariable(
                            "rejectionReason",
                            "total mismatch: the bank has " + bankTotal + ", we exported " + exportedTotal);
                }
            }
            case "REJECTED" -> {
                execution.setVariable("accepted", false);
                execution.setVariable("rejectionReason", fields.getOrDefault("REASON", "no reason given"));
            }
            default -> throw invalid(fileName, "STATUS must be ACCEPTED or REJECTED, was " + fields.get("STATUS"));
        }
    }

    private static Map<String, String> parse(String fileName, String text) {
        Map<String, String> fields = new HashMap<>();
        for (String pair : text.split(";")) {
            int equals = pair.indexOf('=');
            if (equals < 1) {
                throw invalid(fileName, "'" + pair + "' is not KEY=VALUE");
            }
            fields.put(
                    pair.substring(0, equals).trim(), pair.substring(equals + 1).trim());
        }
        if (!fields.containsKey("STATUS")) {
            throw invalid(fileName, "STATUS is missing");
        }
        return fields;
    }

    private static IllegalArgumentException invalid(String fileName, String problem) {
        return new IllegalArgumentException("'" + fileName + "' is not a valid acknowledgement: " + problem);
    }
}

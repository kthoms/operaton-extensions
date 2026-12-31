/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.example;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.springframework.stereotype.Component;

/**
 * The business rules of the submission: which documents an application must contain, and what goes into the
 * decision bundle. Used from expressions in {@code document-submission.bpmn}.
 */
@Component("submissionDocuments")
public class SubmissionDocuments {

    /** The documents every application must contain, compared by file name, case-insensitively. */
    public static final List<String> REQUIRED = List.of("application-form.pdf", "id-document.pdf");

    /** The required documents the listed entries do not contain. */
    public List<String> missing(List<Map<String, Object>> entries) {
        List<String> names = entries.stream()
                .filter(entry -> !Boolean.TRUE.equals(entry.get("directory")))
                .map(entry -> baseName((String) entry.get("name")))
                .toList();
        return REQUIRED.stream().filter(required -> !names.contains(required)).toList();
    }

    /** Whether the listed entries contain every required document. */
    public boolean complete(List<Map<String, Object>> entries) {
        return missing(entries).isEmpty();
    }

    /** The missing documents as one line for the applicant. */
    public String missingText(List<Map<String, Object>> entries) {
        return String.join(", ", missing(entries));
    }

    /**
     * The files of the decision bundle: a decision letter and every extracted document under {@code submission/}.
     * The documents are the file variables the extraction created; their names come from the {@code documents}
     * entries, which name each file's variable.
     */
    public Map<String, Object> decisionBundle(DelegateExecution execution) {
        Map<String, Object> files = new LinkedHashMap<>();
        String letter = "Application %s%nDecision: %s%n"
                .formatted(execution.getVariable("applicationId"), execution.getVariable("decision"));
        files.put("decision.txt", letter.getBytes(StandardCharsets.UTF_8));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> documents = (List<Map<String, Object>>) execution.getVariable("documents");
        for (Map<String, Object> document : documents) {
            Object variable = document.get("variable");
            if (variable != null) {
                files.put("submission/" + document.get("name"), execution.getVariableTyped((String) variable));
            }
        }
        return files;
    }

    private static String baseName(String path) {
        return path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    }
}

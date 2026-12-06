/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import java.util.List;
import java.util.stream.Collectors;

/** The findings of one lint run, in the order the resources and rules ran. Immutable. */
public final class LintReport {

    private final List<Finding> findings;

    public LintReport(List<Finding> findings) {
        if (findings == null) {
            throw new IllegalArgumentException("findings must not be null");
        }
        this.findings = List.copyOf(findings);
    }

    public List<Finding> findings() {
        return findings;
    }

    public List<Finding> errors() {
        return of(Severity.ERROR);
    }

    public List<Finding> warnings() {
        return of(Severity.WARNING);
    }

    public boolean hasErrors() {
        return !errors().isEmpty();
    }

    public boolean hasWarnings() {
        return !warnings().isEmpty();
    }

    public boolean isEmpty() {
        return findings.isEmpty();
    }

    /** One line per finding, see {@link Finding#toString()}. */
    public String format() {
        return findings.stream().map(Finding::toString).collect(Collectors.joining(System.lineSeparator()));
    }

    @Override
    public String toString() {
        return format();
    }

    private List<Finding> of(Severity severity) {
        return findings.stream().filter(f -> f.severity() == severity).toList();
    }
}

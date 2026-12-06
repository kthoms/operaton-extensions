/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.BuiltInRules;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Class-level invariants over every built-in rule, so that a new rule that breaks them fails here. */
class BuiltInRulesTest {

    private static final Pattern KEBAB = Pattern.compile("[a-z]+(-[a-z0-9]+)*");

    @Test
    void everyRuleHasAUniqueKebabCaseIdADescriptionAndAnEnabledSeverity() {
        List<LintRule> rules = BuiltInRules.all();

        assertThat(rules)
                .extracting(LintRule::id)
                .doesNotHaveDuplicates()
                .allMatch(id -> KEBAB.matcher(id).matches());
        assertThat(rules).extracting(LintRule::description).allMatch(text -> !text.isBlank());
        assertThat(rules).extracting(LintRule::defaultSeverity).doesNotContain(Severity.OFF);
        assertThat(rules).hasSize(9);
    }

    @Test
    void theReadmeDocumentsExactlyTheBuiltInRules() throws IOException {
        String readme = Files.readString(Path.of("..", "README.md"));
        Matcher row = Pattern.compile("^\\| `([a-z0-9-]+)` \\| (ERROR|WARNING) \\|", Pattern.MULTILINE)
                .matcher(readme);
        java.util.Map<String, String> documented = new java.util.LinkedHashMap<>();
        while (row.find()) {
            documented.put(row.group(1), row.group(2));
        }

        java.util.Map<String, String> actual = new java.util.LinkedHashMap<>();
        BuiltInRules.all()
                .forEach(rule -> actual.put(rule.id(), rule.defaultSeverity().name()));

        assertThat(documented).containsExactlyInAnyOrderEntriesOf(actual);
    }
}

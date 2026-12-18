/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;
import javax.script.SimpleBindings;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The message of a failed evaluation (it ends up in the command's exception, the log and the message of an incident)
 * names the language and the type of the failure, and carries neither a variable value nor the template text. The
 * library's own text, which can quote both, stays in the cause.
 */
class FailureMessageTest {

    private static final String SECRET = "TOP-SECRET-VALUE";
    private static final String TEMPLATE_MARKER = "TEMPLATE-MARKER";

    /** A bean whose method fails the way a service of an application does: with the argument in the message. */
    public static final class Checker {
        public String check(String value) {
            throw new IllegalArgumentException("rejected " + value);
        }
    }

    @ParameterizedTest(name = "{0}: {2}")
    @CsvSource(
            delimiter = '|',
            value = {
                // language | template | what fails
                "velocity|$checker.check($secret) TEMPLATE-MARKER|a method that quotes its argument",
                "velocity|#set($x = $secret * 2) TEMPLATE-MARKER|arithmetic on a string",
                "thymeleaf|[[${secret * 2}]] TEMPLATE-MARKER|a number conversion of a string",
                "thymeleaf|[[${secret.substring(100)}]] TEMPLATE-MARKER|a method of the value that fails",
                "thymeleaf|[[${checker.check(secret)}]] TEMPLATE-MARKER|a method that quotes its argument",
                "thymeleaf-html|<p th:text=\"${secret * 2}\">TEMPLATE-MARKER</p>|a number conversion of a string",
                "mustache|{{#secret}} TEMPLATE-MARKER|an unclosed section"
            })
    void theMessageHasNeitherTheValueNorTheTemplate(String language, String template, String failure) {
        SimpleBindings bindings = new SimpleBindings(Map.of("secret", SECRET, "checker", new Checker()));

        assertThatThrownBy(() ->
                        new ScriptEngineManager().getEngineByName(language).eval(template, bindings))
                .isInstanceOf(ScriptException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage())
                            .startsWith(language + " template failed: ")
                            .doesNotContain(SECRET)
                            .doesNotContain(TEMPLATE_MARKER);
                    assertThat(e.getCause())
                            .as("the library's failure is the cause")
                            .isNotNull();
                });
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            value = {
                "thymeleaf|[[${secret * 2}]]",
                "thymeleaf|[[${secret.substring(100)}]]",
            })
    void theLibrariesTextWithTheValueIsInTheCauseOnly(String language, String template) {
        SimpleBindings bindings = new SimpleBindings(Map.of("secret", SECRET));

        // not a promise of the extension, the reason the message does not carry the library's text
        assertThatThrownBy(() ->
                        new ScriptEngineManager().getEngineByName(language).eval(template, bindings))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining(SECRET);
    }
}

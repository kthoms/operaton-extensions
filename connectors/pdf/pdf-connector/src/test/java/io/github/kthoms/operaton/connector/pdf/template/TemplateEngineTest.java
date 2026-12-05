/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TemplateEngineTest {

    private static final int NO_LIMIT = 1_000_000;

    private static String render(String template, Map<String, ?> data) {
        return TemplateEngine.compile(template).render(data, NO_LIMIT);
    }

    // ---- partials ----

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<p>{{> footer}}</p>",
                "<p>{{>footer}}</p>",
                "{{#items}}{{> row}}{{/items}}",
                "{{=<% %>=}}<p><%> footer%></p>",
                "{{<base}}{{$title}}x{{/title}}{{/base}}"
            })
    void inlineTemplatesWithPartialsFailAsPdfOperationException(String template) {
        assertThatThrownBy(() -> TemplateEngine.compile(template))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("partials are not supported");
    }

    @Test
    void theErrorNamesThePartial() {
        assertThatThrownBy(() -> TemplateEngine.compile("<p>{{> footer}}</p>"))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("partials are not supported: footer");
    }

    @Test
    void aNamedTemplateWithAPartialFailsTheStartupValidation(@TempDir Path directory) throws IOException {
        Path template = directory.resolve("invoice.html");
        Files.writeString(template, "<h1>Invoice</h1>{{> footer}}");

        assertThatThrownBy(() -> TemplateRegistry.load(Map.of("invoice", template.toString())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Template 'invoice'")
                .hasMessageContaining("partials are not supported: footer");
    }

    @Test
    void onlyPdfOperationExceptionsEscapeCompileAndRender() {
        for (String broken : List.of("{{#a}}", "{{/a}}", "{{{a}}", "{{#a}}{{/b}}")) {
            assertThatThrownBy(() -> TemplateEngine.compile(broken))
                    .as(broken)
                    .isInstanceOf(PdfOperationException.class);
        }
        for (String failing : List.of("{{missing}}", "{{#missing}}x{{/missing}}", "{{a.b.c}}")) {
            assertThatThrownBy(() -> render(failing, Map.of("a", "text")))
                    .as(failing)
                    .isInstanceOf(PdfOperationException.class);
        }
    }

    // ---- output limit ----

    @Test
    void theRenderedOutputLimitIsExactlyInclusive() {
        TemplateEngine.CompiledTemplate template = TemplateEngine.compile("<p>{{v}}</p>");
        assertThat(template.render(Map.of("v", "abc"), 10)).isEqualTo("<p>abc</p>");
        assertThatThrownBy(() -> template.render(Map.of("v", "abc"), 9))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("maxHtmlLength");
    }

    // ---- nesting depth ----

    private static Object nested(int levels) {
        Object value = "leaf";
        for (int i = 0; i < levels; i++) {
            value = Map.of("n", value);
        }
        return value;
    }

    @Test
    void dataNestingDepthIsLimited() {
        assertThat(TemplateEngine.sanitize("data", nested(TemplateEngine.MAX_DATA_DEPTH), 0))
                .isNotNull();
        assertThatThrownBy(() -> TemplateEngine.sanitize("data", nested(TemplateEngine.MAX_DATA_DEPTH + 1), 0))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("nested deeper than 32 levels");
    }

    @Test
    void deeplyNestedListsAndSelfReferencingDataFailInsteadOfOverflowingTheStack() {
        Object list = "leaf";
        for (int i = 0; i < 5000; i++) {
            List<Object> outer = new ArrayList<>();
            outer.add(list);
            list = outer;
        }
        Object deep = list;
        assertThatThrownBy(() -> render("x", Map.of("l", deep))).isInstanceOf(PdfOperationException.class);

        Map<String, Object> cyclic = new HashMap<>();
        cyclic.put("self", cyclic);
        assertThatThrownBy(() -> render("x", cyclic))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("nested deeper");
    }

    // ---- no reflection into Java objects ----

    /** A bean whose getters and field would be reachable by a reflective collector. */
    public static class Bean {
        public String secret = "field-secret";

        public String getSecret() {
            return "getter-secret";
        }
    }

    @Test
    void aJavaBeanAsDataFailsAsAnUnsupportedType() {
        assertThatThrownBy(() -> render("{{x.secret}}", Map.of("x", new Bean())))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("'data.x'")
                .hasMessageContaining("unsupported type")
                .hasMessageContaining(Bean.class.getName());
        assertThatThrownBy(() -> render("x", Map.of("l", List.of(1, new Bean()))))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("data.l[1]");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{{x.secret}}",
                "{{x.class}}",
                "{{x.empty}}",
                "{{name.length}}",
                "{{name.bytes}}",
                "{{name.class}}"
            })
    void namesAreNeverResolvedThroughGettersOrFieldsOfMapsAndScalars(String template) {
        Map<String, Object> data = Map.of("x", Map.of("a", "1"), "name", "text");
        assertThatThrownBy(() -> render(template, data)).isInstanceOf(PdfOperationException.class);
    }
}

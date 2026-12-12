/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.connector.PdfDelegate;
import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON): the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The delegate's {@code pdfText} up to the
 * limit is a string variable, one character more is a JSON object value that reads back as the same text; a limit
 * outside 1 to 4000 stops the engine at startup. The text is written by the delegate to the process and flushed to
 * the database at the user task, where an over-long string variable would fail.
 */
class StringVariableLimitEngineTest {

    static final ProcessEngine DEFAULT_LIMIT = engine("pdf-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("pdf-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("pdf-limit-nospin", null, false);

    private static PdfConnectorPlugin plugin(Integer limit) {
        PdfConnectorPlugin plugin = new PdfConnectorPlugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, PdfConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        return configuration.buildProcessEngine();
    }

    private static ProcessEngine engine(String name, Integer limit, boolean spin) {
        ProcessEngine engine = build(name, plugin(limit), spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/extract-delegate-plain.bpmn")
                .addClasspathResource("bpmn/extract-delegate-mapped.bpmn")
                .addClasspathResource("bpmn/extract-delegate-mapped-plain.bpmn")
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        NO_SPIN.close();
    }

    /** A one-page PDF whose extracted text is exactly {@code length} characters. */
    private static byte[] pdfWithTextOfLength(int length) throws IOException {
        int characters = length;
        for (int attempt = 0; attempt < 3; attempt++) {
            byte[] pdf = pdf(characters);
            int actual = PdfTestSupport.text(pdf).length();
            if (actual == length) {
                return pdf;
            }
            characters += length - actual;
        }
        throw new IllegalStateException("could not build a PDF with " + length + " characters of text");
    }

    private static byte[] pdf(int characters) throws IOException {
        return pdfOfLines("x".repeat(100), characters);
    }

    /** A one-page PDF with {@code line} written repeatedly until {@code characters} characters are written. */
    private static byte[] pdfOfLines(String line, int characters) throws IOException {
        try (PDDocument document = new PDDocument();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 5);
                content.beginText();
                content.setLeading(6);
                content.newLineAtOffset(10, 780);
                int remaining = characters;
                while (remaining > 0) {
                    int length = Math.min(line.length(), remaining);
                    content.showText(line.substring(0, length));
                    content.newLine();
                    remaining -= length;
                }
                content.endText();
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string)
            throws IOException {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;
        byte[] pdf = pdfWithTextOfLength(length);
        String expected = PdfTestSupport.text(pdf);
        assertThat(expected).hasSize(length);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "extract-delegate-plain",
                        Variables.putValue("operation", "EXTRACT_TEXT").putValue("document", pdf));

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "pdfText");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(expected);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("pdfText")
                        .singleResult()
                        .getValue())
                .isEqualTo(expected);
    }

    @Test
    void anOutputMappingOfTheTypedValueKeepsTheJsonObjectValue() throws IOException {
        byte[] pdf = pdfWithTextOfLength(4001);
        String expected = PdfTestSupport.text(pdf);

        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey("extract-delegate-mapped", Variables.putValue("doc", pdf));

        TypedValue stored = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "typedText");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(stored.getValue()).isEqualTo(expected);
    }

    @Test
    void anOutputMappingOfThePlainVariableIsUnwrappedToAStringAndFailsAtTheStringColumn() throws IOException {
        byte[] pdf = pdfWithTextOfLength(4001);

        assertThatThrownBy(() -> DEFAULT_LIMIT
                        .getRuntimeService()
                        .startProcessInstanceByKey("extract-delegate-mapped-plain", Variables.putValue("doc", pdf)))
                .hasStackTraceContaining("4000");
    }

    @Test
    void textWithQuotesBackslashesAndNonAsciiCharactersSurvivesTheConversion() throws IOException {
        String line =
                "say \"hi\" \\ caf\u00e9 \u20ac 100% {x} \u00fc ".repeat(4).substring(0, 100);
        byte[] pdf = pdfOfLines(line, 2500);
        String expected = PdfTestSupport.text(pdf);
        assertThat(expected).hasSizeGreaterThan(2000).contains("\"hi\"", "\\", "caf\u00e9", "\u20ac");

        ProcessInstance instance = DEFAULT_LIMIT
                .getRuntimeService()
                .startProcessInstanceByKey(
                        "extract-delegate-plain",
                        Variables.putValue("operation", "EXTRACT_TEXT").putValue("document", pdf));

        TypedValue stored = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "pdfText");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(stored.getValue()).isEqualTo(expected);
    }

    @Test
    void aTextOverTheLimitOnAnEngineWithoutAJsonSerializerFailsWithAnExplanation() throws IOException {
        byte[] pdf = pdfWithTextOfLength(2001);

        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey(
                                "extract-delegate-plain",
                                Variables.putValue("operation", "EXTRACT_TEXT").putValue("document", pdf)))
                .hasStackTraceContaining("Cannot store a text of 2001 characters (more than 2000")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
    }

    @Test
    void aTextWithinTheLimitRunsWithoutAJsonSerializer() throws IOException {
        byte[] pdf = pdfWithTextOfLength(2000);

        ProcessInstance instance = NO_SPIN.getRuntimeService()
                .startProcessInstanceByKey(
                        "extract-delegate-plain",
                        Variables.putValue("operation", "EXTRACT_TEXT").putValue("document", pdf));

        TypedValue stored = NO_SPIN.getRuntimeService().getVariableTyped(instance.getId(), "pdfText");
        assertThat(stored).isInstanceOf(StringValue.class);
    }

    @Test
    void theDefaultLimitConstructorUsesTheDocumentedDefault() {
        assertThat((Object) new PdfDelegate(PdfService.withDefaults())).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        PdfConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("pdf-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        PdfConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("pdf-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getStringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void theDelegateRefusesALimitOutsideOneTo4000(int limit) {
        assertThatThrownBy(() -> new PdfDelegate(PdfService.withDefaults(), limit))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void theLimitCannotChangeAfterTheEngineStarted() {
        PdfConnectorPlugin plugin = plugin(null);
        plugin.getService();
        assertThatThrownBy(() -> plugin.setStringVariableLimit(4000)).isInstanceOf(IllegalStateException.class);
    }
}

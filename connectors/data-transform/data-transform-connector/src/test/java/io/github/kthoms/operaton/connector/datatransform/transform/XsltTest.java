/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import static io.github.kthoms.operaton.connector.datatransform.Fixtures.bytes;
import static io.github.kthoms.operaton.connector.datatransform.Fixtures.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** XSLT with the JDK processor: the transformation, and every construct that must be refused. */
class XsltTest {

    private static final String XSL = "xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\"";

    private static Locale previous;

    /** The XML processors localise their messages; the tests read them in English. */
    @BeforeAll
    static void english() {
        previous = Locale.getDefault();
        Locale.setDefault(Locale.ENGLISH);
    }

    @AfterAll
    static void restoreLocale() {
        Locale.setDefault(previous);
    }

    private final DataTransformService service = DataTransformService.withDefaults();

    private Result run(String stylesheet, Object input) {
        return service.xslt(stylesheet, input, Map.of());
    }

    @Test
    void transformsAnOrderIntoASummaryWithAParameter() {
        Result result = service.xslt(text("mappings/order-summary.xsl"), text("fixtures/order.xml"), Map.of());
        Result usd = service.xslt(
                text("mappings/order-summary.xsl"), bytes("fixtures/order.xml"), Map.of("currency", "USD"));

        assertThat(result.found()).isTrue();
        assertThat(result.value())
                .isEqualTo("<summary id=\"O-7\" currency=\"EUR\" lines=\"2\">"
                        + "<item sku=\"A-1\">19</item><item sku=\"B-7\">24.5</item></summary>");
        assertThat(result.size()).isEqualTo(((String) result.value()).length());
        assertThat((String) usd.value()).contains("currency=\"USD\"");
    }

    @Test
    void aTextOutputMethodReturnsPlainText() {
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/>"
                + "<xsl:template match=\"/\"><xsl:value-of select=\"count(//i)\"/></xsl:template></xsl:stylesheet>";

        assertThat(run(stylesheet, "<r><i/><i/><i/></r>").value()).isEqualTo("3");
    }

    @Test
    void anEmptyOutputIsAnEmptyResultNotAMissingOne() {
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/>"
                + "<xsl:template match=\"/\"/></xsl:stylesheet>";

        Result result = run(stylesheet, "<r/>");

        assertThat(result.found()).isTrue();
        assertThat(result.value()).isEqualTo("");
    }

    @Test
    void aStringInputIsReadAsCharactersWhateverItsDeclarationSays() {
        String xml = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><r>äö</r>";
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/>"
                + "<xsl:template match=\"/r\"><xsl:value-of select=\".\"/></xsl:template></xsl:stylesheet>";

        assertThat(run(stylesheet, xml).value()).isEqualTo("äö");
        assertThat(run(stylesheet, xml.getBytes(StandardCharsets.ISO_8859_1)).value())
                .isEqualTo("äö");
    }

    @Test
    void aBadStylesheetNamesTheProblemAndPosition() {
        assertThatThrownBy(() -> run(
                        "<xsl:stylesheet version=\"1.0\" " + XSL
                                + "><xsl:template match=\"/\"><xsl:bogus/></xsl:template></xsl:stylesheet>",
                        "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The stylesheet cannot be compiled: ")
                .hasMessageContaining("line 1")
                .hasMessageContaining("bogus");
        assertThatThrownBy(() -> run("<not-xml", "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The stylesheet cannot be compiled: ")
                .hasMessageContaining("(line 1, column ");
    }

    @Test
    void malformedXmlInputNamesTheProblemAndPosition() {
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + "/>";

        assertThatThrownBy(() -> run(stylesheet, "<r><unclosed></r>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The transformation failed: ")
                .hasMessageContaining("(line 1, column ");
    }

    // XXE and the other forbidden constructs

    @Test
    void aDoctypeInTheInputIsRejectedSoNoExternalEntityIsEverRead(@TempDir Path directory) throws Exception {
        Path secret = Files.writeString(directory.resolve("secret.txt"), "top-secret-content");
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"" + secret.toUri() + "\">]><r>&x;</r>";
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/>"
                + "<xsl:template match=\"/r\"><xsl:value-of select=\".\"/></xsl:template></xsl:stylesheet>";

        assertThatThrownBy(() -> run(stylesheet, xxe))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("DOCTYPE is disallowed")
                .hasMessageNotContaining("top-secret-content");
    }

    @Test
    void aBillionLaughsInputIsRejectedAtTheDoctype() {
        String bomb =
                "<?xml version=\"1.0\"?><!DOCTYPE l [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;\">"
                        + "<!ENTITY c \"&b;&b;&b;&b;&b;&b;&b;&b;\">]><l>&c;</l>";

        assertThatThrownBy(() -> run("<xsl:stylesheet version=\"1.0\" " + XSL + "/>", bomb))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("DOCTYPE is disallowed");
    }

    @Test
    void aStylesheetWithAnExternalEntityIsRejected(@TempDir Path directory) throws Exception {
        Path secret = Files.writeString(directory.resolve("secret.txt"), "top-secret-content");
        String stylesheet = "<?xml version=\"1.0\"?><!DOCTYPE xsl:stylesheet [<!ENTITY x SYSTEM \"" + secret.toUri()
                + "\">]><xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/>"
                + "<xsl:template match=\"/\">&x;</xsl:template></xsl:stylesheet>";

        assertThatThrownBy(() -> run(stylesheet, "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The stylesheet cannot be compiled: ")
                .hasMessageContaining("(line 1, column ")
                .hasMessageContaining("DOCTYPE is disallowed")
                .hasMessageNotContaining("top-secret-content");
    }

    @Test
    void theDocumentFunctionCannotReadAFile(@TempDir Path directory) throws Exception {
        Path secret = Files.writeString(directory.resolve("secret.xml"), "<s>top-secret-content</s>");
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/>"
                + "<xsl:template match=\"/\"><xsl:value-of select=\"document('" + secret.toUri()
                + "')\"/></xsl:template></xsl:stylesheet>";

        assertThatThrownBy(() -> run(stylesheet, "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The transformation failed: File not found: Access to external resources is not allowed");
    }

    @Test
    void importAndIncludeCannotLoadAStylesheetFromAFile(@TempDir Path directory) throws Exception {
        Path other = Files.writeString(
                directory.resolve("other.xsl"),
                "<xsl:stylesheet version=\"1.0\" " + XSL
                        + "><xsl:template match=\"/\">imported</xsl:template></xsl:stylesheet>");
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:import href=\"" + other.toUri()
                + "\"/></xsl:stylesheet>";
        String include = stylesheet.replace("xsl:import", "xsl:include");

        assertThatThrownBy(() -> run(stylesheet, "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The stylesheet cannot be compiled: ")
                .hasMessageContaining("Access to external resources is not allowed");
        assertThatThrownBy(() -> run(include, "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The stylesheet cannot be compiled: ")
                .hasMessageContaining("Access to external resources is not allowed");
    }

    @Test
    void aJavaExtensionFunctionIsRefused() {
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + " xmlns:sys=\"java.lang.System\">"
                + "<xsl:output method=\"text\"/><xsl:template match=\"/\"><xsl:value-of select=\"sys:getProperty('user.dir')\"/>"
                + "</xsl:template></xsl:stylesheet>";

        assertThatThrownBy(() -> run(stylesheet, "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The transformation failed: ")
                .hasMessageContaining("Use of the extension function 'java.lang.System:getProperty' is not allowed");
    }

    @Test
    void aXalanStyleJavaExtensionIsRefusedToo() {
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL
                + " xmlns:rt=\"http://xml.apache.org/xalan/java/java.lang.Runtime\">"
                + "<xsl:template match=\"/\"><xsl:value-of select=\"rt:getRuntime()\"/></xsl:template></xsl:stylesheet>";

        assertThatThrownBy(() -> run(stylesheet, "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith(
                        "The transformation failed: Use of the extension function 'http://xml.apache.org/xalan/java/java.lang.Runtime:getRuntime' is not allowed");
    }

    @Test
    void aScriptElementIsNotExecuted() {
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL
                + " xmlns:ms=\"urn:schemas-microsoft-com:xslt\" xmlns:u=\"urn:u\">"
                + "<ms:script language=\"javascript\" implements-prefix=\"u\">function f(){return 'x';}</ms:script>"
                + "<xsl:output method=\"text\"/><xsl:template match=\"/\"><xsl:value-of select=\"u:f()\"/></xsl:template></xsl:stylesheet>";

        // The JDK's XSLTC refuses the script at compile time on every JDK, with a JDK-specific reason:
        // JDK 25 reports the disallowed extension function, JDK 21 that no class implements the prefix.
        assertThatThrownBy(() -> run(stylesheet, "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .message()
                .satisfiesAnyOf(
                        m -> assertThat(m)
                                .startsWith(
                                        "The stylesheet cannot be compiled: Use of the extension function 'urn:u' is not allowed"),
                        m -> assertThat(m).startsWith("The stylesheet cannot be compiled: Cannot find class 'urn:u'"));
    }

    @Test
    void aBindingThatIsNotAScalarIsRejected() {
        assertThatThrownBy(() -> service.xslt(
                        "<xsl:stylesheet version=\"1.0\" " + XSL + "/>", "<r/>", Map.of("p", java.util.List.of())))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("binding 'p' for the stylesheet");
    }

    // limits

    private static final String COPY_ALL = "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/>"
            + "<xsl:template match=\"/\"><xsl:for-each select=\"//i\"><xsl:value-of select=\".\"/>,</xsl:for-each></xsl:template></xsl:stylesheet>";

    private static String items(int count) {
        return "<r>" + "<i>abc</i>".repeat(count) + "</r>";
    }

    @Test
    void anOutputAtTheLimitPassesAndOneByteMoreFails() {
        Settings at = new Settings(10_000, 8, 10_000, 5000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES);
        Settings below = new Settings(10_000, 7, 10_000, 5000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES);

        assertThat(new DataTransformService(at)
                        .xslt(COPY_ALL, items(2), Map.of())
                        .value())
                .isEqualTo("abc,abc,");
        assertThatThrownBy(() -> new DataTransformService(below).xslt(COPY_ALL, items(2), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The result is larger than the limit of 7 bytes (maxOutputSize)");
    }

    @Test
    void aHugeOutputStopsAtTheLimitInsteadOfFillingTheHeap() {
        Settings small = new Settings(10_000_000, 1000, 10_000, 5000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES);
        String nested =
                "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/><xsl:template match=\"/\">"
                        + "<xsl:for-each select=\"//i\"><xsl:for-each select=\"//i\"><xsl:for-each select=\"//i\">x</xsl:for-each></xsl:for-each></xsl:for-each>"
                        + "</xsl:template></xsl:stylesheet>";

        assertThatThrownBy(() -> new DataTransformService(small).xslt(nested, items(200), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("(maxOutputSize)");
    }

    @Test
    void anInputOverTheLimitFailsBeforeParsing() {
        Settings small = new Settings(10, 1000, 10_000, 5000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES);

        assertThatThrownBy(() -> new DataTransformService(small).xslt(COPY_ALL, items(2), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("(maxInputSize)");
    }

    @Test
    void aStylesheetOverTheLimitFails() {
        Settings small = new Settings(10_000, 1000, 20, 5000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES);

        assertThatThrownBy(() -> new DataTransformService(small).xslt(COPY_ALL, items(2), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("(maxExpressionSize)");
    }

    @Test
    void aTransformationThatRunsPastTheTimeLimitIsStopped() {
        // a clock that advances 400 ms each time it is read: the budget of 1000 ms is used up after a few writes
        AtomicLong clock = new AtomicLong();
        DataTransformService slow = new DataTransformService(
                new Settings(10_000, 100_000, 10_000, 1000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES),
                () -> clock.addAndGet(400_000_000L));

        assertThatThrownBy(() -> slow.xslt(COPY_ALL, items(50), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The evaluation took longer than the limit of 1000 ms (maxEvaluationTime)");
    }

    @Test
    void aRunawayRecursionFailsWithAnExplanationInsteadOfAStackOverflow() {
        String stylesheet = "<xsl:stylesheet version=\"1.0\" " + XSL + "><xsl:output method=\"text\"/>"
                + "<xsl:template name=\"loop\"><xsl:param name=\"n\" select=\"0\"/><xsl:call-template name=\"loop\">"
                + "<xsl:with-param name=\"n\" select=\"$n + 1\"/></xsl:call-template></xsl:template>"
                + "<xsl:template match=\"/\"><xsl:call-template name=\"loop\"/></xsl:template></xsl:stylesheet>";

        assertThatThrownBy(() -> run(stylesheet, "<r/>"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage(
                        "The transformation nests too deeply (stack overflow): check the stylesheet for runaway recursion");
    }
}

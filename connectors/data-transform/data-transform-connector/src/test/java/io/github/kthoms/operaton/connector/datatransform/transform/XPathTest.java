/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import static io.github.kthoms.operaton.connector.datatransform.Fixtures.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** XPath 1.0 on the order fixture: result types, namespaces, bindings, and the refusals. */
class XPathTest {

    private static final Map<String, String> NS = Map.of("o", "http://example.org/orders");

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
    private final String order = text("fixtures/order.xml");

    private Result run(String expression, XPathResultType type) {
        return service.xpath(expression, order, type, NS, Map.of());
    }

    @Test
    void selectsAStringAttributeAndElementText() {
        assertThat(run("/o:order/@id", XPathResultType.STRING).value()).isEqualTo("O-7");
        assertThat(run("/o:order/o:customer", XPathResultType.STRING).value()).isEqualTo("Ada Lovelace");
        assertThat(run("/o:order/o:line[@sku='B-7']/o:price", XPathResultType.STRING)
                        .value())
                .isEqualTo("24.50");
    }

    @Test
    void numbersAreIntegersWhenWholeAndDecimalsOtherwise() {
        assertThat(run("sum(//o:price)", XPathResultType.NUMBER).value()).isEqualTo(34L);
        assertThat(run("sum(//o:price) div 4", XPathResultType.NUMBER).value()).isEqualTo(8.5);
        assertThat(run("count(//o:line)", XPathResultType.NUMBER).value()).isEqualTo(2L);
    }

    @Test
    void aNumberExpressionThatIsNotANumberFailsInsteadOfReturningNaN() {
        assertThatThrownBy(() -> run("number(/o:order/o:customer)", XPathResultType.NUMBER))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("does not evaluate to a number");
    }

    @Test
    void booleans() {
        assertThat(run("count(//o:line) > 1", XPathResultType.BOOLEAN).value()).isEqualTo(true);
        assertThat(run("/o:order/@missing", XPathResultType.BOOLEAN).value()).isEqualTo(false);
    }

    @Test
    void aNodeSetIsAListOfStringValuesInDocumentOrder() {
        Result result = run("//o:line/@sku", XPathResultType.NODESET);

        assertThat(result.value()).isEqualTo(List.of("A-1", "B-7"));
        assertThat(result.found()).isTrue();
        assertThat(result.size()).isEqualTo(6);
    }

    @Test
    void aStringPathThatSelectsNothingIsNotFoundButAFunctionStillReturnsItsValue() {
        Result missing = run("/o:order/o:nothing", XPathResultType.STRING);
        Result attribute = run("/o:order/@missing", XPathResultType.STRING);
        Result empty = service.xpath("/r", "<r/>", XPathResultType.STRING, Map.of(), Map.of());

        assertThat(missing.found()).isFalse();
        assertThat(missing.value()).isNull();
        assertThat(attribute.found()).isFalse();
        assertThat(empty.found()).isTrue();
        assertThat(empty.value()).isEqualTo("");
        assertThat(run("concat('a', 'b')", XPathResultType.STRING).value()).isEqualTo("ab");
        assertThat(run("string(/o:order/o:nothing)", XPathResultType.STRING).found())
                .isTrue();
    }

    @Test
    void anEmptyNodeSetIsNotFound() {
        Result result = run("//o:nothing", XPathResultType.NODESET);

        assertThat(result.found()).isFalse();
        assertThat(result.value()).isNull();
    }

    @Test
    void theRootNodeHasTheStringValueOfItsText() {
        assertThat(service.xpath("/", "<r>a<b>c</b></r>", XPathResultType.NODESET, Map.of(), Map.of())
                        .value())
                .isEqualTo(List.of("ac"));
    }

    @Test
    void bindingsAreValuesNotExpressionText() {
        String hostile = "x' or '1'='1";

        Result bound = service.xpath(
                "/o:order/o:line[@sku=$sku]/o:price", order, XPathResultType.STRING, NS, Map.of("sku", "A-1"));
        Result injection =
                service.xpath("count(//o:line[@sku=$sku])", order, XPathResultType.NUMBER, NS, Map.of("sku", hostile));
        Result number = service.xpath("count(//o:line) = $n", order, XPathResultType.BOOLEAN, NS, Map.of("n", 2));

        assertThat(bound.value()).isEqualTo("9.50");
        assertThat(injection.value()).isEqualTo(0L);
        assertThat(number.value()).isEqualTo(true);
    }

    @Test
    void anUnboundVariableAndABadBindingFail() {
        assertThatThrownBy(() -> service.xpath("$x", order, XPathResultType.STRING, NS, Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("variable '$x', which has no binding");
        assertThatThrownBy(() -> service.xpath("$x", order, XPathResultType.STRING, NS, Map.of("x", List.of())))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("binding 'x' for the XPath expression");
    }

    @Test
    void anInvalidExpressionFails() {
        assertThatThrownBy(() -> run("//o:line[", XPathResultType.STRING))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The XPath expression is invalid: ");
    }

    @Test
    void aPrefixWithoutANamespaceFails() {
        assertThatThrownBy(() -> service.xpath("//p:line", order, XPathResultType.STRING, Map.of(), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("Prefix must resolve to a namespace: p");
    }

    @Test
    void aDoctypeInTheInputIsRejectedSoNoExternalEntityIsEverRead(@TempDir Path directory) throws Exception {
        Path secret = Files.writeString(directory.resolve("secret.txt"), "top-secret-content");
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"" + secret.toUri() + "\">]><r>&x;</r>";

        assertThatThrownBy(() -> service.xpath("/r", xxe, XPathResultType.STRING, Map.of(), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The input is not acceptable XML (line 1, column ")
                .hasMessageContaining("DOCTYPE is disallowed")
                .hasMessageNotContaining("top-secret-content");
    }

    @Test
    void anExtensionFunctionIsRefused() {
        assertThatThrownBy(() -> service.xpath(
                        "java:java.lang.System.getProperty('user.dir')",
                        "<r/>",
                        XPathResultType.STRING,
                        Map.of(),
                        Map.of()))
                .isInstanceOf(DataTransformException.class);
    }

    @Test
    void malformedXmlNamesThePosition() {
        assertThatThrownBy(() -> service.xpath("/", "<r><b></r>", XPathResultType.STRING, Map.of(), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The input is not acceptable XML (line 1, column ");
    }

    @Test
    void aStringResultOverTheOutputLimitFails() {
        Settings small = new Settings(10_000, 5, 10_000, 5000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES);
        DataTransformService limited = new DataTransformService(small);

        assertThat(limited.xpath("/r", "<r>12345</r>", XPathResultType.STRING, Map.of(), Map.of())
                        .value())
                .isEqualTo("12345");
        assertThatThrownBy(() -> limited.xpath("/r", "<r>123456</r>", XPathResultType.STRING, Map.of(), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The result is larger than the limit of 5 bytes (maxOutputSize)");
        assertThatThrownBy(() -> limited.xpath(
                        "//i", "<r><i>123</i><i>456</i></r>", XPathResultType.NODESET, Map.of(), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("(maxOutputSize)");
    }

    @Test
    void anInputOverTheLimitFails() {
        Settings small = new Settings(5, 100, 10_000, 5000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES);

        assertThatThrownBy(() -> new DataTransformService(small)
                        .xpath("/r", "<r>123</r>", XPathResultType.STRING, Map.of(), Map.of()))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The input is larger than the limit of 5 bytes (maxInputSize)");
    }
}

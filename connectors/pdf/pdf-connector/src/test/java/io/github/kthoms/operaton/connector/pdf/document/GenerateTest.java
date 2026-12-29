/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.pages;
import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Template rendering and layout, checked by reading the generated PDF back with PDFBox. */
class GenerateTest {

    private final PdfService service = PdfService.withDefaults();

    private PdfService.Document generate(String template, Map<String, ?> data) {
        return service.generate(template, null, data, null, null, null, null);
    }

    @Test
    void rendersTemplateDataIntoTheDocument() {
        PdfService.Document document = generate(
                "<h1>Order {{id}}</h1><p>Hello <b>{{name}}</b>, total {{total}}.</p>",
                Map.of("id", "A-17", "name", "Alice", "total", 12.5));

        assertThat(document.pages()).isEqualTo(1);
        assertThat(text(document.bytes())).contains("Order A-17").contains("Hello Alice, total 12.5.");
    }

    @Test
    void escapesHtmlInDataButNotInTriplemustache() {
        PdfService.Document document =
                generate("<p>{{name}}</p>{{{markup}}}", Map.of("name", "<b>x</b> & y", "markup", "<p>bold</p>"));

        assertThat(text(document.bytes())).contains("<b>x</b> & y").contains("bold");
    }

    @Test
    void rendersListsAndNestedLists() {
        PdfService.Document document = generate(
                "<ul><li>one<ul><li>nested</li></ul></li><li>two</li></ul><ol><li>first</li><li>second</li></ol>",
                Map.of());

        String text = text(document.bytes());
        assertThat(text).contains("• one").contains("• nested").contains("• two");
        assertThat(text).contains("1. first").contains("2. second");
    }

    @Test
    void rendersTablesWithRowsFromSections() {
        PdfService.Document document = generate(
                "<table><tr><th>Item</th><th>Price</th></tr>{{#items}}<tr><td>{{name}}</td><td>{{price}}</td></tr>{{/items}}</table>",
                Map.of("items", List.of(Map.of("name", "Pen", "price", 3), Map.of("name", "Ink", "price", 7))));

        assertThat(text(document.bytes()))
                .contains("Item")
                .contains("Pen")
                .contains("Ink")
                .contains("7");
    }

    @Test
    void wrapsLongParagraphsAndBreaksOverlongWords() {
        String longWord = "x".repeat(300);
        PdfService.Document document = generate(
                "<p>{{words}}</p><p>{{longWord}}</p>",
                Map.of("words", "lorem ipsum ".repeat(120), "longWord", longWord));

        String text = text(document.bytes());
        assertThat(text.replace("\n", "").replace(" ", "")).contains(longWord);
        assertThat(text.lines().count()).isGreaterThan(10);
    }

    @Test
    void paginatesAndNumbersThePages() {
        List<Map<String, String>> rows = IntStream.range(0, 120)
                .mapToObj(i -> Map.of("line", "Row number " + i))
                .toList();

        PdfService.Document document = service.generate(
                "{{#rows}}<p>{{line}}</p>{{/rows}}", null, Map.of("rows", rows), null, null, null, true);

        assertThat(document.pages()).isGreaterThan(1).isEqualTo(pages(document.bytes()));
        String text = text(document.bytes());
        assertThat(text).contains("Row number 0").contains("Row number 119");
        assertThat(text).contains("1 / " + document.pages()).contains(document.pages() + " / " + document.pages());
    }

    @Test
    void noFooterWithoutPageNumbers() {
        assertThat(text(generate("<p>hello</p>", Map.of()).bytes())).doesNotContain("1 / 1");
    }

    @Test
    void pageSizeMarginAndTitleAreApplied() throws IOException {
        PdfService.Document document = service.generate(
                "<html><head><title>From HTML</title></head><body><p>x</p></body></html>",
                null,
                Map.of(),
                "Explicit title",
                PageSize.LETTER,
                25.0,
                null);

        try (PDDocument pdf = Loader.loadPDF(document.bytes())) {
            assertThat(pdf.getPage(0).getMediaBox().getWidth()).isEqualTo(PDRectangle.LETTER.getWidth());
            assertThat(pdf.getPage(0).getMediaBox().getHeight()).isEqualTo(PDRectangle.LETTER.getHeight());
            assertThat(pdf.getDocumentInformation().getTitle()).isEqualTo("Explicit title");
        }
        PdfService.Document untitled =
                generate("<html><head><title>From HTML</title></head><body><p>x</p></body></html>", Map.of());
        try (PDDocument pdf = Loader.loadPDF(untitled.bytes())) {
            assertThat(pdf.getPage(0).getMediaBox().getWidth()).isEqualTo(PDRectangle.A4.getWidth());
            assertThat(pdf.getPage(0).getMediaBox().getHeight()).isEqualTo(PDRectangle.A4.getHeight());
            assertThat(pdf.getDocumentInformation().getTitle()).isEqualTo("From HTML");
        }
    }

    @Test
    void alignmentIsApplied() throws IOException {
        // right aligned text ends near the right margin: the extracted text still reads the same
        PdfService.Document document =
                generate("<p align=\"right\">to the right</p><p align=\"center\">centre</p>", Map.of());

        assertThat(text(document.bytes())).contains("to the right").contains("centre");
        assertThatThrownBy(() -> generate("<p align=\"justify\">x</p>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Unsupported align value on <p>");
    }

    @Test
    void namedTemplateIsUsed(@TempDir Path directory) throws IOException {
        Path file = Files.writeString(directory.resolve("letter.html"), "<p>Dear {{name}}</p>");
        PdfService withTemplates = new PdfService(
                PdfService.Settings.defaults(),
                TemplateRegistry.load(
                        Map.of("letter", file.toString(), "invoice", "classpath:templates/invoice.html")));

        PdfService.Document letter =
                withTemplates.generate(null, "letter", Map.of("name", "Bob"), null, null, null, null);
        PdfService.Document invoice = withTemplates.generate(
                null,
                "invoice",
                Map.of(
                        "number",
                        "2026-1",
                        "customer",
                        "ACME",
                        "items",
                        List.of(Map.of("name", "Widget", "price", "9.99")),
                        "total",
                        "9.99"),
                null,
                null,
                null,
                null);

        assertThat(text(letter.bytes())).contains("Dear Bob");
        assertThat(text(invoice.bytes()))
                .contains("Invoice 2026-1")
                .contains("ACME")
                .contains("Widget");
        assertThatThrownBy(() -> withTemplates.generate(null, "missing", Map.of(), null, null, null, null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Unknown template; configured templates")
                .hasMessageContaining("letter");
    }

    @Test
    void registryFailsAtStartupForMissingOrInvalidTemplates(@TempDir Path directory) throws IOException {
        Path broken = Files.writeString(directory.resolve("broken.html"), "<p>{{#open}}</p>");

        assertThatThrownBy(() -> TemplateRegistry.load(Map.of("a", "classpath:nope.html")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Template 'a'")
                .hasMessageContaining("not found");
        assertThatThrownBy(() -> TemplateRegistry.load(
                        Map.of("a", directory.resolve("none.html").toString())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Template 'a'");
        assertThatThrownBy(() -> TemplateRegistry.load(Map.of("b", broken.toString())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Template 'b'")
                .hasMessageContaining("Invalid template");
    }

    @Test
    void exactlyOneTemplateSourceIsRequired() {
        assertThatThrownBy(() -> service.generate(null, null, Map.of(), null, null, null, null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Exactly one of 'template' and 'templateName'");
        assertThatThrownBy(() -> service.generate("<p>x</p>", "a", Map.of(), null, null, null, null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Exactly one of 'template' and 'templateName'");
    }

    // ---- failures: nothing is silently dropped ----

    @Test
    void missingVariableFails() {
        assertThatThrownBy(() -> generate("<p>{{absent}}</p>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("absent");
    }

    @Test
    void nullValueFails() {
        Map<String, Object> data = new HashMap<>();
        data.put("name", null);

        assertThatThrownBy(() -> generate("<p>{{name}}</p>", data))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("name");
    }

    @Test
    void missingSectionFails() {
        assertThatThrownBy(() -> generate("{{#rows}}<p>x</p>{{/rows}}<p>y</p>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("rows");
    }

    @Test
    void templatesCannotReachJavaObjects() {
        // no reflection: a string has no 'class' or 'length', and arbitrary objects are rejected up front
        assertThatThrownBy(() -> generate("<p>{{name.class.name}}</p>", Map.of("name", "x")))
                .isInstanceOf(PdfOperationException.class);
        assertThatThrownBy(() -> generate("<p>{{name.length}}</p>", Map.of("name", "x")))
                .isInstanceOf(PdfOperationException.class);
        assertThatThrownBy(() -> generate(
                        "<p>{{thing}}</p>",
                        Map.of("thing", new StringBuilder("x").reverse().getClass())))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("unsupported type java.lang.Class");
        assertThatThrownBy(() -> generate("<p>{{#a}}{{b}}{{/a}}</p>", Map.of("a", List.of(Map.of("b", new Object())))))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("data.a[0].b");
    }

    @Test
    void invalidTemplateFails() {
        assertThatThrownBy(() -> generate("<p>{{#open}}</p>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Invalid template");
    }

    @Test
    void unsupportedElementsAndAttributesFail() {
        assertThatThrownBy(() -> generate("<p>a</p><img src=\"x.png\">", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Unsupported element <img>");
        assertThatThrownBy(() -> generate("<style>p{}</style><p>a</p>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Unsupported element <style>");
        assertThatThrownBy(() -> generate("<p>a</p><script>1</script>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Unsupported element <script>");
        assertThatThrownBy(() -> generate("<p style=\"color:red\">a</p>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Unsupported attribute 'style' on <p>");
    }

    @Test
    void misplacedStructureFails() {
        assertThatThrownBy(() -> generate("<ul><p>x</p></ul>", Map.of())).isInstanceOf(PdfOperationException.class);
        assertThatThrownBy(() -> generate("<li>x</li>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("<li> is only allowed inside its list");
        assertThatThrownBy(() -> generate("<table><tr><td><p>block in cell</p></td></tr></table>", Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("<p> is not allowed inside text content");
    }

    @Test
    void emptyDocumentFails() {
        assertThatThrownBy(() -> generate("{{#none}}<p>x</p>{{/none}}", Map.of("none", List.of())))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("no text");
    }

    @Test
    void characterOutsideTheBuiltInFontFailsAndNamesTheCharacter() {
        assertThatThrownBy(() -> generate("<p>{{name}}</p>", Map.of("name", "SECRET-Zażółć")))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("U+017C")
                .hasMessageContaining("fonts.regular")
                .message()
                .doesNotContain("SECRET")
                .doesNotContain("Za");
    }

    @Test
    void builtInFontsCoverLatin1AndTheEuroSign() {
        assertThat(text(generate("<p>{{name}}</p>", Map.of("name", "Müller, Zoë – 12 €"))
                        .bytes()))
                .contains("Müller, Zoë – 12 €");
    }

    @Test
    void pageLimitIsEnforced() {
        PdfService limited = new PdfService(
                new PdfService.Settings(PageSize.A4, 20, false, FontConfig.builtIn(), 1024 * 1024, 2),
                TemplateRegistry.empty());
        List<Map<String, String>> rows = IntStream.range(0, 400)
                .mapToObj(i -> Map.of("line", "Row " + i))
                .toList();

        assertThatThrownBy(() -> limited.generate(
                        "{{#rows}}<p>{{line}}</p>{{/rows}}", null, Map.of("rows", rows), null, null, null, null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("limit of 2 pages");
    }

    @Test
    void tableRowTallerThanAPageFails() {
        List<String> words = new ArrayList<>();
        IntStream.range(0, 4000).forEach(i -> words.add("word" + i));

        assertThatThrownBy(() ->
                        generate("<table><tr><td>{{text}}</td></tr></table>", Map.of("text", String.join(" ", words))))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("taller than a page");
    }

    @Test
    void invalidMarginFails() {
        assertThatThrownBy(() -> service.generate("<p>x</p>", null, Map.of(), null, null, 5.0, null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("between 10 and 60");
        assertThatThrownBy(() -> PageSize.parse("B7"))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Unknown page size; known");
    }

    // ---- fonts ----

    @Test
    void embeddedFontRendersCharactersOutsideTheBuiltInSet(@TempDir Path directory) throws IOException {
        Path font = PdfTestSupport.dejaVu(directory);
        PdfService unicode = new PdfService(
                new PdfService.Settings(
                        PageSize.A4, 20, false, new FontConfig(font, null, null, null, null), 1024 * 1024, 10),
                TemplateRegistry.empty());

        PdfService.Document document = unicode.generate(
                "<p>{{name}} <b>bold</b> <code>code</code></p>",
                null,
                Map.of("name", "Zażółć gęślą"),
                null,
                null,
                null,
                null);

        assertThat(text(document.bytes()))
                .contains("Zażółć gęślą")
                .contains("bold")
                .contains("code");
    }

    @Test
    void fontConfigurationIsValidated(@TempDir Path directory) throws IOException {
        Path notAFont = Files.writeString(directory.resolve("fake.ttf"), "not a font");

        assertThatThrownBy(() -> new FontConfig(directory.resolve("none.ttf"), null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not exist");
        assertThatThrownBy(() -> new FontConfig(null, notAFont, null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("needs a regular font file");
        PdfService broken = new PdfService(
                new PdfService.Settings(
                        PageSize.A4, 20, false, new FontConfig(notAFont, null, null, null, null), 1024, 10),
                TemplateRegistry.empty());
        assertThatThrownBy(() -> broken.generate("<p>x</p>", null, Map.of(), null, null, null, null))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("cannot be loaded");
    }

    @Test
    void tableRowsWithoutCellsFailNamingTheElement() {
        for (String table : List.of(
                "<table><tr></tr></table>",
                "<table><tbody><tr></tr></tbody></table>",
                "<table><tr><td>a</td></tr><tr> </tr></table>")) {
            assertThatThrownBy(() -> generate("<p>x</p>" + table, Map.of()))
                    .as(table)
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessageContaining("<tr> has no <td> or <th> cells");
        }
    }

    @Test
    void markupNestedDeeperThanTheLimitFailsLoudlyInsteadOfOverflowingTheStack() {
        int limit = HtmlPdfRenderer.MAX_NESTING_DEPTH;
        // far deeper than any stack could take: the check runs before the recursive layout
        String deep = "<div>".repeat(20_000) + "x" + "</div>".repeat(20_000);
        assertThatThrownBy(() -> generate(deep, Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessage("The document nests elements deeper than the limit of %d levels (html and body not counted)"
                        .formatted(limit));
    }

    @Test
    void theNestingLimitIsExactlyTheDocumentedNumberOfLevels() {
        int limit = HtmlPdfRenderer.MAX_NESTING_DEPTH;
        // html and body are not counted: `limit` nested divs are the deepest accepted markup
        String accepted = "<div>".repeat(limit) + "deep text" + "</div>".repeat(limit);
        assertThat(text(generate(accepted, Map.of()).bytes())).contains("deep text");

        String refused = "<div>".repeat(limit + 1) + "deep text" + "</div>".repeat(limit + 1);
        assertThatThrownBy(() -> generate(refused, Map.of()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessage("The document nests elements deeper than the limit of %d levels (html and body not counted)"
                        .formatted(limit));
    }

    @Test
    void markupNestedWithinTheLimitStillRenders() {
        // html and body take two levels; 50 divs are well inside the limit
        String nested = "<div>".repeat(50) + "deep text" + "</div>".repeat(50);
        assertThat(text(generate(nested, Map.of()).bytes())).contains("deep text");
    }
}

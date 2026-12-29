/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/**
 * Lays out a restricted HTML subset as a PDF with Apache PDFBox. This is not a browser engine: there is no CSS, no
 * images and no scripting. The subset is strict, an element or attribute outside it fails the rendering instead of
 * being dropped.
 *
 * <ul>
 *   <li>Blocks: {@code h1}-{@code h6}, {@code p}, {@code div}, {@code hr}, {@code ul}/{@code ol}/{@code li} (nestable),
 *       {@code table} with {@code thead}/{@code tbody}/{@code tfoot}/{@code tr}/{@code th}/{@code td} (columns of equal
 *       width, rows are not split across pages).
 *   <li>Inline: {@code strong}/{@code b}, {@code em}/{@code i}, {@code code}, {@code span}, {@code a} (rendered as
 *       its text), {@code br}.
 *   <li>Document: {@code html}, {@code head}, {@code title} (the PDF title), {@code meta}, {@code body}.
 *   <li>Attributes: {@code id}, {@code class}, {@code title}, {@code lang}, {@code href} (ignored by the layout) and
 *       {@code align} ({@code left}, {@code center}, {@code right}) on blocks and cells.
 * </ul>
 *
 * Instances hold no state; every call renders into its own document. Thread-safe.
 */
public final class HtmlPdfRenderer {

    /** What to render and how. */
    public record Options(
            PageSize pageSize, double marginMillimetres, boolean pageNumbers, FontConfig fonts, int maxPages) {
        public Options {
            if (!(marginMillimetres >= 10 && marginMillimetres <= 60)) {
                throw new PdfOperationException("The page margin must be between 10 and 60 millimetres");
            }
            if (maxPages < 1) {
                throw new PdfOperationException("maxPages must be at least 1, got " + maxPages);
            }
        }
    }

    /** The rendered document. */
    public record Rendered(byte[] bytes, int pages) {}

    /** The deepest element nesting accepted; the layout recurses per level, so deeper input would overflow the stack. */
    static final int MAX_NESTING_DEPTH = 100;

    private static final float POINTS_PER_MM = 72f / 25.4f;
    private static final float BASE_SIZE = 11f;
    private static final float CELL_SIZE = 10f;
    private static final float LINE_FACTOR = 1.25f;
    private static final float CELL_PADDING = 4f;
    private static final float LIST_INDENT = 20f;
    private static final float[] HEADING_SIZES = {24f, 20f, 16f, 14f, 12f, 11f};

    private static final Set<String> BLOCKS =
            Set.of("h1", "h2", "h3", "h4", "h5", "h6", "p", "div", "hr", "ul", "ol", "table");
    private static final Set<String> STRUCTURE = Set.of("li", "thead", "tbody", "tfoot", "tr", "th", "td");
    private static final Set<String> INLINE = Set.of("strong", "b", "em", "i", "code", "span", "a", "br");
    private static final Set<String> DOCUMENT = Set.of("html", "head", "title", "meta", "body");
    private static final Set<String> ATTRIBUTES = Set.of("id", "class", "title", "lang", "href", "align");

    /**
     * Renders an HTML document.
     *
     * @param html the HTML; parsed leniently, then validated against the subset
     * @param title the PDF title, or {@code null} to use the HTML {@code title}
     * @throws PdfOperationException for an unsupported element, attribute or character, an empty document, a table
     *     row taller than a page, or more pages than {@code maxPages}
     */
    public Rendered render(String html, String title, Options options) {
        Document parsed = Jsoup.parse(html);
        validate(parsed);
        if (parsed.body().text().isBlank()) {
            throw new PdfOperationException("The template produced no text: the document would be empty");
        }
        String documentTitle = title != null ? title : parsed.title();
        try (PDDocument document = new PDDocument()) {
            Fonts fonts = Fonts.load(document, options.fonts());
            Layout layout = new Layout(document, fonts, options);
            layout.blocks(parsed.body(), 0f, Align.LEFT);
            layout.finish();
            PDDocumentInformation information = new PDDocumentInformation();
            if (!documentTitle.isBlank()) {
                information.setTitle(documentTitle);
            }
            information.setCreator("Operaton PDF connector");
            document.setDocumentInformation(information);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return new Rendered(out.toByteArray(), document.getNumberOfPages());
        } catch (IOException e) {
            throw new PdfOperationException("Writing the PDF failed: " + e.getMessage(), e);
        }
    }

    private static void validate(Document document) {
        // html and body are not counted: depth 2 is the body, so a child of the body is level 1
        document.traverse((node, depth) -> {
            if (node instanceof Element && depth - 2 > MAX_NESTING_DEPTH) {
                throw new PdfOperationException(
                        "The document nests elements deeper than the limit of %d levels (html and body not counted)"
                                .formatted(MAX_NESTING_DEPTH));
            }
        });
        for (Element element : document.getAllElements()) {
            String tag = element.tagName();
            if (!(DOCUMENT.contains(tag) || BLOCKS.contains(tag) || STRUCTURE.contains(tag) || INLINE.contains(tag))
                    && !element.equals(document)) {
                throw new PdfOperationException(
                        "Unsupported element <%s>; supported: %s".formatted(tag, supportedElements()));
            }
            if (tag.equals("meta") || tag.equals("html") || tag.equals("head") || tag.equals("body")) {
                continue;
            }
            for (org.jsoup.nodes.Attribute attribute : element.attributes()) {
                if (!ATTRIBUTES.contains(attribute.getKey())) {
                    throw new PdfOperationException("Unsupported attribute '%s' on <%s>; supported: %s"
                            .formatted(
                                    attribute.getKey(),
                                    tag,
                                    ATTRIBUTES.stream().sorted().toList()));
                }
            }
        }
    }

    private static List<String> supportedElements() {
        List<String> all = new ArrayList<>();
        all.addAll(DOCUMENT);
        all.addAll(BLOCKS);
        all.addAll(STRUCTURE);
        all.addAll(INLINE);
        all.sort(String::compareTo);
        return all;
    }

    private enum Align {
        LEFT,
        CENTER,
        RIGHT;

        static Align of(Element element, Align inherited) {
            if (!element.hasAttr("align")) {
                return inherited;
            }
            String value = element.attr("align").trim().toLowerCase(Locale.ROOT);
            return switch (value) {
                case "left" -> LEFT;
                case "center" -> CENTER;
                case "right" -> RIGHT;
                default ->
                    throw new PdfOperationException("Unsupported align value on <%s>; supported: left, center, right"
                            .formatted(element.tagName()));
            };
        }
    }

    private record Style(boolean bold, boolean italic, boolean mono) {}

    /** A whitespace-free piece of text; {@code lineBreak} tokens have no text. */
    private record Token(String text, Style style, boolean spaceBefore, boolean lineBreak) {}

    private record Fonts(PDFont regular, PDFont bold, PDFont italic, PDFont boldItalic, PDFont mono) {

        static Fonts load(PDDocument document, FontConfig config) throws IOException {
            if (config.regular() == null) {
                return new Fonts(
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA),
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD),
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA_OBLIQUE),
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD_OBLIQUE),
                        new PDType1Font(Standard14Fonts.FontName.COURIER));
            }
            PDFont regular = load(document, config.regular());
            return new Fonts(
                    regular,
                    config.bold() == null ? regular : load(document, config.bold()),
                    config.italic() == null ? regular : load(document, config.italic()),
                    config.boldItalic() == null ? regular : load(document, config.boldItalic()),
                    config.mono() == null ? regular : load(document, config.mono()));
        }

        private static PDFont load(PDDocument document, java.nio.file.Path file) throws IOException {
            try {
                return PDType0Font.load(document, file.toFile());
            } catch (IOException e) {
                throw new PdfOperationException(
                        "Font file '%s' cannot be loaded: %s".formatted(file, e.getMessage()), e);
            }
        }

        PDFont of(Style style) {
            if (style.mono()) {
                return mono;
            }
            if (style.bold()) {
                return style.italic() ? boldItalic : bold;
            }
            return style.italic() ? italic : regular;
        }
    }

    /** One laid-out line: the words with their x offsets relative to the line start. */
    private record Placed(String text, Style style, float x) {}

    private record Line(List<Placed> words, float width) {}

    private static float width(Fonts fonts, Style style, String text, float size) {
        try {
            return fonts.of(style).getStringWidth(text) / 1000f * size;
        } catch (IllegalArgumentException | IOException e) {
            // Name the code point only: the text comes from process data and must not reach the
            // exception message, which the engine stores and shows in Cockpit.
            throw new PdfOperationException(
                    "The character %s cannot be set in the document font %s (configure a TrueType font with"
                                    .formatted(firstUnencodable(fonts.of(style), text), style)
                            + " operaton.extensions.connector.pdf.fonts.regular for characters outside the built-in"
                            + " WinAnsi set)",
                    e);
        }
    }

    private static String firstUnencodable(PDFont font, String text) {
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            try {
                font.encode(new String(Character.toChars(codePoint)));
            } catch (IllegalArgumentException | IOException e) {
                return "U+%04X".formatted(codePoint);
            }
            i += Character.charCount(codePoint);
        }
        return "(unknown: the font rejected the text as a whole)";
    }

    /** Collects inline content of an element into tokens, collapsing whitespace like HTML. */
    private static final class Inline {
        final List<Token> tokens = new ArrayList<>();
        private boolean pendingSpace;

        void collect(Node node, Style style) {
            if (node instanceof TextNode text) {
                String value = text.getWholeText();
                int i = 0;
                while (i < value.length()) {
                    if (Character.isWhitespace(value.charAt(i))) {
                        pendingSpace = true;
                        i++;
                        continue;
                    }
                    int j = i;
                    while (j < value.length() && !Character.isWhitespace(value.charAt(j))) {
                        j++;
                    }
                    tokens.add(new Token(value.substring(i, j), style, pendingSpace, false));
                    pendingSpace = false;
                    i = j;
                }
            } else if (node instanceof Element element) {
                String tag = element.tagName();
                if (tag.equals("br")) {
                    tokens.add(new Token(null, style, false, true));
                    pendingSpace = false;
                    return;
                }
                if (!INLINE.contains(tag)) {
                    throw new PdfOperationException(
                            "<%s> is not allowed inside text content (paragraph, heading, list item, table cell)"
                                    .formatted(tag));
                }
                Style inner = switch (tag) {
                    case "strong", "b" -> new Style(true, style.italic(), style.mono());
                    case "em", "i" -> new Style(style.bold(), true, style.mono());
                    case "code" -> new Style(style.bold(), style.italic(), true);
                    default -> style;
                };
                for (Node child : element.childNodes()) {
                    collect(child, inner);
                }
            }
        }

        boolean isEmpty() {
            return tokens.stream().allMatch(t -> t.lineBreak());
        }
    }

    private static final class Layout {
        private final PDDocument document;
        private final Fonts fonts;
        private final Options options;
        private final PDRectangle box;
        private final float left;
        private final float right;
        private final float top;
        private final float bottom;
        private PDPage page;
        private PDPageContentStream stream;
        private float y;

        Layout(PDDocument document, Fonts fonts, Options options) throws IOException {
            this.document = document;
            this.fonts = fonts;
            this.options = options;
            this.box = options.pageSize().rectangle();
            float margin = (float) (options.marginMillimetres() * POINTS_PER_MM);
            this.left = margin;
            this.right = box.getWidth() - margin;
            this.top = box.getHeight() - margin;
            this.bottom = margin;
            newPage();
        }

        private void newPage() throws IOException {
            if (document.getNumberOfPages() >= options.maxPages()) {
                throw new PdfOperationException(
                        "The document exceeds the limit of %d pages (maxPages)".formatted(options.maxPages()));
            }
            if (stream != null) {
                stream.close();
            }
            page = new PDPage(box);
            document.addPage(page);
            stream = new PDPageContentStream(document, page);
            y = top;
        }

        private void ensureSpace(float height) throws IOException {
            if (y - height < bottom) {
                newPage();
            }
        }

        void finish() throws IOException {
            stream.close();
            if (!options.pageNumbers()) {
                return;
            }
            int total = document.getNumberOfPages();
            for (int i = 0; i < total; i++) {
                String label = (i + 1) + " / " + total;
                float size = 9f;
                float labelWidth = width(fonts, new Style(false, false, false), label, size);
                try (PDPageContentStream footer = new PDPageContentStream(
                        document, document.getPage(i), PDPageContentStream.AppendMode.APPEND, true, true)) {
                    footer.beginText();
                    footer.setFont(fonts.regular(), size);
                    footer.newLineAtOffset((box.getWidth() - labelWidth) / 2f, bottom / 2f);
                    footer.showText(label);
                    footer.endText();
                }
            }
        }

        // ---- blocks ----

        void blocks(Element parent, float indent, Align align) throws IOException {
            Inline group = new Inline();
            for (Node child : parent.childNodes()) {
                if (child instanceof Element element && BLOCKS.contains(element.tagName())) {
                    paragraph(group, indent, BASE_SIZE, align, 6f, null);
                    group = new Inline();
                    block(element, indent, align);
                } else if (child instanceof Element element && STRUCTURE.contains(element.tagName())) {
                    throw new PdfOperationException("<%s> is only allowed inside its list or table, found in <%s>"
                            .formatted(element.tagName(), parent.tagName()));
                } else {
                    group.collect(child, new Style(false, false, false));
                }
            }
            paragraph(group, indent, BASE_SIZE, align, 6f, null);
        }

        private void block(Element element, float indent, Align inherited) throws IOException {
            String tag = element.tagName();
            Align align = Align.of(element, inherited);
            switch (tag) {
                case "p" -> paragraph(inline(element, false), indent, BASE_SIZE, align, 6f, null);
                case "div" -> blocks(element, indent, align);
                case "hr" -> rule(indent);
                case "ul", "ol" -> list(element, indent, align);
                case "table" -> table(element, indent);
                default -> {
                    int level = tag.charAt(1) - '0';
                    float size = HEADING_SIZES[level - 1];
                    y -= size * 0.4f;
                    ensureSpace(size * LINE_FACTOR * 2);
                    paragraph(inline(element, true), indent, size, align, size * 0.3f, null);
                }
            }
        }

        private Inline inline(Element element, boolean bold) {
            Inline inline = new Inline();
            Style base = new Style(bold, false, false);
            for (Node child : element.childNodes()) {
                inline.collect(child, base);
            }
            return inline;
        }

        private void rule(float indent) throws IOException {
            ensureSpace(12f);
            y -= 6f;
            stream.setLineWidth(0.7f);
            stream.moveTo(left + indent, y);
            stream.lineTo(right, y);
            stream.stroke();
            y -= 6f;
        }

        private void list(Element list, float indent, Align align) throws IOException {
            boolean ordered = list.tagName().equals("ol");
            int number = 1;
            for (Node child : list.childNodes()) {
                if (child instanceof TextNode text && text.isBlank()) {
                    continue;
                }
                if (!(child instanceof Element item) || !item.tagName().equals("li")) {
                    throw new PdfOperationException("<%s> may only contain <li> elements".formatted(list.tagName()));
                }
                String marker = ordered ? (number++) + "." : "•";
                listItem(item, marker, indent, Align.of(item, align));
            }
            y -= 2f;
        }

        private void listItem(Element item, String marker, float indent, Align align) throws IOException {
            float contentIndent = indent + LIST_INDENT;
            Inline group = new Inline();
            String pendingMarker = marker;
            for (Node child : item.childNodes()) {
                if (child instanceof Element element
                        && (element.tagName().equals("ul") || element.tagName().equals("ol"))) {
                    if (pendingMarker != null || !group.isEmpty()) {
                        paragraph(group, contentIndent, BASE_SIZE, align, 2f, pendingMarker, indent);
                        pendingMarker = null;
                    }
                    group = new Inline();
                    list(element, contentIndent, align);
                } else if (child instanceof Element element && BLOCKS.contains(element.tagName())) {
                    throw new PdfOperationException(
                            "<%s> is not allowed inside <li>; use text, inline elements or a nested list"
                                    .formatted(element.tagName()));
                } else {
                    group.collect(child, new Style(false, false, false));
                }
            }
            if (pendingMarker != null || !group.isEmpty()) {
                paragraph(group, contentIndent, BASE_SIZE, align, 2f, pendingMarker, indent);
            }
        }

        private void paragraph(Inline inline, float indent, float size, Align align, float after, String marker)
                throws IOException {
            paragraph(inline, indent, size, align, after, marker, indent);
        }

        /** Lays out and paints one paragraph; the marker, when given, is painted on its first line at markerX. */
        private void paragraph(
                Inline inline, float indent, float size, Align align, float after, String marker, float markerX)
                throws IOException {
            if (inline.isEmpty() && marker == null) {
                return;
            }
            List<Line> lines = layoutLines(inline.tokens, right - left - indent, size);
            float lineHeight = size * LINE_FACTOR;
            boolean first = true;
            for (Line line : lines) {
                ensureSpace(lineHeight);
                if (first && marker != null) {
                    paintWords(
                            List.of(new Placed(marker, new Style(false, false, false), 0f)), left + markerX, y, size);
                }
                first = false;
                paintLine(line, left + indent, right - left - indent, y, size, align);
                y -= lineHeight;
            }
            if (lines.isEmpty() && marker != null) {
                ensureSpace(lineHeight);
                paintWords(List.of(new Placed(marker, new Style(false, false, false), 0f)), left + markerX, y, size);
                y -= lineHeight;
            }
            y -= after;
        }

        // ---- tables ----

        private void table(Element table, float indent) throws IOException {
            List<Element> rows = new ArrayList<>();
            collectRows(table, rows);
            if (rows.isEmpty()) {
                throw new PdfOperationException("<table> has no rows");
            }
            int columns = 0;
            for (Element row : rows) {
                int count = cells(row).size();
                if (count == 0) {
                    throw new PdfOperationException(
                            "<tr> has no <td> or <th> cells: a table row needs at least one cell");
                }
                columns = Math.max(columns, count);
            }
            float tableWidth = right - left - indent;
            float columnWidth = tableWidth / columns;
            float lineHeight = CELL_SIZE * LINE_FACTOR;
            y -= 2f;
            for (Element row : rows) {
                List<Element> cells = cells(row);
                List<List<Line>> laid = new ArrayList<>();
                int maxLines = 1;
                for (Element cell : cells) {
                    List<Line> lines = layoutLines(
                            inline(cell, cell.tagName().equals("th")).tokens,
                            columnWidth - 2 * CELL_PADDING,
                            CELL_SIZE);
                    laid.add(lines);
                    maxLines = Math.max(maxLines, lines.size());
                }
                float rowHeight = maxLines * lineHeight + 2 * CELL_PADDING;
                if (rowHeight > top - bottom) {
                    throw new PdfOperationException(
                            "A table row is taller than a page (%d lines); shorten the cell text".formatted(maxLines));
                }
                ensureSpace(rowHeight);
                stream.setLineWidth(0.5f);
                for (int c = 0; c < columns; c++) {
                    float x = left + indent + c * columnWidth;
                    stream.addRect(x, y - rowHeight, columnWidth, rowHeight);
                    stream.stroke();
                    if (c < cells.size()) {
                        Align align = Align.of(cells.get(c), Align.LEFT);
                        float lineY = y - CELL_PADDING;
                        for (Line line : laid.get(c)) {
                            paintLine(line, x + CELL_PADDING, columnWidth - 2 * CELL_PADDING, lineY, CELL_SIZE, align);
                            lineY -= lineHeight;
                        }
                    }
                }
                y -= rowHeight;
            }
            y -= 8f;
        }

        private static void collectRows(Element parent, List<Element> rows) {
            for (Node child : parent.childNodes()) {
                if (child instanceof TextNode text) {
                    if (!text.isBlank()) {
                        throw new PdfOperationException("Text directly inside <%s> is not allowed; put it in a <td>"
                                .formatted(parent.tagName()));
                    }
                    continue;
                }
                if (!(child instanceof Element element)) {
                    continue;
                }
                switch (element.tagName()) {
                    case "tr" -> rows.add(element);
                    case "thead", "tbody", "tfoot" -> {
                        if (!parent.tagName().equals("table")) {
                            throw new PdfOperationException(
                                    "<%s> is only allowed directly inside <table>".formatted(element.tagName()));
                        }
                        collectRows(element, rows);
                    }
                    default ->
                        throw new PdfOperationException(
                                "<%s> may only contain <thead>, <tbody>, <tfoot> and <tr>, found <%s>"
                                        .formatted(parent.tagName(), element.tagName()));
                }
            }
        }

        private static List<Element> cells(Element row) {
            List<Element> cells = new ArrayList<>();
            for (Node child : row.childNodes()) {
                if (child instanceof TextNode text && text.isBlank()) {
                    continue;
                }
                if (child instanceof Element element
                        && (element.tagName().equals("td") || element.tagName().equals("th"))) {
                    cells.add(element);
                } else {
                    throw new PdfOperationException("<tr> may only contain <td> and <th> elements");
                }
            }
            return cells;
        }

        // ---- line layout and painting ----

        private List<Line> layoutLines(List<Token> tokens, float maxWidth, float size) {
            List<Token> current = null;
            List<Line> lines = new ArrayList<>();
            LineBuilder builder = new LineBuilder(maxWidth, size, lines);
            for (Token token : tokens) {
                if (token.lineBreak()) {
                    flushWord(current, builder);
                    current = null;
                    builder.breakLine();
                    continue;
                }
                if (current != null && token.spaceBefore()) {
                    flushWord(current, builder);
                    current = null;
                }
                if (current == null) {
                    current = new ArrayList<>();
                }
                current.add(token);
            }
            flushWord(current, builder);
            builder.finish();
            return lines;
        }

        private void flushWord(List<Token> word, LineBuilder builder) {
            if (word != null && !word.isEmpty()) {
                builder.word(word, word.get(0).spaceBefore());
            }
        }

        private final class LineBuilder {
            private final float maxWidth;
            private final float size;
            private final List<Line> lines;
            private List<Placed> placed = new ArrayList<>();
            private float x;
            private Style lastStyle;
            private boolean hasContent;

            LineBuilder(float maxWidth, float size, List<Line> lines) {
                this.maxWidth = maxWidth;
                this.size = size;
                this.lines = lines;
            }

            void word(List<Token> word, boolean spaceBefore) {
                float wordWidth = 0;
                for (Token token : word) {
                    wordWidth += width(fonts, token.style(), token.text(), size);
                }
                float space = hasContent && spaceBefore ? width(fonts, lastStyle, " ", size) : 0f;
                if (hasContent && x + space + wordWidth > maxWidth) {
                    newLine();
                    space = 0f;
                }
                if (wordWidth <= maxWidth - x - space) {
                    x += space;
                    for (Token token : word) {
                        place(token.text(), token.style());
                    }
                    return;
                }
                // wider than a whole line: break it between characters
                x += space;
                for (Token token : word) {
                    String text = token.text();
                    int position = 0;
                    while (position < text.length()) {
                        int n = fit(text, position, token.style(), maxWidth - x);
                        if (n == 0) {
                            newLine();
                            n = Math.max(
                                    fit(text, position, token.style(), maxWidth),
                                    Character.charCount(text.codePointAt(position)));
                        }
                        place(text.substring(position, position + n), token.style());
                        position += n;
                        if (position < text.length()) {
                            newLine();
                        }
                    }
                }
            }

            /**
             * The number of chars of {@code text} from {@code from} that fit into {@code available}: the widths of
             * the code points are summed once, so the cost is the length of the fitted piece, not of the rest.
             */
            private int fit(String text, int from, Style style, float available) {
                int end = from;
                float used = 0f;
                while (end < text.length()) {
                    int next = end + Character.charCount(text.codePointAt(end));
                    float advance = width(fonts, style, text.substring(end, next), size);
                    if (used + advance > available) {
                        break;
                    }
                    used += advance;
                    end = next;
                }
                return end - from;
            }

            private void place(String text, Style style) {
                placed.add(new Placed(text, style, x));
                x += width(fonts, style, text, size);
                lastStyle = style;
                hasContent = true;
            }

            void breakLine() {
                newLine();
            }

            private void newLine() {
                lines.add(new Line(placed, x));
                placed = new ArrayList<>();
                x = 0f;
                hasContent = false;
            }

            void finish() {
                if (hasContent) {
                    newLine();
                }
            }
        }

        private void paintLine(Line line, float x, float available, float lineTop, float size, Align align)
                throws IOException {
            float offset = switch (align) {
                case LEFT -> 0f;
                case CENTER -> (available - line.width()) / 2f;
                case RIGHT -> available - line.width();
            };
            paintWords(line.words(), x + offset, lineTop, size);
        }

        private void paintWords(List<Placed> words, float x, float lineTop, float size) throws IOException {
            for (Placed word : words) {
                PDFont font = fonts.of(word.style());
                stream.beginText();
                stream.setFont(font, size);
                stream.newLineAtOffset(x + word.x(), lineTop - size);
                stream.showText(word.text());
                stream.endText();
            }
        }
    }
}

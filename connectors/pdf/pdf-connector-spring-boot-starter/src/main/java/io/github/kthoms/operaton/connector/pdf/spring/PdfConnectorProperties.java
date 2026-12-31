/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.spring;

import io.github.kthoms.operaton.connector.pdf.PdfConnectorPlugin;
import io.github.kthoms.operaton.connector.pdf.document.PageSize;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties under {@code operaton.extensions.connector.pdf}. */
@ConfigurationProperties("operaton.extensions.connector.pdf")
public class PdfConnectorProperties {

    /** Whether the PDF connector is configured. */
    private boolean enabled = true;

    /** Named templates: name to {@code classpath:<resource>} or a file path; compiled at startup. */
    private Map<String, String> templates = new LinkedHashMap<>();

    /** Default page size of generated documents. */
    private PageSize pageSize = PageSize.A4;

    /** Default page margin in millimetres, 10 to 60. */
    private double margin = 20;

    /** Whether generated documents get a page number footer by default. */
    private boolean pageNumbers = false;

    /** The largest PDF accepted as input. */
    private DataSize maxDocumentSize = DataSize.ofMegabytes(50);

    /** The largest number of pages of a generated or merged document and of the page range of an extraction. */
    private int maxPages = 500;

    /** The largest number of documents of one merge. */
    private int maxMergeDocuments = PdfService.Settings.DEFAULT_MAX_MERGE_DOCUMENTS;

    /** The largest total size of the documents of one merge. */
    private DataSize maxMergeSize = DataSize.ofBytes(PdfService.Settings.DEFAULT_MAX_MERGE_BYTES);

    /** The largest number of characters one text extraction may return. */
    private int maxTextLength = PdfService.Settings.DEFAULT_MAX_TEXT_LENGTH;

    /** The largest number of characters of an inline template and of the HTML a template renders. */
    private int maxHtmlLength = PdfService.Settings.DEFAULT_MAX_HTML_LENGTH;

    /**
     * The longest an extraction or a merge may take, waiting for a free parse slot included; a longer one fails the
     * call and cancels the parse.
     */
    private Duration parseTimeout = Duration.ofMillis(PdfService.Settings.DEFAULT_PARSE_TIMEOUT_MILLIS);

    /** The largest number of extractions and merges that run at the same time, 1 to 1000. */
    private int maxConcurrentParses = PdfService.Settings.DEFAULT_MAX_CONCURRENT_PARSES;

    /**
     * The longest text the delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value.
     * 2000 is the width of the text column on Oracle, 4000 on the other databases, where it may be raised.
     */
    private int stringVariableLimit = PdfConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Fonts fonts = new Fonts();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, String> getTemplates() {
        return templates;
    }

    public void setTemplates(Map<String, String> templates) {
        this.templates = templates;
    }

    public PageSize getPageSize() {
        return pageSize;
    }

    public void setPageSize(PageSize pageSize) {
        this.pageSize = pageSize;
    }

    public double getMargin() {
        return margin;
    }

    public void setMargin(double margin) {
        this.margin = margin;
    }

    public boolean isPageNumbers() {
        return pageNumbers;
    }

    public void setPageNumbers(boolean pageNumbers) {
        this.pageNumbers = pageNumbers;
    }

    public DataSize getMaxDocumentSize() {
        return maxDocumentSize;
    }

    public void setMaxDocumentSize(DataSize maxDocumentSize) {
        this.maxDocumentSize = maxDocumentSize;
    }

    public int getMaxPages() {
        return maxPages;
    }

    public void setMaxPages(int maxPages) {
        this.maxPages = maxPages;
    }

    public int getMaxMergeDocuments() {
        return maxMergeDocuments;
    }

    public void setMaxMergeDocuments(int maxMergeDocuments) {
        this.maxMergeDocuments = maxMergeDocuments;
    }

    public DataSize getMaxMergeSize() {
        return maxMergeSize;
    }

    public void setMaxMergeSize(DataSize maxMergeSize) {
        this.maxMergeSize = maxMergeSize;
    }

    public int getMaxTextLength() {
        return maxTextLength;
    }

    public void setMaxTextLength(int maxTextLength) {
        this.maxTextLength = maxTextLength;
    }

    public Duration getParseTimeout() {
        return parseTimeout;
    }

    public void setParseTimeout(Duration parseTimeout) {
        this.parseTimeout = parseTimeout;
    }

    public int getMaxConcurrentParses() {
        return maxConcurrentParses;
    }

    public void setMaxConcurrentParses(int maxConcurrentParses) {
        this.maxConcurrentParses = maxConcurrentParses;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public int getMaxHtmlLength() {
        return maxHtmlLength;
    }

    public void setMaxHtmlLength(int maxHtmlLength) {
        this.maxHtmlLength = maxHtmlLength;
    }

    public Fonts getFonts() {
        return fonts;
    }

    /** Font files (TrueType or OpenType). Without {@code regular} the built-in fonts are used. */
    public static class Fonts {
        private String regular;
        private String bold;
        private String italic;
        private String boldItalic;
        private String mono;

        public String getRegular() {
            return regular;
        }

        public void setRegular(String regular) {
            this.regular = regular;
        }

        public String getBold() {
            return bold;
        }

        public void setBold(String bold) {
            this.bold = bold;
        }

        public String getItalic() {
            return italic;
        }

        public void setItalic(String italic) {
            this.italic = italic;
        }

        public String getBoldItalic() {
            return boldItalic;
        }

        public void setBoldItalic(String boldItalic) {
            this.boldItalic = boldItalic;
        }

        public String getMono() {
            return mono;
        }

        public void setMono(String mono) {
            this.mono = mono;
        }
    }
}

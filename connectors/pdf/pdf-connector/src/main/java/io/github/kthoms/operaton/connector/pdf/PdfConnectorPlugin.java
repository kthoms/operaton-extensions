/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf;

import io.github.kthoms.operaton.connector.pdf.connector.PdfConnector;
import io.github.kthoms.operaton.connector.pdf.connector.PdfDelegate;
import io.github.kthoms.operaton.connector.pdf.document.FontConfig;
import io.github.kthoms.operaton.connector.pdf.document.PageSize;
import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.pdf.internal.LongText;
import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the PDF integration of one engine: the named templates, the fonts, the
 * defaults, the {@code pdf} connector and the {@link PdfDelegate}.
 *
 * <pre>{@code
 * PdfConnectorPlugin pdf = new PdfConnectorPlugin();
 * pdf.setTemplates(Map.of("invoice", "classpath:templates/invoice.html"));
 * pdf.setPageSize(PageSize.LETTER);
 * configuration.getProcessEnginePlugins().add(pdf);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${pdf}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide registry,
 * so the {@code pdf} connector uses the service of the <em>last</em> plugin that was started in the JVM; use one
 * plugin per JVM. Properties are plain setters for XML configuration. The configuration is validated when the service
 * is first requested, which {@code preInit} does: a missing template or font file, an invalid template or an invalid
 * limit stops the engine from starting. The configuration is frozen from then on: a setter called after the service
 * was created throws an {@link IllegalStateException}. The service owns parse threads: {@link #close()} stops them
 * (the Spring Boot starter calls it when the context closes; a plain engine may call it after the engine is closed,
 * and the threads are daemon threads that end 30 seconds after their last parse in any case). Thread-safe after
 * configuration.
 */
public class PdfConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "pdf";

    /** Default {@code stringVariableLimit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(PdfConnectorPlugin.class);

    private Map<String, String> templates = Map.of();
    private PageSize pageSize = PageSize.A4;
    private double marginMillimetres = 20;
    private boolean pageNumbers;
    private long maxDocumentBytes = PdfService.Settings.defaults().maxDocumentBytes();
    private int maxPages = PdfService.Settings.defaults().maxPages();
    private int maxMergeDocuments = PdfService.Settings.DEFAULT_MAX_MERGE_DOCUMENTS;
    private long maxMergeBytes = PdfService.Settings.DEFAULT_MAX_MERGE_BYTES;
    private int maxTextLength = PdfService.Settings.DEFAULT_MAX_TEXT_LENGTH;
    private int maxHtmlLength = PdfService.Settings.DEFAULT_MAX_HTML_LENGTH;
    private long parseTimeoutMillis = PdfService.Settings.DEFAULT_PARSE_TIMEOUT_MILLIS;
    private int maxConcurrentParses = PdfService.Settings.DEFAULT_MAX_CONCURRENT_PARSES;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private String fontRegular;
    private String fontBold;
    private String fontItalic;
    private String fontBoldItalic;
    private String fontMono;
    private boolean registerDelegateBean = true;

    private PdfService service;
    private PdfDelegate delegate;
    private boolean wired;

    /** Named templates: name to {@code classpath:<resource>} or a file path; compiled at startup. */
    public synchronized void setTemplates(Map<String, String> templates) {
        checkNotFrozen();
        this.templates = new LinkedHashMap<>(templates);
    }

    /** The default page size of generated documents; default A4. */
    public synchronized void setPageSize(PageSize pageSize) {
        checkNotFrozen();
        this.pageSize = pageSize;
    }

    /** The default page margin in millimetres, 10 to 60; default 20. Validated when the service is created. */
    public synchronized void setMarginMillimetres(double marginMillimetres) {
        checkNotFrozen();
        this.marginMillimetres = marginMillimetres;
    }

    /** Whether generated documents get a page number footer by default; default false. */
    public synchronized void setPageNumbers(boolean pageNumbers) {
        checkNotFrozen();
        this.pageNumbers = pageNumbers;
    }

    /** The largest PDF accepted as input in bytes; default 50 MiB. */
    public synchronized void setMaxDocumentBytes(long maxDocumentBytes) {
        checkNotFrozen();
        this.maxDocumentBytes = maxDocumentBytes;
    }

    /**
     * The largest number of pages of a generated or merged document and of the page range of an extraction; default
     * 500.
     */
    public synchronized void setMaxPages(int maxPages) {
        checkNotFrozen();
        this.maxPages = maxPages;
    }

    /** The largest number of documents of one merge, at least 2; default 50. */
    public synchronized void setMaxMergeDocuments(int maxMergeDocuments) {
        checkNotFrozen();
        this.maxMergeDocuments = maxMergeDocuments;
    }

    /** The largest total size of the documents of one merge in bytes; default 100 MiB. */
    public synchronized void setMaxMergeBytes(long maxMergeBytes) {
        checkNotFrozen();
        this.maxMergeBytes = maxMergeBytes;
    }

    /** The largest number of characters one text extraction may return; default 10 million. */
    public synchronized void setMaxTextLength(int maxTextLength) {
        checkNotFrozen();
        this.maxTextLength = maxTextLength;
    }

    /** The largest number of characters of an inline template and of the HTML a template renders; default 5 million. */
    public synchronized void setMaxHtmlLength(int maxHtmlLength) {
        checkNotFrozen();
        this.maxHtmlLength = maxHtmlLength;
    }

    /**
     * The longest an extraction or a merge may take in milliseconds, waiting for a free parse slot included; default
     * 30000. Validated when the service is created: below 1 stops the engine at startup.
     */
    public synchronized void setParseTimeoutMillis(long parseTimeoutMillis) {
        checkNotFrozen();
        this.parseTimeoutMillis = parseTimeoutMillis;
    }

    /**
     * The largest number of extractions and merges that run at the same time in this engine; default 4. Validated
     * when the service is created: below 1 stops the engine at startup.
     */
    public synchronized void setMaxConcurrentParses(int maxConcurrentParses) {
        checkNotFrozen();
        this.maxConcurrentParses = maxConcurrentParses;
    }

    /**
     * The longest text the {@code pdf} delegate stores as a string variable ({@code pdfText}), 1 to 4000; longer
     * text is stored as a JSON object value (needs Spin JSON). Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000 stops the
     * engine at startup.
     */
    public synchronized void setStringVariableLimit(int stringVariableLimit) {
        checkNotFrozen();
        this.stringVariableLimit = stringVariableLimit;
    }

    public synchronized int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /** TrueType/OpenType file of the regular font; without it the built-in fonts (WinAnsi characters) are used. */
    public synchronized void setFontRegular(String fontRegular) {
        checkNotFrozen();
        this.fontRegular = fontRegular;
    }

    /** Bold font file; needs {@code fontRegular}; defaults to the regular font. */
    public synchronized void setFontBold(String fontBold) {
        checkNotFrozen();
        this.fontBold = fontBold;
    }

    /** Italic font file; needs {@code fontRegular}; defaults to the regular font. */
    public synchronized void setFontItalic(String fontItalic) {
        checkNotFrozen();
        this.fontItalic = fontItalic;
    }

    /** Bold italic font file; needs {@code fontRegular}; defaults to the regular font. */
    public synchronized void setFontBoldItalic(String fontBoldItalic) {
        checkNotFrozen();
        this.fontBoldItalic = fontBoldItalic;
    }

    /** Font file for {@code code}; needs {@code fontRegular}; defaults to the regular font. */
    public synchronized void setFontMono(String fontMono) {
        checkNotFrozen();
        this.fontMono = fontMono;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring).
     */
    public synchronized void setRegisterDelegateBean(boolean registerDelegateBean) {
        checkNotFrozen();
        this.registerDelegateBean = registerDelegateBean;
    }

    /**
     * The configured service; created and validated on first use.
     *
     * @throws IllegalArgumentException when a template or font file cannot be loaded or a limit or the margin is
     *     invalid (the plugin stays unfrozen, so the configuration can be corrected)
     * @throws PdfOperationException when the {@code stringVariableLimit} is outside 1 to 4000
     */
    public synchronized PdfService getService() {
        if (service == null) {
            LongText.checkLimit(stringVariableLimit);
            FontConfig fonts = new FontConfig(
                    path(fontRegular), path(fontBold), path(fontItalic), path(fontBoldItalic), path(fontMono));
            PdfService.Settings settings = new PdfService.Settings(
                    pageSize,
                    marginMillimetres,
                    pageNumbers,
                    fonts,
                    maxDocumentBytes,
                    maxPages,
                    maxMergeDocuments,
                    maxMergeBytes,
                    maxTextLength,
                    maxHtmlLength,
                    parseTimeoutMillis,
                    maxConcurrentParses);
            service = new PdfService(settings, TemplateRegistry.load(templates));
        }
        return service;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link PdfDelegate}. */
    public synchronized PdfDelegate getDelegate() {
        if (delegate == null) {
            delegate = new PdfDelegate(getService(), stringVariableLimit);
        }
        return delegate;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getService();
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare a bean '{}' of type {} there",
                        DELEGATE_BEAN,
                        PdfDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(DELEGATE_BEAN, getDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        // after every preInit: the connect plugin (re)loads the connectors in its preInit
        if (ConnectorWiring.available()) {
            ConnectorWiring.wire(getService());
            synchronized (this) {
                wired = true;
            }
        } else {
            LOG.info("Operaton Connect is not on the class path: the {} connector is not available", PdfConnector.ID);
        }
    }

    /** Stops the parse threads of the service; idempotent. */
    @Override
    public synchronized void close() {
        if (service != null) {
            if (wired) {
                ConnectorWiring.unwire(service);
                wired = false;
            }
            service.close();
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The PDF connector configuration is frozen after the engine started: configure the plugin before"
                            + " getService(), getDelegate() or the engine start");
        }
    }

    private static Path path(String file) {
        return file == null ? null : Path.of(file);
    }
}

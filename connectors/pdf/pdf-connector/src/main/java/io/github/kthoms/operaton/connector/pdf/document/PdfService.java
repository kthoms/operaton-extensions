/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import io.github.kthoms.operaton.connector.pdf.template.TemplateEngine;
import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The PDF operations: generate a document from a template, extract its text, merge documents. Every call works on its
 * own in-memory documents. Extracting and merging parse untrusted PDFs: each runs on a pooled daemon thread under a
 * deadline (the parse timeout, the wait for a free slot included) and a bounded number of concurrent parses, and the
 * parse checks for cancellation between pages and while it collects text. Thread-safe; {@link #close()} stops the
 * parse threads and is idempotent.
 */
public final class PdfService implements AutoCloseable {

    /**
     * The service's configuration.
     *
     * @param pageSize the default page size of generated documents
     * @param marginMillimetres the default page margin, 10 to 60
     * @param pageNumbers whether generated documents get a page number footer by default
     * @param fonts the fonts of generated documents
     * @param maxDocumentBytes the largest PDF accepted as input
     * @param maxPages the largest number of pages of a generated or merged document, and of the page range of an
     *     extraction
     * @param maxMergeDocuments the largest number of documents of one merge, at least 2
     * @param maxMergeBytes the largest total size in bytes of the documents of one merge
     * @param maxTextLength the largest number of characters of one extraction
     * @param maxHtmlLength the largest number of characters of a template and of the HTML it renders
     * @param parseTimeoutMillis the longest an extraction or a merge may take, waiting for a free parse slot included,
     *     at least 1
     * @param maxConcurrentParses the largest number of extractions and merges that run at the same time, 1 to 1000
     */
    public record Settings(
            PageSize pageSize,
            double marginMillimetres,
            boolean pageNumbers,
            FontConfig fonts,
            long maxDocumentBytes,
            int maxPages,
            int maxMergeDocuments,
            long maxMergeBytes,
            int maxTextLength,
            int maxHtmlLength,
            long parseTimeoutMillis,
            int maxConcurrentParses) {

        /** Default of {@code parseTimeoutMillis}: 30 seconds. */
        public static final long DEFAULT_PARSE_TIMEOUT_MILLIS = 30_000;

        /** Largest accepted {@code maxConcurrentParses}; close() releases extra permits to wake waiters. */
        public static final int MAX_CONCURRENT_PARSES_LIMIT = 1000;

        /** Default of {@code maxConcurrentParses}. */
        public static final int DEFAULT_MAX_CONCURRENT_PARSES = 4;

        /** Default of {@code maxMergeDocuments}. */
        public static final int DEFAULT_MAX_MERGE_DOCUMENTS = 50;

        /** Default of {@code maxMergeBytes}: 100 MiB. */
        public static final long DEFAULT_MAX_MERGE_BYTES = 100L * 1024 * 1024;

        /** Default of {@code maxTextLength}: 10 million characters. */
        public static final int DEFAULT_MAX_TEXT_LENGTH = 10_000_000;

        /** Default of {@code maxHtmlLength}: 5 million characters. */
        public static final int DEFAULT_MAX_HTML_LENGTH = 5_000_000;

        public Settings {
            Objects.requireNonNull(pageSize, "pageSize");
            Objects.requireNonNull(fonts, "fonts");
            // written so that NaN fails: every comparison with NaN is false
            if (!(marginMillimetres >= 10 && marginMillimetres <= 60)) {
                throw new IllegalArgumentException(
                        "The page margin must be between 10 and 60 millimetres, got " + marginMillimetres);
            }
            if (maxDocumentBytes < 1) {
                throw new IllegalArgumentException("maxDocumentBytes must be positive, got " + maxDocumentBytes);
            }
            if (maxPages < 1) {
                throw new IllegalArgumentException("maxPages must be positive, got " + maxPages);
            }
            if (maxMergeDocuments < 2) {
                throw new IllegalArgumentException("maxMergeDocuments must be at least 2, got " + maxMergeDocuments);
            }
            if (maxMergeBytes < 1) {
                throw new IllegalArgumentException("maxMergeBytes must be positive, got " + maxMergeBytes);
            }
            if (maxTextLength < 1) {
                throw new IllegalArgumentException("maxTextLength must be positive, got " + maxTextLength);
            }
            if (maxHtmlLength < 1) {
                throw new IllegalArgumentException("maxHtmlLength must be positive, got " + maxHtmlLength);
            }
            if (parseTimeoutMillis < 1) {
                throw new IllegalArgumentException("parseTimeoutMillis must be positive, got " + parseTimeoutMillis);
            }
            if (maxConcurrentParses < 1 || maxConcurrentParses > MAX_CONCURRENT_PARSES_LIMIT) {
                throw new IllegalArgumentException("maxConcurrentParses must be between 1 and "
                        + MAX_CONCURRENT_PARSES_LIMIT + ", got " + maxConcurrentParses);
            }
        }

        /** Settings with the documented defaults of the parse timeout and the concurrent parses. */
        public Settings(
                PageSize pageSize,
                double marginMillimetres,
                boolean pageNumbers,
                FontConfig fonts,
                long maxDocumentBytes,
                int maxPages,
                int maxMergeDocuments,
                long maxMergeBytes,
                int maxTextLength,
                int maxHtmlLength) {
            this(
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
                    DEFAULT_PARSE_TIMEOUT_MILLIS,
                    DEFAULT_MAX_CONCURRENT_PARSES);
        }

        /** Settings with the documented defaults of the merge, text and HTML limits. */
        public Settings(
                PageSize pageSize,
                double marginMillimetres,
                boolean pageNumbers,
                FontConfig fonts,
                long maxDocumentBytes,
                int maxPages) {
            this(
                    pageSize,
                    marginMillimetres,
                    pageNumbers,
                    fonts,
                    maxDocumentBytes,
                    maxPages,
                    DEFAULT_MAX_MERGE_DOCUMENTS,
                    DEFAULT_MAX_MERGE_BYTES,
                    DEFAULT_MAX_TEXT_LENGTH,
                    DEFAULT_MAX_HTML_LENGTH);
        }

        /**
         * A4, 20 mm margin, no page numbers, built-in fonts, 50 MiB input limit, 500 pages, 50 documents and 100 MiB
         * per merge, 10 million characters of text, 5 million characters of HTML, a parse timeout of 30 seconds and 4
         * concurrent parses.
         */
        public static Settings defaults() {
            return new Settings(PageSize.A4, 20, false, FontConfig.builtIn(), 50L * 1024 * 1024, 500);
        }
    }

    /** A generated or merged document. */
    public record Document(byte[] bytes, int pages) {}

    /** Extracted text. */
    public record ExtractedText(String text, int pages) {}

    private static final String CLOSED = "The PDF service is closed";
    private static final int CLOSE_PERMITS = 1_000_000;

    private static final Logger LOG = LoggerFactory.getLogger(PdfService.class);

    private final Settings settings;
    private final TemplateRegistry templates;
    private final HtmlPdfRenderer renderer = new HtmlPdfRenderer();
    private final Semaphore permits;
    private final ExecutorService executor;
    private final Runnable parseProbe;
    private volatile boolean closed;

    public PdfService(Settings settings, TemplateRegistry templates) {
        this(settings, templates, parseThreads(), () -> {});
    }

    /**
     * A service with the given executor of the parse threads, and a probe that every parse runs first on its parse
     * thread; for tests.
     */
    PdfService(Settings settings, TemplateRegistry templates, ExecutorService executor, Runnable parseProbe) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.templates = Objects.requireNonNull(templates, "templates");
        this.permits = new Semaphore(settings.maxConcurrentParses());
        this.executor = Objects.requireNonNull(executor, "executor");
        this.parseProbe = Objects.requireNonNull(parseProbe, "parseProbe");
    }

    /** Pooled daemon threads without a core: the semaphore bounds the parses that run (a thread may briefly outlive its permit), an idle thread ends after 30 seconds. */
    private static ExecutorService parseThreads() {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(0, Integer.MAX_VALUE, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread thread = new Thread(r, "pdf-parse-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The parse slots that are free right now; for tests. */
    int availableParseSlots() {
        return permits.availablePermits();
    }

    /** The callers that wait for a parse slot right now; for tests. */
    int queuedForASlot() {
        return permits.getQueueLength();
    }

    /** Stops the parse threads; idempotent. Every later operation (generate, extract, merge) fails with "The PDF service is closed". */
    @Override
    public void close() {
        synchronized (permits) {
            if (!closed) {
                closed = true;
                // wakes the callers that wait for a slot: they see the flag and fail as closed, not after a timeout
                permits.release(CLOSE_PERMITS);
            }
        }
        executor.shutdownNow();
    }

    /** A service with {@link Settings#defaults()} and no named templates. */
    public static PdfService withDefaults() {
        return new PdfService(Settings.defaults(), TemplateRegistry.empty());
    }

    public Settings settings() {
        return settings;
    }

    public TemplateRegistry templates() {
        return templates;
    }

    /**
     * Renders a template with data and lays the result out as a PDF.
     *
     * @param template the template text; exactly one of {@code template} and {@code templateName} is required
     * @param templateName the name of a configured template
     * @param data the template data: maps, lists and scalars
     * @param title the PDF title, or {@code null} for the HTML {@code title}
     * @param pageSize the page size, or {@code null} for the configured default
     * @param marginMillimetres the margin, or {@code null} for the configured default
     * @param pageNumbers the footer switch, or {@code null} for the configured default
     * @throws PdfOperationException for invalid input, a template that fails, or a template or rendered HTML longer
     *     than {@code maxHtmlLength}
     */
    public Document generate(
            String template,
            String templateName,
            Map<String, ?> data,
            String title,
            PageSize pageSize,
            Double marginMillimetres,
            Boolean pageNumbers) {
        if (closed) {
            throw new PdfOperationException(CLOSED);
        }
        if ((template == null) == (templateName == null)) {
            throw new PdfOperationException("Exactly one of 'template' and 'templateName' is required");
        }
        if (template != null && template.length() > settings.maxHtmlLength()) {
            throw new PdfOperationException(
                    "The template is %d characters long, more than the limit of %d (maxHtmlLength)"
                            .formatted(template.length(), settings.maxHtmlLength()));
        }
        TemplateEngine.CompiledTemplate compiled =
                template != null ? TemplateEngine.compile(template) : templates.get(templateName);
        String html = compiled.render(data == null ? Map.of() : data, settings.maxHtmlLength());
        HtmlPdfRenderer.Options options = new HtmlPdfRenderer.Options(
                pageSize != null ? pageSize : settings.pageSize(),
                marginMillimetres != null ? marginMillimetres : settings.marginMillimetres(),
                pageNumbers != null ? pageNumbers : settings.pageNumbers(),
                settings.fonts(),
                settings.maxPages());
        HtmlPdfRenderer.Rendered rendered = renderer.render(html, title, options);
        return new Document(rendered.bytes(), rendered.pages());
    }

    /**
     * Extracts the text of a PDF.
     *
     * @param password the password of an encrypted document, or {@code null}
     * @param startPage the first page (1-based), or {@code null} for the first
     * @param endPage the last page, or {@code null} for the last
     * @param sortByPosition whether text is ordered by its position on the page instead of the content stream order
     * @throws PdfOperationException for an unreadable, encrypted or too large document, invalid page numbers, a page
     *     range of more than {@code maxPages} pages, more than {@code maxTextLength} characters of text, or an
     *     extraction that takes longer than the parse timeout
     */
    public ExtractedText extractText(
            byte[] pdf, String password, Integer startPage, Integer endPage, boolean sortByPosition) {
        checkSize(pdf, "document");
        return run("text extraction", "document", () -> extract(pdf, password, startPage, endPage, sortByPosition));
    }

    ExtractedText extract(byte[] pdf, String password, Integer startPage, Integer endPage, boolean sortByPosition) {
        try (PDDocument document = Loader.loadPDF(pdf, password == null ? "" : password)) {
            int pages = document.getNumberOfPages();
            int first = startPage == null ? 1 : startPage;
            int last = endPage == null ? pages : endPage;
            if (first < 1 || last < first || last > pages) {
                throw new PdfOperationException("Invalid page range for a document of %d pages".formatted(pages));
            }
            if (last - first + 1 > settings.maxPages()) {
                throw new PdfOperationException("The page range has %d pages, more than the limit of %d (maxPages)"
                        .formatted(last - first + 1, settings.maxPages()));
            }
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                public void processPage(PDPage page) throws IOException {
                    checkInterrupted();
                    super.processPage(page);
                }
            };
            stripper.setStartPage(first);
            stripper.setEndPage(last);
            stripper.setSortByPosition(sortByPosition);
            stripper.setLineSeparator("\n");
            BoundedTextWriter out = new BoundedTextWriter(settings.maxTextLength());
            stripper.writeText(document, out);
            return new ExtractedText(out.toString(), pages);
        } catch (PdfOperationException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw PdfOperationException.libraryFailure("The document cannot be read as a PDF", e);
        }
    }

    /**
     * Concatenates PDFs in order.
     *
     * @throws PdfOperationException for fewer than two or more than {@code maxMergeDocuments} documents, more than
     *     {@code maxMergeBytes} in total, an unreadable, encrypted or too large document, or more pages than
     *     {@code maxPages}, or a merge that takes longer than the parse timeout
     */
    public Document merge(List<byte[]> documents) {
        if (documents.size() < 2) {
            throw new PdfOperationException("Merging needs at least two documents, got %d".formatted(documents.size()));
        }
        checkMergeCount(documents.size());
        long totalBytes = 0;
        for (int i = 0; i < documents.size(); i++) {
            byte[] pdf = documents.get(i);
            checkSize(pdf, "documents[" + i + "]");
            totalBytes += pdf.length;
            checkMergeBytes(totalBytes);
        }
        List<byte[]> copy = List.copyOf(documents);
        return run("merge", "documents", () -> mergeAll(copy));
    }

    Document mergeAll(List<byte[]> documents) {
        int pages = 0;
        for (int i = 0; i < documents.size(); i++) {
            checkInterrupted();
            byte[] pdf = documents.get(i);
            try (PDDocument document = Loader.loadPDF(pdf)) {
                pages += document.getNumberOfPages();
            } catch (IOException | RuntimeException e) {
                throw PdfOperationException.libraryFailure("documents[%d] cannot be read as a PDF".formatted(i), e);
            }
        }
        if (pages > settings.maxPages()) {
            throw new PdfOperationException(
                    "The merged document would have %d pages, more than the limit of %d (maxPages)"
                            .formatted(pages, settings.maxPages()));
        }
        checkInterrupted();
        try {
            PDFMergerUtility merger = new PDFMergerUtility();
            for (byte[] pdf : documents) {
                merger.addSource(new RandomAccessReadBuffer(pdf));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            merger.setDestinationStream(out);
            merger.mergeDocuments(IOUtils.createMemoryOnlyStreamCache());
            return new Document(out.toByteArray(), pages);
        } catch (IOException | RuntimeException e) {
            throw PdfOperationException.libraryFailure("Merging the documents failed", e);
        }
    }

    // ---- bounded parsing

    /**
     * Runs a parse on a parse thread under the parse timeout and a parse slot. The permit is released exactly once:
     * by the task when it ends (a parse that ignores the cancellation keeps its slot until then), or here when the
     * call gives up before the task started, in which case the task never runs. Whoever wins the claim releases.
     */
    private <T> T run(String what, String subject, Supplier<T> work) {
        long timeout = settings.parseTimeoutMillis();
        // toNanos saturates; the remaining wait is budget - elapsed, so no sum can overflow
        long start = System.nanoTime();
        long budget = TimeUnit.MILLISECONDS.toNanos(timeout);
        try {
            if (!permits.tryAcquire(timeout, TimeUnit.MILLISECONDS)) {
                throw new PdfOperationException(
                        ("No parse slot became free within %d ms: %d parses are running (max-concurrent-parses)")
                                .formatted(timeout, settings.maxConcurrentParses()));
            }
            if (closed) {
                // close() released a flood of permits to wake the waiters: this one must not parse
                permits.release();
                throw new PdfOperationException(CLOSED);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PdfOperationException("Waiting for a parse slot was interrupted", e);
        }
        AtomicBoolean claimed = new AtomicBoolean();
        Future<T> future;
        try {
            future = executor.submit(() -> {
                if (!claimed.compareAndSet(false, true)) {
                    throw new CancellationException("The call gave up before the parse started");
                }
                try {
                    parseProbe.run();
                    return work.get();
                } finally {
                    permits.release();
                }
            });
        } catch (RejectedExecutionException e) {
            releaseUnlessStarted(claimed);
            throw new PdfOperationException(CLOSED, e);
        } catch (Throwable e) {
            // e.g. an OutOfMemoryError "unable to create native thread": the permit must not leak; fail unchanged
            releaseUnlessStarted(claimed);
            throw e;
        }
        try {
            return future.get(Math.max(1, budget - (System.nanoTime() - start)), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            giveUp(what, timeout, future, claimed);
            throw new PdfOperationException(
                    ("The %s of '%s' took longer than the parse timeout of %d ms, waiting for a slot included"
                                    + " (parse-timeout)")
                            .formatted(what, subject, timeout));
        } catch (InterruptedException e) {
            giveUp(what, timeout, future, claimed);
            Thread.currentThread().interrupt();
            throw new PdfOperationException("The %s was interrupted".formatted(what), e);
        } catch (ExecutionException e) {
            throw failed(what, subject, e.getCause());
        }
    }

    private void releaseUnlessStarted(AtomicBoolean claimed) {
        if (claimed.compareAndSet(false, true)) {
            permits.release();
        }
    }

    /** Cancels the task and, when it never started, gives its permit back. */
    void giveUp(String what, long timeout, Future<?> future, AtomicBoolean claimed) {
        boolean stillRunning = future.cancel(true);
        if (claimed.compareAndSet(false, true)) {
            permits.release();
        } else if (stillRunning && closed) {
            // after close() the permit count is inflated by the wake-up permits: do not print it
            LOG.warn(
                    "The {} gave up after {} ms but its parse had already started and keeps running: the service is"
                            + " closing",
                    what,
                    timeout);
        } else if (stillRunning) {
            LOG.warn(
                    "The {} gave up after {} ms but its parse had already started and keeps its slot until it ends:"
                            + " {} of {} parse slots are free (max-concurrent-parses)",
                    what,
                    timeout,
                    permits.availablePermits(),
                    settings.maxConcurrentParses());
        }
    }

    /**
     * The exception for a task that failed. A {@code StackOverflowError} or an {@code OutOfMemoryError} is what a
     * hostile document does to a parser: the parse thread has unwound, so it fails this call like any other limit.
     * Any other {@link Error} says the JVM or the installation is unsound and is rethrown as it is.
     */
    static RuntimeException failed(String what, String subject, Throwable cause) {
        if (cause instanceof PdfOperationException operation) {
            return operation;
        }
        if (cause instanceof StackOverflowError || cause instanceof OutOfMemoryError) {
            String reason = cause instanceof StackOverflowError ? "ran out of stack" : "ran out of heap";
            return new PdfOperationException(
                    ("The %s of '%s' %s (a hostile or oversized document): lower max-document-size or"
                                    + " max-concurrent-parses")
                            .formatted(what, subject, reason),
                    new PdfOperationException.LibraryFailure(cause));
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return PdfOperationException.libraryFailure("The " + what + " failed", cause);
    }

    /** Stops a parse whose thread was interrupted (the parse timeout elapsed). */
    void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new PdfOperationException(
                    closed
                            ? "The parse was cancelled because the PDF service was closed"
                            : "The parse was cancelled (parse-timeout elapsed, the call was interrupted or the"
                                    + " service was closed)");
        }
    }

    /**
     * Fails when a merge has more documents than {@code maxMergeDocuments}.
     *
     * @throws PdfOperationException over the limit
     */
    public void checkMergeCount(int count) {
        if (count > settings.maxMergeDocuments()) {
            throw new PdfOperationException("Merging %d documents is more than the limit of %d (maxMergeDocuments)"
                    .formatted(count, settings.maxMergeDocuments()));
        }
    }

    /**
     * Fails when the documents of a merge total more than {@code maxMergeBytes}.
     *
     * @throws PdfOperationException over the limit
     */
    public void checkMergeBytes(long totalBytes) {
        if (totalBytes > settings.maxMergeBytes()) {
            throw new PdfOperationException(
                    "The documents to merge total %d bytes, more than the limit of %d (maxMergeBytes)"
                            .formatted(totalBytes, settings.maxMergeBytes()));
        }
    }

    private void checkSize(byte[] pdf, String name) {
        if (pdf.length > settings.maxDocumentBytes()) {
            throw new PdfOperationException("'%s' is %d bytes, more than the limit of %d (maxDocumentBytes)"
                    .formatted(name, pdf.length, settings.maxDocumentBytes()));
        }
    }

    /** Collects extracted text and fails once it is longer than the limit instead of truncating it. */
    final class BoundedTextWriter extends Writer {
        private final StringBuilder text = new StringBuilder();
        private final int limit;

        BoundedTextWriter(int limit) {
            this.limit = limit;
        }

        @Override
        public void write(char[] buffer, int offset, int length) {
            checkInterrupted();
            if ((long) text.length() + length > limit) {
                throw new PdfOperationException(
                        "The extracted text is longer than the limit of %d characters (maxTextLength)"
                                .formatted(limit));
            }
            text.append(buffer, offset, length);
        }

        @Override
        public void flush() {
            // in memory
        }

        @Override
        public void close() {
            // in memory
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }
}

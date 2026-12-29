/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Line;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Party;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Payment;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;

/**
 * Reads, creates and validates electronic invoices. A document is a PDF (ZUGFeRD, Factur-X, XRechnung in a PDF/A-3) or
 * XML (CII or UBL); creation writes CII. Reading and validating parse untrusted documents, and so does embedding the
 * invoice in a caller's base PDF: each runs on a pooled daemon thread under a deadline (the parse timeout, the wait
 * for a free slot included) and a bounded number of concurrent parses, and the parse checks for cancellation between
 * the elements and objects it reads. Thread-safe; one instance serves every thread of an engine. {@link #close()}
 * stops the parse threads and is idempotent.
 */
public final class EInvoiceService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(EInvoiceService.class);

    /**
     * Called by every {@link #checkInterrupted()} before it checks; {@code null} in production. A test seam that lets
     * a test cancel the parse at one named check and see that the check was reached.
     */
    static volatile Runnable checkObserver;

    private static final String CLOSED = "The E-Invoice service is closed";

    private final AtomicBoolean closed = new AtomicBoolean();
    private final Settings settings;
    private final Semaphore permits;
    private final ExecutorService executor;
    private final Runnable parseProbe;

    public EInvoiceService(Settings settings) {
        this(settings, parseThreads(), () -> {});
    }

    /**
     * A service with the given executor of the parse threads, and a probe that every parse runs first on its parse
     * thread; for tests.
     */
    EInvoiceService(Settings settings, ExecutorService executor, Runnable parseProbe) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.permits = new Semaphore(settings.maxConcurrentParses());
        this.executor = Objects.requireNonNull(executor, "executor");
        this.parseProbe = Objects.requireNonNull(parseProbe, "parseProbe");
    }

    /** Pooled daemon threads without a core: the semaphore bounds how many parses run, an idle thread ends after 30 seconds. */
    private static ExecutorService parseThreads() {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(0, Integer.MAX_VALUE, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread thread = new Thread(r, "einvoice-parse-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The parse slots that are free right now; for tests. */
    int availableParseSlots() {
        return permits.availablePermits();
    }

    /** Stops the parse threads; idempotent. Later reads, validations and embeddings fail. */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        executor.shutdownNow();
        // wakes every caller that waits for a slot, so that it fails with "closed" now instead of after the timeout
        permits.release(1_000_000);
    }

    public static EInvoiceService withDefaults() {
        return new EInvoiceService(Settings.defaults());
    }

    public Settings settings() {
        return settings;
    }

    /**
     * An invoice read from a document.
     *
     * @param format {@code PDF} or {@code XML}
     * @param syntax the syntax of the XML
     * @param profile the profile of the specification identifier
     * @param invoice the invoice
     * @param xml the XML the invoice was read from (the embedded XML of a PDF)
     * @param pdfA3 for a PDF, whether it identifies itself as PDF/A-3; {@code false} for XML
     */
    public record Parsed(String format, Syntax syntax, Profile profile, EInvoice invoice, byte[] xml, boolean pdfA3) {}

    /**
     * Reads an invoice from a ZUGFeRD / Factur-X PDF, an XRechnung XML (CII or UBL) or another CII or UBL XML.
     *
     * @throws EInvoiceDataException when the document is neither, is hostile, over a limit, or holds no readable invoice
     * @throws EInvoiceOperationException when the parse takes longer than the parse timeout
     */
    public Parsed parse(byte[] document) {
        return run("read", () -> parseDocument(document));
    }

    private Parsed parseDocument(byte[] document) {
        byte[] xml;
        String format;
        boolean pdfA3 = false;
        if (document.length > settings.maxDocumentBytes()) {
            throw new EInvoiceDataException("The document is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        if (PdfSupport.isPdf(document)) {
            PdfSupport.Extracted extracted = PdfSupport.extractXml(document, settings);
            xml = extracted.xml();
            pdfA3 = extracted.pdfA3();
            format = "PDF";
        } else if (looksLikeXml(document)) {
            xml = document;
            format = "XML";
        } else {
            throw new EInvoiceDataException("The document is neither a PDF nor XML");
        }
        Document dom = SecureXml.parse(xml, settings);
        InvoiceReader.Result result = new InvoiceReader().read(dom);
        return new Parsed(
                format, result.syntax(), Profile.of(result.invoice().guidelineId()), result.invoice(), xml, pdfA3);
    }

    private static boolean looksLikeXml(byte[] bytes) {
        int i = 0;
        // a UTF-8 byte order mark and leading white space are allowed before the first tag
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < bytes.length && (bytes[i] == ' ' || bytes[i] == '\t' || bytes[i] == '\n' || bytes[i] == '\r')) {
            i++;
        }
        return i < bytes.length && bytes[i] == '<';
    }

    /**
     * The result of a validation.
     *
     * @param format {@code PDF} or {@code XML}
     * @param syntax the syntax of the XML; {@code null} when the document could not be read
     * @param profile the profile; {@link Profile#UNKNOWN} when the document could not be read
     * @param invoice the invoice; {@code null} when the document could not be read
     * @param findings the findings; a document that could not be read has one {@code SYNTAX-1} error
     */
    public record Validation(String format, Syntax syntax, Profile profile, EInvoice invoice, List<Finding> findings) {

        /** Whether no finding is an error. */
        public boolean valid() {
            return findings.stream().noneMatch(Finding::isError);
        }
    }

    /**
     * Validates a document against the rules of EN 16931 (see {@link InvoiceRules}). A document that cannot be read at
     * all (not an invoice, not well-formed, hostile, over a limit) is a result with one {@code SYNTAX-1} error, not an
     * exception: that it is no valid invoice is the answer. A parse that takes longer than the parse timeout is an
     * {@link EInvoiceOperationException}, not a finding: the document was not judged.
     */
    public Validation validate(byte[] document) {
        return run("validation", () -> validateDocument(document));
    }

    private Validation validateDocument(byte[] document) {
        Parsed parsed;
        try {
            parsed = parseDocument(document);
        } catch (EInvoiceDataException e) {
            String format = PdfSupport.isPdf(document) ? "PDF" : "XML";
            return new Validation(
                    format,
                    null,
                    Profile.UNKNOWN,
                    null,
                    List.of(new Finding(Finding.ERROR, "SYNTAX-1", "document", e.getMessage())));
        }
        List<Finding> findings = new ArrayList<>(InvoiceRules.check(parsed.invoice(), parsed.profile()));
        if ("PDF".equals(parsed.format()) && !parsed.pdfA3()) {
            findings.add(
                    new Finding(
                            Finding.WARNING,
                            "PDF-1",
                            "document",
                            "The PDF does not identify itself as PDF/A-3 in its XMP metadata, which ZUGFeRD and Factur-X require"));
        }
        return new Validation(parsed.format(), parsed.syntax(), parsed.profile(), parsed.invoice(), findings);
    }

    /**
     * An invoice written by this connector.
     *
     * @param xml the CII XML (for a PDF the XML that is embedded)
     * @param pdf the PDF/A-3 document; {@code null} for {@code createXml}
     * @param invoice the invoice read back from the written XML, with the computed totals and VAT breakdown
     * @param profile the profile written
     * @param findings the rule findings of the written invoice (warnings only when {@code validate} was demanded)
     */
    public record Created(byte[] xml, byte[] pdf, EInvoice invoice, Profile profile, List<Finding> findings) {}

    /**
     * Creates an XRechnung or ZUGFeRD / Factur-X CII XML from invoice data.
     *
     * @param input the invoice data: the {@code invoice} parameter of the operation, see {@link InvoiceMapper}
     * @param profile the profile to write: {@code BASIC}, {@code EN16931}, {@code EXTENDED} or {@code XRECHNUNG}
     * @param validate whether an invoice that breaks a rule is an {@link EInvoiceDataException} (the written invoice is
     *     read back and checked with {@link InvoiceRules})
     * @throws EInvoiceOperationException for input of the wrong shape (an unknown key, the wrong type)
     * @throws EInvoiceDataException for input that cannot make a valid invoice
     */
    public Created createXml(Object input, Profile profile, boolean validate) {
        checkOpen();
        checkCreatable(profile);
        EInvoice invoice = InvoiceMapper.fromMap(input, settings.maxLines());
        byte[] xml = CiiWriter.write(invoice, profile);
        if (xml.length > settings.maxDocumentBytes()) {
            throw new EInvoiceDataException("The invoice XML is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        Document dom = SecureXml.parse(xml, settings);
        EInvoice written = new InvoiceReader().read(dom).invoice();
        checkLossless(invoice, written, profile);
        List<Finding> findings = InvoiceRules.check(written, profile);
        if (validate && InvoiceRules.hasErrors(findings)) {
            throw new EInvoiceDataException(summary(findings));
        }
        return new Created(xml, null, written, profile, findings);
    }

    /**
     * Creates a ZUGFeRD / Factur-X PDF/A-3: the CII XML of {@link #createXml} embedded in a PDF.
     *
     * @param basePdf a PDF/A-1 or PDF/A-3 document to embed the XML in; {@code null} renders the invoice with the
     *     layout of the Mustang visualizer
     * @param language the language of the rendered invoice ({@code EN}, {@code DE}, {@code FR}); not used with a
     *     base PDF
     */
    public Created createPdf(Object input, byte[] basePdf, Profile profile, String language, boolean validate) {
        checkOpen();
        Created created = createXml(input, profile, validate);
        byte[] base = basePdf;
        if (base == null) {
            base = PdfSupport.render(created.xml(), language);
        }
        byte[] given = base;
        byte[] pdf = run("embedding", () -> PdfSupport.embed(given, created.xml(), profile, settings));
        return new Created(created.xml(), pdf, created.invoice(), profile, created.findings());
    }

    // ---- bounded parsing

    /**
     * Runs a parse on a parse thread under the parse timeout and a parse slot. The permit is released exactly once:
     * by the task when it ends (a parse that ignores the cancellation keeps its slot until then), or here when the
     * call gives up before the task started, in which case the task never runs. Whoever wins the claim releases.
     */
    private <T> T run(String what, Supplier<T> work) {
        long timeout = settings.parseTimeoutMillis();
        // saturating: toNanos caps at Long.MAX_VALUE, and the remaining time is budget minus elapsed, never nanoTime()
        // + timeout
        long start = System.nanoTime();
        long budget = TimeUnit.MILLISECONDS.toNanos(timeout);
        try {
            if (!permits.tryAcquire(timeout, TimeUnit.MILLISECONDS)) {
                throw new EInvoiceOperationException(
                        "No parse slot became free within %d ms: %d parses are running (max-concurrent-parses)"
                                .formatted(timeout, settings.maxConcurrentParses()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EInvoiceOperationException("Waiting for a parse slot was interrupted", e);
        }
        if (closed.get()) {
            // close() released a large number of permits so that a waiter wakes up and ends here
            permits.release();
            throw new EInvoiceOperationException(CLOSED);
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
            releaseUnlessClaimed(claimed);
            throw new EInvoiceOperationException(CLOSED, e);
        } catch (Throwable t) {
            // e.g. an OutOfMemoryError "unable to create native thread": the task never ran, so the slot comes back;
            // the failure itself goes up unchanged
            releaseUnlessClaimed(claimed);
            throw t;
        }
        try {
            return future.get(Math.max(1, budget - (System.nanoTime() - start)), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            giveUp(what, timeout, future, claimed);
            throw new EInvoiceOperationException(("The %s of the document took longer than the parse timeout of %d ms,"
                            + " waiting for a slot included (parse-timeout)")
                    .formatted(what, timeout));
        } catch (InterruptedException e) {
            giveUp(what, timeout, future, claimed);
            Thread.currentThread().interrupt();
            throw new EInvoiceOperationException("The %s was interrupted".formatted(what), e);
        } catch (ExecutionException e) {
            throw failed(what, e.getCause());
        }
    }

    private void checkOpen() {
        if (closed.get()) {
            throw new EInvoiceOperationException(CLOSED);
        }
    }

    /** Cancels the task and, when it never started, gives its permit back. */
    private void giveUp(String what, long timeout, Future<?> future, AtomicBoolean claimed) {
        // cancel returns false for a task that already ended: it is not "still running" then
        boolean stillRunning = future.cancel(true);
        if (!releaseUnlessClaimed(claimed) && stillRunning) {
            if (closed.get()) {
                LOG.warn(
                        "A {} that timed out or was interrupted keeps its parse slot until it ends (parse-timeout {}"
                                + " ms, the service is closing)",
                        what,
                        timeout);
            } else {
                LOG.warn(
                        "A {} that timed out or was interrupted keeps its parse slot until it ends (parse-timeout {}"
                                + " ms, {} of {} parse slots free)",
                        what,
                        timeout,
                        permits.availablePermits(),
                        settings.maxConcurrentParses());
            }
        }
    }

    /** Gives the permit back unless the task started and so releases it itself; whether this call released it. */
    private boolean releaseUnlessClaimed(AtomicBoolean claimed) {
        if (claimed.compareAndSet(false, true)) {
            permits.release();
            return true;
        }
        return false;
    }

    /**
     * The exception for a task that failed. A {@code StackOverflowError} or an {@code OutOfMemoryError} is what a
     * hostile document does to a parser: the parse thread has unwound, so it fails this call like any other limit.
     * Any other {@link Error} says the JVM or the installation is unsound and is rethrown as it is.
     */
    private static RuntimeException failed(String what, Throwable cause) {
        if (cause instanceof RuntimeException runtime) {
            return runtime;
        }
        if (cause instanceof StackOverflowError || cause instanceof OutOfMemoryError) {
            String reason = cause instanceof StackOverflowError ? "ran out of stack" : "ran out of heap";
            return new EInvoiceOperationException(
                    ("The %s of the document %s (a hostile or oversized document): lower max-document-size or"
                                    + " max-concurrent-parses")
                            .formatted(what, reason),
                    new EInvoiceOperationException.LibraryFailure(cause));
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new EInvoiceOperationException(
                "The %s failed (%s)".formatted(what, cause.getClass().getSimpleName()),
                new EInvoiceOperationException.LibraryFailure(cause));
    }

    /** Stops a parse whose thread was interrupted (the parse timeout elapsed). */
    static void checkInterrupted() {
        Runnable observer = checkObserver;
        if (observer != null) {
            observer.run();
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new EInvoiceOperationException(
                    "The parse was cancelled (parse-timeout elapsed, the call was interrupted or the service was closed)");
        }
    }

    private static void checkCreatable(Profile profile) {
        if (profile == Profile.MINIMUM || profile == Profile.BASIC_WL || profile == Profile.UNKNOWN) {
            throw new EInvoiceOperationException(
                    "The profile %s cannot be created: it carries no invoice lines; use BASIC, EN16931, EXTENDED or XRECHNUNG"
                            .formatted(profile));
        }
    }

    /** A message naming the rules (and where) that the errors among the findings break; never quotes values. */
    public static String summary(List<Finding> findings) {
        List<String> rules = findings.stream()
                .filter(Finding::isError)
                .map(f -> f.rule() + " (" + f.location() + ")")
                .distinct()
                .toList();
        String shown = String.join(", ", rules.size() > 10 ? rules.subList(0, 10) : rules);
        return "The invoice breaks %d rule%s of EN 16931 or XRechnung: %s%s"
                .formatted(rules.size(), rules.size() == 1 ? "" : "s", shown, rules.size() > 10 ? ", ..." : "");
    }

    /**
     * Refuses an invoice whose written form differs from the input: a value the library rounds (a price with more
     * decimals than it writes), drops, or formats differently under the JVM's default locale. Compares the fields
     * the connector takes as input.
     */
    private static void checkLossless(EInvoice in, EInvoice out, Profile profile) {
        same("number", in.number(), out.number());
        same("typeCode", in.typeCode(), out.typeCode());
        same("issueDate", in.issueDate(), out.issueDate());
        same("dueDate", in.dueDate(), out.dueDate());
        same("deliveryDate", in.deliveryDate(), out.deliveryDate());
        same("currency", in.currency(), out.currency());
        same("buyerReference", in.buyerReference(), out.buyerReference());
        same("note", in.note(), out.note());
        if (in.paymentTerms() != null) {
            // the writer derives payment terms text from the due date when none is given, so only a given text is
            // compared
            same("paymentTerms", in.paymentTerms(), out.paymentTerms());
        }
        payment(in.payment(), out.payment());
        same("lines", in.lines().size(), out.lines().size());
        for (int i = 0; i < in.lines().size(); i++) {
            Line a = in.lines().get(i);
            Line b = out.lines().get(i);
            String at = "lines[" + (i + 1) + "].";
            same(at + "id", a.id(), b.id());
            same(at + "name", a.name(), b.name());
            same(at + "description", a.description(), b.description());
            same(at + "quantity", a.quantity(), b.quantity());
            same(at + "unit", a.unitCode(), b.unitCode());
            same(at + "unitPrice", a.unitPrice(), b.unitPrice());
            same(at + "vatCategory", a.vatCategory(), b.vatCategory());
            same(at + "vatRate", a.vatRate(), b.vatRate());
        }
        party("seller", in.seller(), out.seller());
        party("buyer", in.buyer(), out.buyer());
        same("guidelineId", profile.guidelineId(), out.guidelineId());
    }

    private static void party(String role, Party a, Party b) {
        same(role + ".name", a.name(), b.name());
        same(role + ".street", a.street(), b.street());
        same(role + ".additionalStreet", a.additionalStreet(), b.additionalStreet());
        same(role + ".postalCode", a.postalCode(), b.postalCode());
        same(role + ".city", a.city(), b.city());
        same(role + ".country", a.country(), b.country());
        same(role + ".vatId", a.vatId(), b.vatId());
        same(role + ".taxNumber", a.taxNumber(), b.taxNumber());
        same(role + ".legalId", a.legalId(), b.legalId());
        same(role + ".endpointId", a.endpointId(), b.endpointId());
        same(role + ".endpointScheme", a.endpointScheme(), b.endpointScheme());
        same(role + ".contactName", a.contactName(), b.contactName());
        same(role + ".contactPhone", a.contactPhone(), b.contactPhone());
        same(role + ".contactEmail", a.contactEmail(), b.contactEmail());
    }

    private static void payment(Payment a, Payment b) {
        if (a == null) {
            return;
        }
        if (b == null) {
            same("payment", "given", null);
        }
        same("payment.meansCode", a.meansCode(), b.meansCode());
        same("payment.iban", a.iban(), b.iban());
        same("payment.bic", a.bic(), b.bic());
        same("payment.accountName", a.accountName(), b.accountName());
    }

    private static void same(String field, Object in, Object out) {
        boolean equal;
        if (in instanceof BigDecimal a && out instanceof BigDecimal b) {
            equal = a.compareTo(b) == 0;
        } else {
            equal = Objects.equals(in, out);
        }
        if (!equal && in != null && out == null) {
            throw new EInvoiceDataException(
                    "The chosen profile cannot hold '%s': it would be dropped from the written invoice; remove it from the input or choose a profile that holds it"
                            .formatted(field));
        }
        if (!equal) {
            throw new EInvoiceDataException(
                    "The invoice cannot be written without changing '%s' (a value with more decimals than the format holds, or a default locale that writes dates differently)"
                            .formatted(field));
        }
    }
}

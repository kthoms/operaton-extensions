/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.Callable;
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
import org.apache.tika.config.ServiceLoader;
import org.apache.tika.detect.CompositeEncodingDetector;
import org.apache.tika.detect.DefaultDetector;
import org.apache.tika.detect.DefaultEncodingDetector;
import org.apache.tika.detect.Detector;
import org.apache.tika.detect.EncodingDetector;
import org.apache.tika.exception.TikaException;
import org.apache.tika.extractor.EmbeddedDocumentExtractor;
import org.apache.tika.extractor.ParsingEmbeddedDocumentExtractor;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.langdetect.optimaize.OptimaizeLangDetector;
import org.apache.tika.language.detect.LanguageConfidence;
import org.apache.tika.language.detect.LanguageDetector;
import org.apache.tika.language.detect.LanguageResult;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.mime.MediaType;
import org.apache.tika.mime.MediaTypeRegistry;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.DefaultParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.Parser;
import org.apache.tika.parser.PasswordProvider;
import org.apache.tika.parser.html.HtmlEncodingDetector;
import org.apache.tika.renderer.CompositeRenderer;
import org.apache.tika.sax.BodyContentHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Detects media types and extracts text, metadata and the language of documents with Apache Tika, within the limits
 * of {@link Settings}. Every parse runs on a separate thread under a deadline (the parse timeout) and a bounded number
 * of concurrent parses; the Tika parsers are the ones on the class path, found through the service loader, and the
 * {@code tika.config} system property and the {@code TIKA_CONFIG} environment variable are not read. Thread-safe;
 * {@link #close()} stops the parse threads and is idempotent.
 */
public final class TikaService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(TikaService.class);

    /** The most zip entries, in all the zip based documents of one call (the document and what is embedded in it). */
    public static final int MAX_ZIP_ENTRIES = 10_000;

    /**
     * The deepest nesting of embedded documents: an attachment of the document is level 1, an attachment of that
     * attachment level 2, and so on (an attached e-mail adds one level, its own attachments the next). A deeper
     * document fails the call.
     */
    public static final int MAX_EMBEDDED_DEPTH = 20;

    /** The most media types the report of skipped embedded documents lists. */
    public static final int MAX_SKIPPED_TYPES = 10;

    /** The media type of a password protected Office Open XML file (an OLE2 container around an encrypted zip). */
    static final String PROTECTED_OOXML = "application/x-tika-ooxml-protected";

    /** The number of characters of a text or document that the language detection examines. */
    public static final int LANGUAGE_SAMPLE_CHARS = 20_000;

    /** The language reported when the detector finds none ({@code und}: undetermined, BCP 47). */
    public static final String UNDETERMINED_LANGUAGE = "und";

    /**
     * The limits of a service.
     *
     * @param maxDocumentBytes the largest accepted document, 1 to {@value #MAX_DOCUMENT_BYTES_LIMIT} (a document is a
     *     {@code byte[]})
     * @param maxMetadataValueLength the longest value of a metadata field, 1 to {@value #MAX_METADATA_VALUE_LENGTH_LIMIT}
     *     (the widest string variable column: a value is mapped to a variable of its own)
     * @param maxMetadataValues the largest number of values of one metadata field
     * @param maxUnpackedBytes the largest total size of the parts of a zip based document (Office Open XML,
     *     OpenDocument) after decompression, checked per call before the parser reads it
     */
    public record Settings(
            long maxDocumentBytes,
            int maxTextLength,
            long parseTimeoutMillis,
            int maxConcurrentParses,
            int maxMetadataEntries,
            int maxMetadataValueLength,
            int maxMetadataValues,
            long maxUnpackedBytes) {

        /** Default of {@code maxDocumentBytes}: 50 MiB. */
        public static final long DEFAULT_MAX_DOCUMENT_BYTES = 50L * 1024 * 1024;

        /** Default of {@code maxTextLength}: one million characters. */
        public static final int DEFAULT_MAX_TEXT_LENGTH = 1_000_000;

        /** Default of {@code parseTimeoutMillis}: 30 seconds. */
        public static final long DEFAULT_PARSE_TIMEOUT_MILLIS = 30_000;

        /** Largest accepted {@code maxConcurrentParses}; close() releases extra permits to wake waiters. */
        public static final int MAX_CONCURRENT_PARSES_LIMIT = 1000;

        /** Default of {@code maxConcurrentParses}. */
        public static final int DEFAULT_MAX_CONCURRENT_PARSES = 4;

        /** Default of {@code maxMetadataEntries}. */
        public static final int DEFAULT_MAX_METADATA_ENTRIES = 500;

        /**
         * Default of {@code maxMetadataValueLength}: 2000 characters, the default string-variable-limit (the width of
         * the text column on Oracle).
         */
        public static final int DEFAULT_MAX_METADATA_VALUE_LENGTH = 2000;

        /** Default of {@code maxMetadataValues}: 100 values of one field. */
        public static final int DEFAULT_MAX_METADATA_VALUES = 100;

        /** Default of {@code maxUnpackedBytes}: 100 MiB. */
        public static final long DEFAULT_MAX_UNPACKED_BYTES = 100L * 1024 * 1024;

        /** Largest {@code maxDocumentBytes}: a document is held in a {@code byte[]}, whose length is an {@code int}. */
        public static final long MAX_DOCUMENT_BYTES_LIMIT = Integer.MAX_VALUE - 9L;

        /** Largest {@code maxMetadataValueLength}: the width of the text column of a string variable (4000). */
        public static final int MAX_METADATA_VALUE_LENGTH_LIMIT = 4000;

        /** Settings with the default {@code maxMetadataValues} and {@code maxUnpackedBytes}. */
        public Settings(
                long maxDocumentBytes,
                int maxTextLength,
                long parseTimeoutMillis,
                int maxConcurrentParses,
                int maxMetadataEntries,
                int maxMetadataValueLength) {
            this(
                    maxDocumentBytes,
                    maxTextLength,
                    parseTimeoutMillis,
                    maxConcurrentParses,
                    maxMetadataEntries,
                    maxMetadataValueLength,
                    DEFAULT_MAX_METADATA_VALUES,
                    DEFAULT_MAX_UNPACKED_BYTES);
        }

        public Settings {
            requirePositive("maxDocumentBytes", maxDocumentBytes);
            if (maxDocumentBytes > MAX_DOCUMENT_BYTES_LIMIT) {
                throw new IllegalArgumentException("maxDocumentBytes must be at most " + MAX_DOCUMENT_BYTES_LIMIT
                        + " (a document is held in a byte array), got " + maxDocumentBytes);
            }
            requirePositive("maxTextLength", maxTextLength);
            requirePositive("parseTimeoutMillis", parseTimeoutMillis);
            if (maxConcurrentParses < 1 || maxConcurrentParses > MAX_CONCURRENT_PARSES_LIMIT) {
                throw new IllegalArgumentException("maxConcurrentParses must be between 1 and "
                        + MAX_CONCURRENT_PARSES_LIMIT + ", got " + maxConcurrentParses);
            }
            requirePositive("maxMetadataEntries", maxMetadataEntries);
            requirePositive("maxMetadataValueLength", maxMetadataValueLength);
            if (maxMetadataValueLength > MAX_METADATA_VALUE_LENGTH_LIMIT) {
                throw new IllegalArgumentException("maxMetadataValueLength must be at most "
                        + MAX_METADATA_VALUE_LENGTH_LIMIT
                        + " (no supported database stores a longer string variable), got " + maxMetadataValueLength);
            }
            requirePositive("maxMetadataValues", maxMetadataValues);
            requirePositive("maxUnpackedBytes", maxUnpackedBytes);
        }

        /** The documented defaults. */
        public static Settings defaults() {
            return new Settings(
                    DEFAULT_MAX_DOCUMENT_BYTES,
                    DEFAULT_MAX_TEXT_LENGTH,
                    DEFAULT_PARSE_TIMEOUT_MILLIS,
                    DEFAULT_MAX_CONCURRENT_PARSES,
                    DEFAULT_MAX_METADATA_ENTRIES,
                    DEFAULT_MAX_METADATA_VALUE_LENGTH,
                    DEFAULT_MAX_METADATA_VALUES,
                    DEFAULT_MAX_UNPACKED_BYTES);
        }

        private static void requirePositive(String name, long value) {
            if (value < 1) {
                throw new IllegalArgumentException(name + " must be positive, got " + value);
            }
        }
    }

    /**
     * Extracted text.
     *
     * @param text the text without leading and trailing whitespace
     * @param mediaType the detected media type
     * @param truncated whether the document has more text than was returned
     * @param skippedEmbedded the embedded documents that were not read because no parser is on the class path for their
     *     type, as {@code mediaType=count} entries separated by {@code ", "}, sorted by type, at most
     *     {@value #MAX_SKIPPED_TYPES} types (then {@code (+n more types)}); empty when none was skipped
     */
    public record ExtractedText(String text, String mediaType, boolean truncated, String skippedEmbedded) {}

    /**
     * Extracted metadata.
     *
     * @param metadata field name to a {@code String} or, for a field with several values, a {@code List} of
     *     {@code String}; sorted by name
     * @param mediaType the detected media type
     * @param skippedEmbedded as in {@link ExtractedText}
     */
    public record ExtractedMetadata(Map<String, Object> metadata, String mediaType, String skippedEmbedded) {}

    /**
     * A detected language.
     *
     * @param language ISO 639-1 code, or {@value #UNDETERMINED_LANGUAGE} when none was found
     * @param confidence {@code HIGH}, {@code MEDIUM}, {@code LOW} or {@code NONE}
     * @param score the detector's raw score, 0 to 1
     */
    public record Language(String language, String confidence, double score) {}

    private final Settings settings;
    private final AutoDetectParser parser;
    private final Detector detector;
    private final MediaTypeRegistry registry;
    private final Map<MediaType, Parser> supported;
    private final Semaphore permits;
    private final ExecutorService executor;
    private final AtomicBoolean closeStarted = new AtomicBoolean();
    private volatile boolean closed;

    /** A service with the parsers and detectors on the class path of this class. */
    public TikaService(Settings settings) {
        this(settings, defaultParser(), new DefaultDetector(TikaService.class.getClassLoader()));
    }

    /** A service with the given parser and detector; for tests. */
    TikaService(Settings settings, Parser parser, Detector detector) {
        this(settings, parser, detector, parseThreads());
    }

    /** A service with the given parser, detector and executor of the parse threads; for tests. */
    TikaService(Settings settings, Parser parser, Detector detector, ExecutorService executor) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.detector = Objects.requireNonNull(detector, "detector");
        this.parser = new AutoDetectParser(detector, Objects.requireNonNull(parser, "parser"));
        this.registry = this.parser.getMediaTypeRegistry();
        this.supported = this.parser.getParsers(new ParseContext());
        this.permits = new Semaphore(settings.maxConcurrentParses());
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /** Daemon threads without a core: pooled threads that the semaphore keeps from running more parses than there are slots (it bounds the running parses, not the thread count); an idle one ends after 30 seconds. */
    private static ExecutorService parseThreads() {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(0, Integer.MAX_VALUE, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread thread = new Thread(r, "tika-parse-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The parse slots that are free right now; for tests. */
    int availableParseSlots() {
        return permits.availablePermits();
    }

    private static Parser defaultParser() {
        ServiceLoader loader = new ServiceLoader(TikaService.class.getClassLoader());
        return new DefaultParser(
                MediaTypeRegistry.getDefaultRegistry(),
                loader,
                encodingDetector(loader),
                new CompositeRenderer(loader));
    }

    /** The charset detectors of the class path: the declared charset of HTML, then plain ASCII, then the rest. */
    private static EncodingDetector encodingDetector(ServiceLoader loader) {
        List<EncodingDetector> declared = new ArrayList<>();
        List<EncodingDetector> statistical = new ArrayList<>();
        for (EncodingDetector detector : new DefaultEncodingDetector(loader).getDetectors()) {
            (detector instanceof HtmlEncodingDetector ? declared : statistical).add(detector);
        }
        List<EncodingDetector> ordered = new ArrayList<>(declared);
        ordered.add(new AsciiEncodingDetector());
        ordered.addAll(statistical);
        return new CompositeEncodingDetector(ordered);
    }

    public Settings settings() {
        return settings;
    }

    /** Whether a parser is on the class path for the media type (or one of its supertypes). */
    public boolean supports(String mediaType) {
        return findParser(MediaType.parse(mediaType));
    }

    /**
     * Detects the media type from the content, using the file name as a hint.
     *
     * @return the media type without parameters, for example {@code application/pdf}
     * @throws TikaOperationException for an empty document or when the detection fails
     */
    public String detect(byte[] document, String fileName) {
        requireOpen();
        requireContent(document);
        return run("detection", () -> {
            try {
                // a zip is checked before the detector opens it: the detection reads entries too
                return prepare(document, metadata(fileName), new UnpackedSize(settings.maxUnpackedBytes()), null, false)
                        .type()
                        .toString();
            } catch (IOException | RuntimeException e) {
                if (e instanceof TikaOperationException operation) {
                    throw operation;
                }
                throw TikaOperationException.libraryFailure("The media type cannot be detected", e);
            }
        });
    }

    /**
     * Extracts the text of a document.
     *
     * @param password the password of an encrypted document, or {@code null}
     * @param maxChars the most characters to return, 1 to the configured {@code maxTextLength}; {@code null} for the
     *     configured limit
     * @param truncate {@code true} to return the first {@code maxChars} characters of a longer text, {@code false} to
     *     fail on it
     * @throws TikaOperationException for an unsupported, empty, encrypted, corrupt or too large document, a text over
     *     the limit (unless {@code truncate}) or a parse that takes longer than the parse timeout
     */
    public ExtractedText extractText(
            byte[] document, String fileName, String password, Integer maxChars, boolean truncate) {
        requireOpen();
        int limit = textLimit(maxChars);
        requireContent(document);
        return run("text extraction", () -> {
            TextCollector collector = new TextCollector(limit);
            Parsed parsed = parse(document, fileName, password, collector);
            boolean overflow = collector.overflowed();
            if (overflow && !truncate) {
                throw new TikaOperationException(("The text of 'document' has more than %d characters"
                                + " (%s): raise max-text-length, or pass truncate=true to keep the first characters")
                        .formatted(limit, maxChars == null ? "max-text-length" : "maxChars"));
            }
            return new ExtractedText(collector.text(), parsed.mediaType(), overflow, parsed.skipped());
        });
    }

    /**
     * Extracts the metadata of a document.
     *
     * @throws TikaOperationException as {@link #extractText}, and for more fields than {@code maxMetadataEntries}, a
     *     value longer than {@code maxMetadataValueLength} or metadata that Tika had to truncate
     */
    public ExtractedMetadata extractMetadata(byte[] document, String fileName, String password) {
        requireOpen();
        requireContent(document);
        return run("metadata extraction", () -> {
            Parsed parsed = parse(document, fileName, password, new Discard());
            return new ExtractedMetadata(toMap(parsed.metadata()), parsed.mediaType(), parsed.skipped());
        });
    }

    /**
     * Detects the language of the first {@value #LANGUAGE_SAMPLE_CHARS} characters of a text.
     *
     * @return the language, or {@value #UNDETERMINED_LANGUAGE} with confidence {@code NONE} when the text is blank or
     *     no language can be determined
     */
    public Language detectLanguage(String text) {
        requireOpen();
        Objects.requireNonNull(text, "text");
        if (text.isBlank()) {
            return undetermined();
        }
        return run("language detection", () -> language(text));
    }

    /**
     * Detects the language of a document from the first {@value #LANGUAGE_SAMPLE_CHARS} characters of its text.
     *
     * @return the language, or {@value #UNDETERMINED_LANGUAGE} with confidence {@code NONE} when the document has no
     *     text or no language can be determined
     * @throws TikaOperationException as {@link #extractText}
     */
    public Language detectLanguage(byte[] document, String fileName, String password) {
        requireOpen();
        requireContent(document);
        return run("language detection", () -> {
            TextCollector collector = new TextCollector(LANGUAGE_SAMPLE_CHARS);
            parse(document, fileName, password, collector);
            String sample = collector.text();
            return sample.isEmpty() ? undetermined() : language(sample);
        });
    }

    @Override
    public void close() {
        if (!closeStarted.compareAndSet(false, true)) {
            return;
        }
        closed = true;
        executor.shutdownNow();
        // wakes the callers that wait for a slot: they acquire a permit, see the closed flag and fail at once
        permits.release(1_000_000);
    }

    // ---- internals

    private int textLimit(Integer maxChars) {
        if (maxChars == null) {
            return settings.maxTextLength();
        }
        if (maxChars < 1 || maxChars > settings.maxTextLength()) {
            throw new TikaOperationException("Parameter 'maxChars' must be between 1 and %d (max-text-length), was %d"
                    .formatted(settings.maxTextLength(), maxChars));
        }
        return maxChars;
    }

    private void requireOpen() {
        if (closed) {
            throw new TikaOperationException("The Tika service is closed");
        }
    }

    private static void requireContent(byte[] document) {
        Objects.requireNonNull(document, "document");
        if (document.length == 0) {
            throw new TikaOperationException("'document' is empty");
        }
    }

    private static Metadata metadata(String fileName) {
        Metadata metadata = new Metadata();
        if (fileName != null) {
            metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, fileName);
        }
        return metadata;
    }

    private record Parsed(Metadata metadata, String mediaType, String skipped) {}

    private boolean findParser(MediaType type) {
        for (MediaType candidate = type; candidate != null; candidate = registry.getSupertype(candidate)) {
            if (supported.containsKey(candidate)) {
                return true;
            }
        }
        return false;
    }

    private record Prepared(MediaType type, byte[] content) {}

    /**
     * Counts a zip against the budget before anything opens it (the detector reads entries too), detects the media
     * type on those checked bytes and decrypts a protected Office Open XML file. The returned bytes are the only ones
     * that are parsed.
     */
    private Prepared prepare(byte[] raw, Metadata hint, UnpackedSize budget, String password, boolean decrypt)
            throws IOException {
        boolean zip = raw.length > 3 && raw[0] == 'P' && raw[1] == 'K' && raw[2] == 3 && raw[3] == 4;
        byte[] content = zip ? budget.check(raw) : raw;
        MediaType type;
        try (TikaInputStream in = TikaInputStream.get(content)) {
            type = detector.detect(in, hint).getBaseType();
        }
        if (decrypt && PROTECTED_OOXML.equals(type.toString())) {
            content = budget.decrypt(content, password);
        }
        return new Prepared(type, content);
    }

    /** Runs inside a parse thread: detects, checks that a parser exists, and parses into the handler. */
    private Parsed parse(byte[] document, String fileName, String password, Discard sink) {
        // the text is the body of the document, as Tika's BodyContentHandler selects it (not the title of the head)
        ContentHandler handler = sink instanceof TextCollector ? new BodyContentHandler(sink) : sink;
        Metadata metadata = metadata(fileName);
        ParseContext context = new ParseContext();
        // Embedded documents (attachments, parts) are parsed by this service's own parser. Without the Parser in the
        // context Tika creates a default AutoDetectParser for them, which reads tika.config / TIKA_CONFIG and has not
        // the charset detectors of this service.
        context.set(Parser.class, parser);
        UnpackedSize budget = new UnpackedSize(settings.maxUnpackedBytes());
        Embedded embedded = new Embedded(context, budget, password);
        context.set(EmbeddedDocumentExtractor.class, embedded);
        if (password != null) {
            context.set(PasswordProvider.class, ignored -> password);
        }
        MediaType type = null;
        try {
            // the parser is handed the bytes that were counted, never the original archive; the detector too
            Prepared prepared = prepare(document, metadata, budget, password, true);
            type = prepared.type();
            if (!findParser(type)) {
                throw new TikaOperationException(
                        ("No Tika parser for the media type %s is on the class path: the document is not an Office,"
                                        + " OpenDocument, HTML, XML, text or e-mail format this connector bundles"
                                        + " (PDF has the pdf connector)")
                                .formatted(type));
            }
            try (TikaInputStream in = TikaInputStream.get(prepared.content())) {
                parser.parse(in, handler, metadata, context);
            }
            embedded.rethrowFailure();
            if (!(sink instanceof TextCollector collector && collector.overflowed())) {
                rejectParseWarnings(metadata, embedded);
            }
            return new Parsed(metadata, type.toString(), embedded.skippedSummary());
        } catch (TikaOperationException e) {
            throw e;
        } catch (IOException | SAXException | TikaException | RuntimeException e) {
            if (type != null && sink instanceof TextCollector collector && collector.overflowed()) {
                // the collector stopped the parse on purpose: the text limit was reached; a failure of a check that
                // Tika
                // swallowed in an embedded parse still fails the call
                embedded.rethrowFailure();
                return new Parsed(metadata, type.toString(), embedded.skippedSummary());
            }
            embedded.rethrowFailure();
            throw failure(e);
        }
    }

    /**
     * Tika records a part it could not read (a malformed XML part, an unreadable embedded document) as a metadata
     * field {@code X-TIKA:EXCEPTION:...} and carries on with an empty or partial text. That is a silent failure for a
     * process, so it fails the call. The message names neither the field nor its value: a metadata field name can come
     * from the document itself (an HTML {@code <meta name="...">}), and the value quotes it.
     */
    private static void rejectParseWarnings(Metadata metadata, Embedded embedded) {
        boolean problem = embedded.problem();
        for (String name : metadata.names()) {
            problem |= hasExceptionPrefix(name);
        }
        if (problem) {
            throw new TikaOperationException(
                    "'document' is malformed or only partly readable: Tika reported a problem with it or with a"
                            + " part of it (an embedded document, a malformed part) in its metadata");
        }
    }

    private static boolean hasExceptionPrefix(String metadataName) {
        return metadataName.startsWith(TikaCoreProperties.TIKA_META_EXCEPTION_PREFIX);
    }

    /**
     * The checks of one call on the documents it parses: the zip budget, shared by the document and every embedded
     * document, and the nesting depth. Embedded documents (the attachments of an e-mail, the parts of a container) are
     * parsed the way Tika does by default, after the same checks as the top-level document, and the extractor
     * remembers whether one of them reported a problem in its own metadata: Tika does not copy that to the metadata of
     * the containing document, so a malformed attachment would otherwise yield the rest of the text as if nothing had
     * happened. A failure of a check is kept as well as thrown, because Tika swallows exceptions of embedded parses.
     */
    private final class Embedded extends ParsingEmbeddedDocumentExtractor {
        private final UnpackedSize budget;
        private final String password;
        private volatile boolean problem;
        private volatile TikaOperationException failure;
        private int depth;
        private final Map<String, Integer> skipped = new TreeMap<>();

        Embedded(ParseContext context, UnpackedSize budget, String password) {
            super(context);
            this.budget = budget;
            this.password = password;
        }

        boolean problem() {
            return problem;
        }

        /** {@code type=count, ...}: no file names, no content; bounded by {@link #MAX_SKIPPED_TYPES}. */
        String skippedSummary() {
            StringBuilder summary = new StringBuilder();
            int listed = 0;
            for (Map.Entry<String, Integer> entry : skipped.entrySet()) {
                if (listed++ == MAX_SKIPPED_TYPES) {
                    summary.append(", (+")
                            .append(skipped.size() - MAX_SKIPPED_TYPES)
                            .append(" more types)");
                    break;
                }
                if (summary.length() > 0) {
                    summary.append(", ");
                }
                summary.append(entry.getKey()).append('=').append(entry.getValue());
            }
            return summary.toString();
        }

        void rethrowFailure() {
            if (failure != null) {
                throw failure;
            }
        }

        @Override
        public void parseEmbedded(InputStream stream, ContentHandler handler, Metadata metadata, boolean outputHtml)
                throws SAXException, IOException {
            rethrowFailure();
            byte[] content;
            try {
                if (depth >= MAX_EMBEDDED_DEPTH) {
                    throw new TikaOperationException(
                            "'document' has embedded documents nested more than %d levels deep (suspected bomb)"
                                    .formatted(MAX_EMBEDDED_DEPTH));
                }
                // every embedded byte read is charged to the budget of the call, so that the buffers of nested
                // documents can never exceed it together
                long most = Math.min(budget.remaining(), Integer.MAX_VALUE - 10L);
                content = stream.readNBytes((int) most + 1);
                budget.spend(content.length);
                Metadata hint = new Metadata();
                String name = metadata.get(TikaCoreProperties.RESOURCE_NAME_KEY);
                if (name != null) {
                    hint.set(TikaCoreProperties.RESOURCE_NAME_KEY, name);
                }
                Prepared prepared = prepare(content, hint, budget, password, true);
                content = prepared.content();
                if (!findParser(prepared.type())) {
                    String key = prepared.type().toString();
                    skipped.merge(key.length() > 100 ? key.substring(0, 100) : key, 1, Integer::sum);
                }
            } catch (TikaOperationException e) {
                failure = e;
                throw e;
            }
            depth++;
            try {
                super.parseEmbedded(new java.io.ByteArrayInputStream(content), handler, metadata, outputHtml);
            } finally {
                depth--;
                for (String name : metadata.names()) {
                    problem |= hasExceptionPrefix(name);
                }
            }
        }
    }

    /** Maps a parser failure to an exception that carries no document content. */
    private static TikaOperationException failure(Exception e) {
        if (hasClassNamed(e, "ZeroByteFileException")) {
            return new TikaOperationException("'document' is empty");
        }
        if (hasClassNamed(e, "EncryptedDocumentException")) {
            return TikaOperationException.classified(
                    "'document' is encrypted and the 'password' parameter is missing or wrong", e);
        }
        if (hasClassNamed(e, "SecureSAXException") || hasClassNamed(e, "ZipBombException") || mentionsZipBomb(e)) {
            return TikaOperationException.classified(
                    "'document' was refused as a suspected zip bomb (the compression ratio or nesting limits of Tika's"
                            + " SecureContentHandler or of the Office parser were exceeded)",
                    e);
        }
        if (hasClassNamed(e, "CorruptedFileException")) {
            return TikaOperationException.classified("'document' is corrupted", e);
        }
        if (hasClassNamed(e, "TikaMemoryLimitException")) {
            return TikaOperationException.classified("'document' exceeds a memory limit of the Tika parser", e);
        }
        return TikaOperationException.libraryFailure("'document' cannot be parsed", e);
    }

    private static boolean mentionsZipBomb(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = t.getCause() == t ? null : t.getCause()) {
            String message = t.getMessage();
            if (message != null && message.toLowerCase(java.util.Locale.ROOT).contains("zip bomb")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasClassNamed(Throwable throwable, String simpleName) {
        for (Throwable t = throwable; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t.getClass().getSimpleName().equals(simpleName)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> toMap(Metadata metadata) {
        if ("true".equals(metadata.get(TikaCoreProperties.TRUNCATED_METADATA))) {
            throw new TikaOperationException(
                    "Tika truncated the metadata of 'document' (a field or the whole metadata exceeded Tika's own"
                            + " write limits): the metadata is not complete");
        }
        String[] names = metadata.names();
        if (names.length > settings.maxMetadataEntries()) {
            throw new TikaOperationException(
                    "'document' has %d metadata fields, more than the limit of %d (max-metadata-entries)"
                            .formatted(names.length, settings.maxMetadataEntries()));
        }
        Map<String, Object> result = new TreeMap<>();
        for (String name : names) {
            String[] values = metadata.getValues(name);
            // no field name in the messages: it can come from the document
            if (values.length > settings.maxMetadataValues()) {
                throw new TikaOperationException(
                        "A metadata field of 'document' has %d values, more than the limit of %d (max-metadata-values)"
                                .formatted(values.length, settings.maxMetadataValues()));
            }
            for (String value : values) {
                if (value.length() > settings.maxMetadataValueLength()) {
                    throw new TikaOperationException(
                            "A metadata value of 'document' has %d characters, more than the limit of %d (max-metadata-value-length)"
                                    .formatted(value.length(), settings.maxMetadataValueLength()));
                }
            }
            result.put(name, values.length == 1 ? values[0] : new ArrayList<>(List.of(values)));
        }
        return result;
    }

    private static Language undetermined() {
        return new Language(UNDETERMINED_LANGUAGE, LanguageConfidence.NONE.name(), 0);
    }

    private static Language language(String text) {
        String sample = text.length() > LANGUAGE_SAMPLE_CHARS ? text.substring(0, LANGUAGE_SAMPLE_CHARS) : text;
        // the language profiles are loaded once per JVM (OptimaizeLangDetector keeps them in a static); the detector
        // instance holds the text added to it, so each call needs its own
        LanguageDetector detector = new OptimaizeLangDetector().loadModels();
        detector.addText(sample);
        LanguageResult result = detector.detect();
        if (result.isUnknown() || result.getConfidence() == LanguageConfidence.NONE) {
            return undetermined();
        }
        return new Language(
                result.getLanguage(),
                result.getConfidence().name(),
                Double.parseDouble(Float.toString(result.getRawScore())));
    }

    /** Runs the work on a parse thread under the parse timeout and the concurrency bound. */
    private <T> T run(String what, Callable<T> work) {
        long timeout = settings.parseTimeoutMillis();
        long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeout);
        // the time left is computed from the elapsed time: "nanoTime() + timeout" overflows for a huge timeout
        long start = System.nanoTime();
        try {
            if (!permits.tryAcquire(timeout, TimeUnit.MILLISECONDS)) {
                throw new TikaOperationException(
                        "No parse slot became free within %d ms: %d parses are running (max-concurrent-parses)"
                                .formatted(timeout, settings.maxConcurrentParses()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TikaOperationException("Waiting for a parse slot was interrupted", e);
        }
        if (closed) {
            permits.release();
            throw new TikaOperationException("The Tika service is closed");
        }
        // The permit is released exactly once: by the task when it ends (a parse that ignores the cancellation keeps
        // its slot until then), or here when the call gives up before the task started, in which case the task never
        // runs. Whoever wins the claim does the release.
        AtomicBoolean claimed = new AtomicBoolean();
        Future<T> future;
        try {
            future = executor.submit(() -> {
                if (!claimed.compareAndSet(false, true)) {
                    throw new CancellationException("The call gave up before the parse started");
                }
                try {
                    return work.call();
                } finally {
                    permits.release();
                }
            });
        } catch (Throwable t) {
            // the task never runs, so the slot is ours: released through the claim flag
            if (claimed.compareAndSet(false, true)) {
                permits.release();
            }
            if (t instanceof RejectedExecutionException) {
                throw new TikaOperationException("The Tika service is closed", t);
            }
            // anything else (an OutOfMemoryError "unable to create native thread") is rethrown unchanged
            throw t;
        }
        try {
            long remaining = timeoutNanos - (System.nanoTime() - start);
            return future.get(Math.max(1, remaining), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            giveUp(future, claimed, what, timeout);
            throw new TikaOperationException(
                    ("The %s of 'document' took longer than the parse timeout of %d ms, waiting for a slot included"
                                    + " (parse-timeout)")
                            .formatted(what, timeout));
        } catch (InterruptedException e) {
            giveUp(future, claimed, what, timeout);
            Thread.currentThread().interrupt();
            throw new TikaOperationException("The %s was interrupted".formatted(what), e);
        } catch (ExecutionException e) {
            throw failed(what, e.getCause());
        }
    }

    /** Cancels the task and, when it never started, gives its permit back. */
    private void giveUp(Future<?> future, AtomicBoolean claimed, String what, long timeout) {
        // cancel() is true only when the task had not completed: a started parse that is still running
        boolean cancelled = future.cancel(true);
        if (claimed.compareAndSet(false, true)) {
            permits.release();
        } else if (cancelled) {
            if (closed) {
                LOG.warn(
                        "The {} gave up after {} ms but its parse had already started and keeps its parse slot until"
                                + " it ends: the service is closing",
                        what,
                        timeout);
            } else {
                LOG.warn(
                        "The {} gave up after {} ms but its parse had already started and keeps its parse slot until"
                                + " it ends: {} of {} parse slots are free (max-concurrent-parses)",
                        what,
                        timeout,
                        permits.availablePermits(),
                        settings.maxConcurrentParses());
            }
        }
    }

    /**
     * The exception for a task that failed. A {@code StackOverflowError} or an {@code OutOfMemoryError} is what a
     * hostile document (deeply nested, hugely expanding) does to a parser: the parse thread has unwound and released
     * what it held, so it fails this call like any other limit, with the error as the cause. Any other {@link Error}
     * (a {@code LinkageError} of a broken class path, an {@code AssertionError}) says the JVM or the installation is
     * unsound and is rethrown as it is.
     */
    private static RuntimeException failed(String what, Throwable cause) {
        if (cause instanceof TikaOperationException operation) {
            return operation;
        }
        if (cause instanceof StackOverflowError) {
            return TikaOperationException.classified(
                    "'document' is nested too deeply for the Tika parser (the " + what + " ran out of stack)", cause);
        }
        if (cause instanceof OutOfMemoryError) {
            return TikaOperationException.classified(
                    "'document' needs more memory than the JVM has for the Tika parser (the " + what
                            + " ran out of heap): lower max-document-size, max-unpacked-size or max-concurrent-parses",
                    cause);
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return TikaOperationException.libraryFailure("The " + what + " failed", cause);
    }

    // ---- SAX handlers

    /** Stops a parse whose thread was interrupted (the parse timeout elapsed). */
    private static class Discard extends DefaultHandler {

        final void checkInterrupted() throws SAXException {
            if (Thread.currentThread().isInterrupted()) {
                throw new SAXException(
                        "The parse was cancelled (parse-timeout elapsed, the call was interrupted or the service was closed)");
            }
        }

        @Override
        public void startElement(String uri, String localName, String qName, org.xml.sax.Attributes attributes)
                throws SAXException {
            checkInterrupted();
        }

        @Override
        public void characters(char[] ch, int start, int length) throws SAXException {
            checkInterrupted();
        }

        @Override
        public void ignorableWhitespace(char[] ch, int start, int length) throws SAXException {
            characters(ch, start, length);
        }
    }

    /** Signals that the text limit was reached. */
    private static final class TextLimitReached extends SAXException {
        private static final long serialVersionUID = 1L;

        TextLimitReached() {
            super("text limit reached");
        }
    }

    /**
     * Collects the text without leading and trailing whitespace, at most {@code limit} characters. A whitespace run
     * is kept, and counted, only when text follows it; trailing whitespace is dropped, but a run of more than
     * {@code limit} consecutive whitespace characters counts as an overflow (it bounds the memory of the run).
     */
    private static final class TextCollector extends Discard {
        private final int limit;
        private final StringBuilder text = new StringBuilder();
        private final StringBuilder pending = new StringBuilder();
        private boolean overflowed;

        TextCollector(int limit) {
            this.limit = limit;
        }

        boolean overflowed() {
            return overflowed;
        }

        /** The text; a high surrogate that the limit cut off from its low surrogate is dropped. */
        String text() {
            int length = text.length();
            if (overflowed && length > 0 && Character.isHighSurrogate(text.charAt(length - 1))) {
                return text.substring(0, length - 1);
            }
            return text.toString();
        }

        @Override
        public void characters(char[] ch, int start, int length) throws SAXException {
            checkInterrupted();
            for (int i = start; i < start + length; i++) {
                char c = ch[i];
                if (Character.isWhitespace(c)) {
                    if (text.length() == 0) {
                        continue;
                    }
                    pending.append(c);
                    if (pending.length() > limit) {
                        overflow();
                    }
                } else {
                    if (text.length() + pending.length() + 1 > limit) {
                        overflow();
                    }
                    text.append(pending).append(c);
                    pending.setLength(0);
                }
            }
        }

        private void overflow() throws TextLimitReached {
            overflowed = true;
            throw new TextLimitReached();
        }
    }
}

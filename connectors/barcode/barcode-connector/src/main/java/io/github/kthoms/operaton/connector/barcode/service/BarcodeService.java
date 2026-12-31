/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.oned.Code39Reader;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generates barcodes as PNG or SVG images and decodes barcodes from images with ZXing, within the limits of
 * {@link Settings}. Every operation runs on a separate thread under a deadline (the operation timeout) and a bounded
 * number of concurrent operations, so that a hostile image cannot hold more than that many threads and the memory they
 * use; an image is refused before its pixels are decoded when its header declares more pixels than allowed. ImageIO
 * reads and writes in memory only (no cache files). Thread-safe; {@link #close()} stops the worker threads and is
 * idempotent.
 */
public final class BarcodeService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(BarcodeService.class);

    /** The longest content one barcode may encode, in characters; every format holds less. */
    public static final int MAX_CONTENT_LENGTH = 10_000;

    /** The widest quiet zone a call may ask for, in modules. */
    public static final int MAX_MARGIN = 100;

    /** The AIM symbology identifiers of a GS1 barcode: GS1-128, GS1 DataMatrix (with and without ECI), GS1 QR Code. */
    private static final Set<String> GS1_SYMBOLOGY = Set.of("]C1", "]d2", "]d5", "]Q3", "]Q4");

    /** The Code 128 function character FNC1 as ZXing's Code 128 writer expects it in the content. */
    private static final char CODE128_FNC1 = '\u00f1';

    /**
     * The limits and defaults of a service.
     *
     * @param defaultImageFormat the image format of a call that names none
     * @param defaultWidth the width in pixels of a call that names none, 1 to {@code maxImageWidth}
     * @param defaultHeight the height in pixels of a call that names none, 1 to {@code maxImageHeight}
     * @param maxImageWidth the widest image the encoding generates, 1 to {@value #MAX_IMAGE_DIMENSION_LIMIT}
     * @param maxImageHeight the highest image the encoding generates, 1 to {@value #MAX_IMAGE_DIMENSION_LIMIT}
     * @param maxImageBytes the largest image accepted for decoding, in bytes, 1 to {@value #MAX_IMAGE_BYTES_LIMIT}
     * @param maxImagePixels the most pixels (width times height, as the image's header declares them) of an image
     *     accepted for decoding, 1 to {@value #MAX_IMAGE_PIXELS_LIMIT}; it is also the memory budget of the decoding:
     *     the decoded image of the reader's default type may take at most 4
     *     bytes per pixel of this limit, so an image with wider pixels (16-bit RGBA takes 8 bytes) counts as more pixels
     *     than it has, and the luminance copy takes one byte per pixel on top
     * @param operationTimeoutMillis the longest an operation may take, waiting for a slot included, in milliseconds
     * @param maxConcurrentOperations the most operations that run at the same time, 1 to
     *     {@value #MAX_CONCURRENT_OPERATIONS_LIMIT}
     */
    public record Settings(
            ImageFormat defaultImageFormat,
            int defaultWidth,
            int defaultHeight,
            int maxImageWidth,
            int maxImageHeight,
            long maxImageBytes,
            long maxImagePixels,
            long operationTimeoutMillis,
            int maxConcurrentOperations) {

        /** Default of {@code defaultImageFormat}. */
        public static final ImageFormat DEFAULT_IMAGE_FORMAT = ImageFormat.PNG;

        /** Default of {@code defaultWidth} and {@code defaultHeight}: 300 pixels. */
        public static final int DEFAULT_SIZE = 300;

        /** Default of {@code maxImageWidth} and {@code maxImageHeight}: 4096 pixels. */
        public static final int DEFAULT_MAX_IMAGE_DIMENSION = 4096;

        /** Default of {@code maxImageBytes}: 10 MiB. */
        public static final long DEFAULT_MAX_IMAGE_BYTES = 10L * 1024 * 1024;

        /** Default of {@code maxImagePixels}: 4096 × 4096, an A4 page scanned at 400 dpi. */
        public static final long DEFAULT_MAX_IMAGE_PIXELS = 4096L * 4096;

        /** Default of {@code operationTimeoutMillis}: 10 seconds. */
        public static final long DEFAULT_OPERATION_TIMEOUT_MILLIS = 10_000;

        /** Default of {@code maxConcurrentOperations}. */
        public static final int DEFAULT_MAX_CONCURRENT_OPERATIONS = 4;

        /**
         * Largest {@code maxConcurrentOperations}: each running operation holds a thread and up to
         * 4 bytes per pixel of {@code maxImagePixels} for its decoded image
         * plus one for its luminance copy (see {@link #maxImagePixels()}), and {@link BarcodeService#close()} wakes the waiting callers by
         * releasing {@value #CLOSE_WAKE_PERMITS} permits on top of the configured ones, which must fit into an
         * {@code int}.
         */
        public static final int MAX_CONCURRENT_OPERATIONS_LIMIT = 1000;

        /** Permits that {@link BarcodeService#close()} releases to wake every caller waiting for a slot. */
        static final int CLOSE_WAKE_PERMITS = 1_000_000;

        /** Largest {@code maxImageWidth} and {@code maxImageHeight}. */
        public static final int MAX_IMAGE_DIMENSION_LIMIT = 10_000;

        /** Largest {@code maxImageBytes}: an image is held in a {@code byte[]}, whose length is an {@code int}. */
        public static final long MAX_IMAGE_BYTES_LIMIT = Integer.MAX_VALUE - 9L;

        /**
         * Largest {@code maxImagePixels}: the decoding holds 4 bytes per
         * pixel for the decoded image and one more for the luminance, in a {@code byte[]}: about 500 MB at the limit.
         */
        public static final long MAX_IMAGE_PIXELS_LIMIT = 100_000_000L;

        public Settings {
            if (defaultImageFormat == null) {
                throw new IllegalArgumentException("defaultImageFormat must be set (PNG or SVG)");
            }
            requireBetween("maxImageWidth", maxImageWidth, MAX_IMAGE_DIMENSION_LIMIT);
            requireBetween("maxImageHeight", maxImageHeight, MAX_IMAGE_DIMENSION_LIMIT);
            requireBetween("defaultWidth", defaultWidth, maxImageWidth);
            requireBetween("defaultHeight", defaultHeight, maxImageHeight);
            requireBetween("maxImageBytes", maxImageBytes, MAX_IMAGE_BYTES_LIMIT);
            requireBetween("maxImagePixels", maxImagePixels, MAX_IMAGE_PIXELS_LIMIT);
            requireBetween("operationTimeoutMillis", operationTimeoutMillis, Long.MAX_VALUE);
            requireBetween("maxConcurrentOperations", maxConcurrentOperations, MAX_CONCURRENT_OPERATIONS_LIMIT);
        }

        /** The documented defaults. */
        public static Settings defaults() {
            return new Settings(
                    DEFAULT_IMAGE_FORMAT,
                    DEFAULT_SIZE,
                    DEFAULT_SIZE,
                    DEFAULT_MAX_IMAGE_DIMENSION,
                    DEFAULT_MAX_IMAGE_DIMENSION,
                    DEFAULT_MAX_IMAGE_BYTES,
                    DEFAULT_MAX_IMAGE_PIXELS,
                    DEFAULT_OPERATION_TIMEOUT_MILLIS,
                    DEFAULT_MAX_CONCURRENT_OPERATIONS);
        }

        private static void requireBetween(String name, long value, long max) {
            if (value < 1 || value > max) {
                throw new IllegalArgumentException(name + " must be between 1 and " + max + ", got " + value);
            }
        }
    }

    /**
     * What to encode.
     *
     * @param type the barcode format
     * @param content the text to encode; with {@code gs1} GS1 element strings (see {@link Gs1#parse})
     * @param imageFormat the image format, or {@code null} for the configured default
     * @param width the width in pixels, or {@code null} for the configured default
     * @param height the height in pixels, or {@code null} for the configured default
     * @param margin the quiet zone in modules, or {@code null} for the format's {@link BarcodeType#defaultMargin()}
     * @param errorCorrection the error correction of a QR Code ({@code L}, {@code M}, {@code Q}, {@code H}), a PDF417
     *     (level {@code 0} to {@code 8}) or an Aztec code (percent, {@code 5} to {@code 95}); {@code null} for the
     *     format's default; refused for the other formats
     * @param gs1 whether the content is GS1 element strings (Code 128, Data Matrix, QR Code)
     */
    public record EncodeRequest(
            BarcodeType type,
            String content,
            ImageFormat imageFormat,
            Integer width,
            Integer height,
            Integer margin,
            String errorCorrection,
            boolean gs1) {

        public EncodeRequest {
            Objects.requireNonNull(type, "type");
        }

        /** A request with the configured defaults. */
        public static EncodeRequest of(BarcodeType type, String content) {
            return new EncodeRequest(type, content, null, null, null, null, null, false);
        }
    }

    /**
     * A generated image.
     *
     * @param bytes the PNG or SVG (UTF-8) document
     * @param format the image format
     * @param width the width in pixels
     * @param height the height in pixels
     */
    public record EncodedImage(byte[] bytes, ImageFormat format, int width, int height) {}

    /**
     * The result of a decoding.
     *
     * @param found whether a barcode of one of the requested formats was found and read
     * @param text the decoded text, {@code null} when none was found; a GS1 barcode's text is its encoded element
     *     strings, with {@value Gs1#GS} between the elements
     * @param type the format of the barcode, {@code null} when none was found
     * @param gs1 whether the barcode declares GS1 element strings (GS1-128, GS1 DataMatrix, GS1 QR Code)
     * @param gs1Text the human-readable element strings, for example {@code (01)09501101530003(10)AB-123}; {@code null}
     *     unless {@code gs1}
     * @param gs1Elements application identifier to data, in the order of the barcode; {@code null} unless {@code gs1}
     * @param gs1Error {@value #GS1_INVALID} when the barcode declares GS1 element strings but its content cannot be
     *     parsed as such (then {@code gs1} is {@code false}, {@code text} is the symbol's text as read and the other
     *     GS1 outputs are {@code null}); {@code null} otherwise. The code never carries content of the barcode
     */
    public record Decoded(
            boolean found,
            String text,
            BarcodeType type,
            boolean gs1,
            String gs1Text,
            Map<String, String> gs1Elements,
            String gs1Error) {

        /** A result without a GS1 error. */
        public Decoded(
                boolean found,
                String text,
                BarcodeType type,
                boolean gs1,
                String gs1Text,
                Map<String, String> gs1Elements) {
            this(found, text, type, gs1, gs1Text, gs1Elements, null);
        }

        static Decoded notFound() {
            return new Decoded(false, null, null, false, null, null);
        }
    }

    /** The {@code gs1Error} of a barcode that declares GS1 element strings that cannot be parsed. */
    public static final String GS1_INVALID = "GS1_INVALID";

    private final Settings settings;
    private final ImageCodec codec;
    private final Semaphore permits;
    private final ExecutorService executor;
    private final AtomicBoolean closeStarted = new AtomicBoolean();
    private volatile boolean closed;

    /** A service with daemon worker threads. */
    public BarcodeService(Settings settings) {
        this(settings, workerThreads());
    }

    /** A service with the given executor of the worker threads; for tests. */
    BarcodeService(Settings settings, ExecutorService executor) {
        this(settings, executor, new ImageCodec(settings));
    }

    /** A service with the given executor and image codec; for tests. */
    BarcodeService(Settings settings, ExecutorService executor, ImageCodec codec) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.permits = new Semaphore(settings.maxConcurrentOperations());
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /**
     * Daemon threads without a core: pooled threads that the semaphore keeps from running more operations than there
     * are slots (it bounds the running operations, not the thread count); an idle one ends after 30 seconds.
     */
    private static ExecutorService workerThreads() {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(0, Integer.MAX_VALUE, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread thread = new Thread(r, "barcode-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    public Settings settings() {
        return settings;
    }

    /** The operation slots that are free right now; for tests. */
    int availableSlots() {
        return permits.availablePermits();
    }

    /**
     * Generates a barcode image.
     *
     * @throws BarcodeConnectorException for missing or invalid content, a size outside the limits or too small for the
     *     barcode, an option the format does not have, or an operation that takes longer than the operation timeout
     */
    public EncodedImage encode(EncodeRequest request) {
        requireOpen();
        Objects.requireNonNull(request, "request");
        ImageFormat format = request.imageFormat() != null ? request.imageFormat() : settings.defaultImageFormat();
        int width = dimension("width", request.width(), settings.defaultWidth(), settings.maxImageWidth());
        int height = dimension("height", request.height(), settings.defaultHeight(), settings.maxImageHeight());
        int margin = margin(request);
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN, 0);
        errorCorrection(request.type(), request.errorCorrection(), hints);
        String content = content(request, hints);
        return run("encoding", () -> {
            BitMatrix modules;
            try {
                modules = new MultiFormatWriter().encode(content, request.type().zxing(), 0, 0, hints);
            } catch (WriterException | IllegalArgumentException e) {
                throw BarcodeConnectorException.classified(
                        ("'content' cannot be encoded as %s: it is too long for the symbol, or it has characters the"
                                        + " format does not allow")
                                .formatted(request.type()),
                        e);
            }
            return codec.render(modules, request.type(), margin, width, height, format);
        });
    }

    /**
     * Decodes the first barcode found in an image.
     *
     * @param image a PNG, JPEG, GIF, BMP, TIFF or WBMP image
     * @param types the formats to look for; {@code null} or empty for every {@link BarcodeType}
     * @param tryHarder whether to spend more time looking (rotated, small or noisy barcodes, as in scanned documents)
     * @return the result; {@link Decoded#found()} is {@code false} when the image has no barcode of the formats, or
     *     none that can be read
     * @throws BarcodeConnectorException for an empty image, one over the byte, pixel or memory limit, one that is not
     *     an image in a supported format, or an operation that takes longer than the operation timeout; a GS1 barcode
     *     whose element strings cannot be parsed is no failure, see {@link Decoded#gs1Error()}
     */
    public Decoded decode(byte[] image, Collection<BarcodeType> types, boolean tryHarder) {
        return decode(image, types, tryHarder, false);
    }

    /**
     * As {@link #decode(byte[], Collection, boolean)}, with the Code 39 reading chosen.
     *
     * @param code39Extended {@code false} reads a Code 39 symbol as it is, character by character; {@code true} reads
     *     it as Extended Code 39, where the pairs {@code +A} to {@code +Z}, {@code %A} to {@code %E}, {@code $A} to
     *     {@code $Z} and {@code /A} to {@code /O} stand for lower-case letters and control and punctuation characters
     *     (a symbol that is no valid extended Code 39 is returned as it is)
     */
    public Decoded decode(byte[] image, Collection<BarcodeType> types, boolean tryHarder, boolean code39Extended) {
        requireOpen();
        Objects.requireNonNull(image, "image");
        if (image.length == 0) {
            throw new BarcodeConnectorException("'image' is empty");
        }
        if (image.length > settings.maxImageBytes()) {
            throw new BarcodeConnectorException("'image' has %d bytes, more than the limit of %d (max-image-size)"
                    .formatted(image.length, settings.maxImageBytes()));
        }
        Set<BarcodeType> wanted =
                types == null || types.isEmpty() ? EnumSet.allOf(BarcodeType.class) : EnumSet.copyOf(types);
        List<BarcodeFormat> formats = new ArrayList<>();
        for (BarcodeType type : wanted) {
            formats.add(type.zxing());
        }
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, formats);
        if (tryHarder) {
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        }
        ImageCodec.Reading reading = new ImageCodec.Reading();
        return run("decoding", reading::abort, () -> {
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(codec.luminance(image, reading)));
            Result result;
            try {
                result = new MultiFormatReader().decode(bitmap, hints);
            } catch (ReaderException e) {
                LOG.debug(
                        "No barcode of {} found or readable ({})",
                        wanted,
                        e.getClass().getSimpleName());
                return Decoded.notFound();
            }
            if (code39Extended && result.getBarcodeFormat() == BarcodeFormat.CODE_39) {
                result = extendedCode39(bitmap, hints, result);
            }
            return decoded(result, wanted);
        });
    }

    /**
     * ZXing reads Code 39 in the standard mode by default, which returns exactly the characters of the symbol. On
     * request the symbol is read again in extended mode, where a pair such as {@code +A} stands for {@code a}; a
     * symbol that is no valid extended Code 39 (a {@code $}, {@code /}, {@code %} or {@code +} that is not followed by a
     * letter) keeps the standard reading.
     */
    private static Result extendedCode39(BinaryBitmap bitmap, Map<DecodeHintType, Object> hints, Result standard) {
        try {
            return new Code39Reader(false, true).decode(bitmap, hints);
        } catch (ReaderException e) {
            LOG.debug(
                    "The Code 39 symbol is no extended Code 39, keeping the standard reading ({})",
                    e.getClass().getSimpleName());
            return standard;
        }
    }

    static Decoded decoded(Result result, Set<BarcodeType> wanted) {
        BarcodeType type = BarcodeType.of(result.getBarcodeFormat());
        if (type == null) {
            throw new BarcodeConnectorException(
                    "The decoder returned the format %s, which was not asked for".formatted(result.getBarcodeFormat()));
        }
        String text = result.getText();
        if (type == BarcodeType.UPC_A && !wanted.contains(BarcodeType.UPC_A) && wanted.contains(BarcodeType.EAN_13)) {
            // ZXing reads an EAN-13 with a leading 0 as a UPC-A without it; the caller asked for EAN_13 only
            type = BarcodeType.EAN_13;
            text = "0" + text;
        }
        Map<ResultMetadataType, Object> metadata = result.getResultMetadata();
        Object symbology = metadata == null ? null : metadata.get(ResultMetadataType.SYMBOLOGY_IDENTIFIER);
        if (!(symbology instanceof String identifier && GS1_SYMBOLOGY.contains(identifier))) {
            return new Decoded(true, text, type, false, null, null);
        }
        // a GS1 DataMatrix carries its leading FNC1 as a group separator
        String encoded = !text.isEmpty() && text.charAt(0) == Gs1.GS ? text.substring(1) : text;
        List<Gs1.Element> elements;
        try {
            // always the encoded form: a text that starts with '(' is data read from an image, not human-readable GS1
            elements = Gs1.parseDecoded(encoded);
        } catch (BarcodeConnectorException e) {
            // the symbol is read: failing the job would repeat on every retry of the engine and end in an incident for
            // a label that will never parse; the process decides on gs1=false and gs1Error. The message names no
            // content.
            LOG.warn("A {} barcode declares GS1 element strings that cannot be parsed: {}", type, e.getMessage());
            return new Decoded(true, text, type, false, null, null, GS1_INVALID);
        }
        return new Decoded(true, encoded, type, true, Gs1.humanReadable(elements), Gs1.toMap(elements), null);
    }

    @Override
    public void close() {
        if (!closeStarted.compareAndSet(false, true)) {
            return;
        }
        closed = true;
        executor.shutdownNow();
        // wakes the callers that wait for a slot: they acquire a permit, see the closed flag and fail at once
        permits.release(Settings.CLOSE_WAKE_PERMITS);
    }

    // ---- input checks

    private static int dimension(String name, Integer requested, int fallback, int max) {
        if (requested == null) {
            return fallback;
        }
        if (requested < 1 || requested > max) {
            throw new BarcodeConnectorException("'%s' must be between 1 and %d pixels (max-image-%s), was %d"
                    .formatted(name, max, name, requested));
        }
        return requested;
    }

    private static int margin(EncodeRequest request) {
        if (request.margin() == null) {
            return request.type().defaultMargin();
        }
        if (request.margin() < 0 || request.margin() > MAX_MARGIN) {
            throw new BarcodeConnectorException(
                    "'margin' must be between 0 and %d modules, was %d".formatted(MAX_MARGIN, request.margin()));
        }
        return request.margin();
    }

    private static void errorCorrection(BarcodeType type, String value, Map<EncodeHintType, Object> hints) {
        switch (type) {
            case QR_CODE -> {
                String level = value == null ? "M" : value.trim().toUpperCase(Locale.ROOT);
                if (!List.of("L", "M", "Q", "H").contains(level)) {
                    throw new BarcodeConnectorException(
                            "'errorCorrection' of a QR_CODE must be L, M, Q or H, was '%s'".formatted(value));
                }
                hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.valueOf(level));
            }
            case PDF_417 -> {
                if (value != null) {
                    hints.put(EncodeHintType.ERROR_CORRECTION, integer(type, value, 0, 8));
                }
            }
            case AZTEC -> {
                if (value != null) {
                    hints.put(EncodeHintType.ERROR_CORRECTION, integer(type, value, 5, 95));
                }
            }
            default -> {
                if (value != null) {
                    throw new BarcodeConnectorException(
                            "'errorCorrection' is not an option of %s; QR_CODE, PDF_417 and AZTEC have it"
                                    .formatted(type));
                }
            }
        }
    }

    private static int integer(BarcodeType type, String value, int min, int max) {
        try {
            int parsed = Integer.parseInt(value.trim());
            if (parsed >= min && parsed <= max) {
                return parsed;
            }
        } catch (NumberFormatException e) {
            LOG.debug("errorCorrection '{}' of {} is not a number", value, type);
        }
        throw new BarcodeConnectorException(
                "'errorCorrection' of %s must be a number from %d to %d, was '%s'".formatted(type, min, max, value));
    }

    /** Validates the content for the format and returns what ZXing encodes; adds the hints the content needs. */
    private static String content(EncodeRequest request, Map<EncodeHintType, Object> hints) {
        String content = request.content();
        BarcodeType type = request.type();
        if (content == null || content.isEmpty()) {
            throw new BarcodeConnectorException("'content' is required and must not be empty");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new BarcodeConnectorException("'content' has %d characters, more than the limit of %d"
                    .formatted(content.length(), MAX_CONTENT_LENGTH));
        }
        if (request.gs1()) {
            if (!type.supportsGs1()) {
                throw new BarcodeConnectorException(
                        "'gs1' is not an option of %s; CODE_128, DATA_MATRIX and QR_CODE carry GS1 element strings"
                                .formatted(type));
            }
            List<Gs1.Element> elements = Gs1.parse(content);
            if (type == BarcodeType.CODE_128) {
                return CODE128_FNC1 + Gs1.encode(elements, CODE128_FNC1);
            }
            hints.put(EncodeHintType.GS1_FORMAT, Boolean.TRUE);
            String encoded = Gs1.encode(elements, Gs1.GS);
            return type == BarcodeType.QR_CODE ? escapeQrAlphanumericPercent(encoded) : encoded;
        }
        switch (type) {
            case CODE_128 -> requireAscii(type, content);
            case CODE_39 -> requireCode39(content);
            case EAN_13 -> requireDigits(type, content, 12);
            case EAN_8 -> requireDigits(type, content, 7);
            case UPC_A -> requireDigits(type, content, 11);
            default -> {
                if (!java.nio.charset.StandardCharsets.ISO_8859_1.newEncoder().canEncode(content)) {
                    // without it ZXing writes ISO-8859-1 and replaces every other character with '?'
                    hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
                    if (type == BarcodeType.PDF_417) {
                        // characters outside the Basic Multilingual Plane need the automatic ECI of the PDF417 encoder
                        hints.put(EncodeHintType.PDF417_AUTO_ECI, Boolean.TRUE);
                    }
                    if (type == BarcodeType.DATA_MATRIX) {
                        // the character set (an ECI) is honoured by the compacting Data Matrix encoder only
                        hints.put(EncodeHintType.DATA_MATRIX_COMPACT, Boolean.TRUE);
                    }
                }
            }
        }
        return content;
    }

    /** The characters of the QR Code alphanumeric mode. */
    private static final String QR_ALPHANUMERIC = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";

    /**
     * A QR Code reader reads a single '%' of alphanumeric-mode data as the GS separator once FNC1 is in effect, and
     * ZXing writes the content unchanged. When ZXing will choose alphanumeric mode (only characters of that alphabet,
     * at least one not a digit) the '%' of the data is doubled, so a reader returns it unchanged. Byte mode (a GS
     * between elements, lower case) and numeric mode never read '%' specially.
     */
    private static String escapeQrAlphanumericPercent(String content) {
        boolean hasNonDigit = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (QR_ALPHANUMERIC.indexOf(c) < 0) {
                return content;
            }
            hasNonDigit |= c < '0' || c > '9';
        }
        return hasNonDigit ? content.replace("%", "%%") : content;
    }

    /** The characters of the plain Code 39 alphabet. */
    private static final String CODE_39_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ -.$/+%";

    /** Code 39: the plain alphabet only, so that what is encoded is exactly what a reader returns. */
    private static void requireCode39(String content) {
        for (int i = 0; i < content.length(); i++) {
            if (CODE_39_ALPHABET.indexOf(content.charAt(i)) < 0) {
                throw new BarcodeConnectorException(
                        ("'content' has a character at position %d that CODE_39 cannot encode: only 0-9, A-Z (upper"
                                        + " case), space and - . $ / + %%; use CODE_128 for other characters")
                                .formatted(i));
            }
        }
    }

    private static void requireAscii(BarcodeType type, String content) {
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) > 127) {
                throw new BarcodeConnectorException(
                        "'content' has a character at position %d that %s cannot encode: only ASCII characters"
                                .formatted(i, type));
            }
        }
    }

    /** EAN and UPC: the digits without the check digit, or with a check digit that is verified. */
    private static void requireDigits(BarcodeType type, String content, int digits) {
        if ((content.length() != digits && content.length() != digits + 1)
                || !content.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new BarcodeConnectorException("'content' of %s must be %d digits, or %d digits with the check digit"
                    .formatted(type, digits, digits + 1));
        }
        if (content.length() == digits + 1) {
            int sum = 0;
            for (int i = 0; i < digits; i++) {
                int digit = content.charAt(digits - 1 - i) - '0';
                sum += i % 2 == 0 ? digit * 3 : digit;
            }
            int check = (10 - sum % 10) % 10;
            if (content.charAt(digits) - '0' != check) {
                throw new BarcodeConnectorException(
                        "'content' of %s has a wrong check digit: the last digit must be %d".formatted(type, check));
            }
        }
    }

    private void requireOpen() {
        if (closed) {
            throw new BarcodeConnectorException("The barcode service is closed");
        }
    }

    // ---- the bound on time and concurrency

    /** Runs the work on a worker thread under the operation timeout and the concurrency bound. */
    <T> T run(String what, Callable<T> work) {
        return run(what, () -> {}, work);
    }

    /**
     * As {@link #run(String, Callable)}; {@code onGiveUp} runs when the call gives up on a started operation, to make
     * the operation stop (an operation that ignores an interrupt, such as an image reader, is aborted this way).
     */
    <T> T run(String what, Runnable onGiveUp, Callable<T> work) {
        long timeout = settings.operationTimeoutMillis();
        long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeout);
        // the time left is computed from the elapsed time: "nanoTime() + timeout" overflows for a huge timeout
        long start = System.nanoTime();
        try {
            if (!permits.tryAcquire(timeout, TimeUnit.MILLISECONDS)) {
                throw new BarcodeConnectorException(
                        "No operation slot became free within %d ms: %d operations are running (max-concurrent-operations)"
                                .formatted(timeout, settings.maxConcurrentOperations()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BarcodeConnectorException("Waiting for an operation slot was interrupted", e);
        }
        if (closed) {
            permits.release();
            throw new BarcodeConnectorException("The barcode service is closed");
        }
        // The permit is released exactly once: by the task when it ends (an operation that ignores the cancellation
        // keeps its slot until then), or here when the call gives up before the task started, in which case the task
        // never runs. Whoever wins the claim does the release.
        AtomicBoolean claimed = new AtomicBoolean();
        Future<T> future;
        try {
            future = executor.submit(() -> {
                if (!claimed.compareAndSet(false, true)) {
                    throw new CancellationException("The call gave up before the operation started");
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
                throw new BarcodeConnectorException("The barcode service is closed", t);
            }
            // anything else (an OutOfMemoryError "unable to create native thread") is rethrown unchanged
            throw t;
        }
        try {
            long remaining = timeoutNanos - (System.nanoTime() - start);
            return future.get(Math.max(1, remaining), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            giveUp(future, claimed, onGiveUp, what, timeout);
            throw new BarcodeConnectorException(
                    "The %s took longer than the operation timeout of %d ms, waiting for a slot included (operation-timeout)"
                            .formatted(what, timeout));
        } catch (InterruptedException e) {
            giveUp(future, claimed, onGiveUp, what, timeout);
            Thread.currentThread().interrupt();
            throw new BarcodeConnectorException("The %s was interrupted".formatted(what), e);
        } catch (ExecutionException e) {
            throw failed(what, e.getCause());
        }
    }

    /** Cancels the task and, when it never started, gives its permit back. */
    private void giveUp(Future<?> future, AtomicBoolean claimed, Runnable onGiveUp, String what, long timeout) {
        // cancel() is true only when the task had not completed: a started operation that is still running
        boolean cancelled = future.cancel(true);
        try {
            onGiveUp.run();
        } catch (RuntimeException e) {
            LOG.warn("The {} could not be told to stop ({})", what, e.getClass().getSimpleName());
        }
        if (claimed.compareAndSet(false, true)) {
            permits.release();
        } else if (cancelled) {
            if (closed) {
                LOG.warn(
                        "The {} gave up after {} ms but had already started and keeps its operation slot until it ends:"
                                + " the service is closing",
                        what,
                        timeout);
            } else {
                LOG.warn(
                        "The {} gave up after {} ms but had already started and keeps its operation slot until it ends:"
                                + " {} of {} operation slots are free (max-concurrent-operations)",
                        what,
                        timeout,
                        permits.availablePermits(),
                        settings.maxConcurrentOperations());
            }
        }
    }

    /**
     * The exception for a task that failed. A {@code StackOverflowError} or an {@code OutOfMemoryError} is what a
     * hostile image does to a decoder: the worker thread has unwound and released what it held, so it fails this call
     * like any other limit, with the error as the cause. Any other {@link Error} (a {@code LinkageError} of a broken
     * class path, an {@code AssertionError}) says the JVM or the installation is unsound and is rethrown as it is.
     */
    private static RuntimeException failed(String what, Throwable cause) {
        if (cause instanceof BarcodeConnectorException operation) {
            return operation;
        }
        if (cause instanceof StackOverflowError) {
            return BarcodeConnectorException.classified("The " + what + " ran out of stack", cause);
        }
        if (cause instanceof OutOfMemoryError) {
            return BarcodeConnectorException.classified(
                    "The " + what + " ran out of heap: lower max-image-pixels, max-image-width/height or"
                            + " max-concurrent-operations",
                    cause);
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return BarcodeConnectorException.libraryFailure("The " + what + " failed", cause);
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * Reads CSV and XLSX documents into lists of maps and writes lists of maps as documents. Thread-safe: it holds the
 * {@link Settings} and, for the reads, a bounded pool of daemon parse threads. Every read runs on one of those threads
 * under a deadline (the parse timeout) and a bound on concurrent reads (the parse slots), so a hostile or pathological
 * document can neither hold the calling engine thread for longer than the timeout nor run more than
 * {@code maxConcurrentParses} reads at once. {@link #close()} stops the threads.
 *
 * <p>Reading: the first non-blank row is the header row (unless the request says otherwise), blank rows are skipped,
 * empty cells and fields are {@code null}, a row may be shorter than the header but a value beyond the header fails.
 * Every row is a {@link LinkedHashMap} in column order. Nothing is truncated or defaulted: a cell that does not fit its
 * column type, an unknown header named in a mapping or a limit that is exceeded fails with a
 * {@link SpreadsheetOperationException} that names row and column, never the cell value.
 */
public final class SpreadsheetService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SpreadsheetService.class);

    /** The permits close() adds so that every caller waiting for a slot wakes up. */
    private static final int WAKE_WAITERS = 1_000_000;

    private static final String ESCAPE_NOTE = " once the apostrophe of escapeFormulas is added";

    private final Settings settings;
    private final Semaphore permits;
    private final ExecutorService executor;
    private final Runnable parseStep;
    private volatile boolean closed;
    private final AtomicBoolean closing = new AtomicBoolean();

    public SpreadsheetService(Settings settings) {
        this(settings, parseThreads(), () -> {});
    }

    /**
     * A service with the given executor of the parse threads and a step that runs on the parse thread before every
     * read; for tests.
     */
    SpreadsheetService(Settings settings, ExecutorService executor, Runnable parseStep) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.permits = new Semaphore(settings.maxConcurrentParses());
        this.executor = Objects.requireNonNull(executor, "executor");
        this.parseStep = Objects.requireNonNull(parseStep, "parseStep");
    }

    /** Daemon threads without a core: the semaphore bounds the running parses (a pooled thread can briefly outlive its permit), an idle one ends after 30 seconds. */
    private static ExecutorService parseThreads() {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(0, Integer.MAX_VALUE, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread thread = new Thread(r, "spreadsheet-parse-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The parse slots that are free right now; for tests. */
    int availableParseSlots() {
        return permits.availablePermits();
    }

    /**
     * Stops the parse threads: every operation after this fails with "The spreadsheet service is closed". Only the
     * first call does anything (the wake-up permits are released once, so repeated calls cannot overflow the
     * semaphore); later calls return at once.
     */
    @Override
    public void close() {
        if (!closing.compareAndSet(false, true)) {
            return;
        }
        closed = true;
        executor.shutdownNow();
        // wakes the callers that wait for a slot: they acquire, see the closed flag and fail
        permits.release(WAKE_WAITERS);
    }

    public static SpreadsheetService withDefaults() {
        return new SpreadsheetService(Settings.defaults());
    }

    public Settings settings() {
        return settings;
    }

    /**
     * What to read.
     *
     * @param format the document format
     * @param hasHeader whether the first non-blank row names the columns
     * @param headers the column names when {@code hasHeader} is false; {@code null} names them A, B, C, ...
     * @param headerMapping header in the file to key in the result map; headers without an entry keep their name
     * @param columnTypes header in the file to column type; columns without an entry keep the natural type of the cell
     * @param charset the charset of a CSV document
     * @param delimiter the delimiter of a CSV document
     * @param sheet the sheet of an XLSX document; {@code null} reads the first one
     * @param dateFormat the {@link DateTimeFormatter} pattern of {@code DATE}/{@code DATETIME} text; {@code null} for
     *     ISO-8601
     * @param decimalSeparator {@code '.'} or {@code ','} for number text
     * @param locale the locale of the month and day names of a {@code dateFormat} pattern; {@link Locale#ENGLISH} by
     *     default, never the locale of the JVM
     */
    public record ReadRequest(
            Format format,
            boolean hasHeader,
            List<String> headers,
            Map<String, String> headerMapping,
            Map<String, ColumnType> columnTypes,
            Charset charset,
            char delimiter,
            String sheet,
            String dateFormat,
            char decimalSeparator,
            Locale locale) {

        public ReadRequest {
            Objects.requireNonNull(locale, "locale");
        }

        /** The request with the locale {@link Locale#ENGLISH}. */
        public ReadRequest(
                Format format,
                boolean hasHeader,
                List<String> headers,
                Map<String, String> headerMapping,
                Map<String, ColumnType> columnTypes,
                Charset charset,
                char delimiter,
                String sheet,
                String dateFormat,
                char decimalSeparator) {
            this(
                    format,
                    hasHeader,
                    headers,
                    headerMapping,
                    columnTypes,
                    charset,
                    delimiter,
                    sheet,
                    dateFormat,
                    decimalSeparator,
                    Locale.ENGLISH);
        }

        /** The request for a document with a header row, UTF-8, comma and natural cell types. */
        public static ReadRequest of(Format format) {
            return new ReadRequest(
                    format, true, null, Map.of(), Map.of(), StandardCharsets.UTF_8, ',', null, null, '.');
        }
    }

    /**
     * The rows read.
     *
     * @param rows one map per data row, keys in column order
     * @param headers the keys, in column order
     * @param sheet the name of the sheet read; empty for CSV
     */
    public record ReadResult(List<Map<String, Object>> rows, List<String> headers, Optional<String> sheet) {}

    /**
     * What to write.
     *
     * @param format the document format
     * @param rows maps from column key to value
     * @param columns the keys to write, in order; {@code null} writes every key found, in order of first appearance
     * @param headerMapping key to header text; keys without an entry are written as they are
     * @param writeHeader whether to write a header row
     * @param charset the charset of a CSV document
     * @param byteOrderMark whether a UTF-8 CSV document starts with a byte order mark (Excel needs it for non-ASCII)
     * @param delimiter the delimiter of a CSV document
     * @param sheet the sheet name of an XLSX document
     * @param escapeFormulas whether CSV text starting with {@code =}, {@code +}, {@code -}, {@code @}, tab or carriage
     *     return gets a leading apostrophe, which keeps spreadsheet applications from running it as a formula. It
     *     applies to CSV only: an XLSX text cell is never evaluated, so the text is written as it is
     */
    public record WriteRequest(
            Format format,
            Collection<? extends Map<?, ?>> rows,
            List<String> columns,
            Map<String, String> headerMapping,
            boolean writeHeader,
            Charset charset,
            boolean byteOrderMark,
            char delimiter,
            String sheet,
            boolean escapeFormulas) {

        /** The request for a header row, UTF-8 without byte order mark, comma, sheet {@code Sheet1}. */
        public static WriteRequest of(Format format, Collection<? extends Map<?, ?>> rows) {
            return new WriteRequest(
                    format, rows, null, Map.of(), true, StandardCharsets.UTF_8, false, ',', "Sheet1", false);
        }
    }

    /** A written document. */
    public record Document(byte[] bytes, int rows) {}

    /**
     * Reads a document.
     *
     * @throws SpreadsheetOperationException for an unreadable document, a mapping or column type that does not match
     *     the header, a cell that does not fit its type, an exceeded limit, a read that takes longer than the parse
     *     timeout or no free parse slot within the parse timeout
     */
    public ReadResult read(byte[] bytes, ReadRequest request) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > settings.maxDocumentBytes()) {
            throw new SpreadsheetOperationException(
                    "The document is larger than the limit of %d bytes (maxDocumentBytes)"
                            .formatted(settings.maxDocumentBytes()));
        }
        return run(() -> {
            parseStep.run();
            return parse(bytes, request);
        });
    }

    private ReadResult parse(byte[] bytes, ReadRequest request) {
        List<RawRow> raw;
        Optional<String> sheet = Optional.empty();
        switch (request.format()) {
            case CSV -> raw = CsvCodec.read(bytes, request.charset(), request.delimiter(), settings);
            case XLSX -> {
                XlsxCodec.Table table = XlsxCodec.read(bytes, request.sheet(), settings);
                raw = table.rows();
                sheet = Optional.of(table.sheet());
            }
            default -> throw new IllegalStateException("unhandled format " + request.format());
        }
        return assemble(raw, request, sheet);
    }

    /** Runs the read on a parse thread under the parse timeout and the concurrency bound. */
    private <T> T run(Callable<T> work) {
        long timeout = settings.parseTimeoutMillis();
        // One budget for the slot wait and the read together. The remaining time is computed from the elapsed time,
        // never as nanoTime() + timeout, which overflows for a huge timeout and would time every call out at once.
        long budget = TimeUnit.MILLISECONDS.toNanos(timeout);
        long start = System.nanoTime();
        try {
            if (!permits.tryAcquire(timeout, TimeUnit.MILLISECONDS)) {
                throw new SpreadsheetOperationException(
                        ("No parse slot became free within %d ms: %d parses are running (max-concurrent-parses)")
                                .formatted(timeout, settings.maxConcurrentParses()));
            }
            if (closed) {
                // close() released permits to wake the waiters, or the call came after close()
                permits.release();
                throw new SpreadsheetOperationException("The spreadsheet service is closed");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SpreadsheetOperationException("Waiting for a parse slot was interrupted", e);
        }
        // The permit is released exactly once: by the task when it ends (a read that ignores the cancellation keeps
        // its slot until then), or here when the call gives up before the task started, in which case the task never
        // runs. Whoever wins the claim does the release.
        AtomicBoolean claimed = new AtomicBoolean();
        Future<T> future;
        try {
            future = executor.submit(() -> {
                if (!claimed.compareAndSet(false, true)) {
                    throw new CancellationException("The call gave up before the read started");
                }
                try {
                    return work.call();
                } finally {
                    permits.release();
                }
            });
        } catch (RejectedExecutionException e) {
            releaseUnlessClaimed(claimed);
            throw new SpreadsheetOperationException("The spreadsheet service is closed", e);
        } catch (RuntimeException | Error e) {
            // for example "unable to create native thread": the permit must not leak, and the failure is rethrown
            // unchanged (an Error is never wrapped)
            releaseUnlessClaimed(claimed);
            throw e;
        }
        try {
            long remaining = Math.max(1, budget - (System.nanoTime() - start));
            return future.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            giveUp(future, claimed, "timeout of " + timeout + " ms");
            throw new SpreadsheetOperationException(
                    ("The read of 'document' took longer than the parse timeout of %d ms, waiting for a slot"
                                    + " included (parse-timeout)")
                            .formatted(timeout));
        } catch (InterruptedException e) {
            giveUp(future, claimed, "interrupt of the calling thread");
            Thread.currentThread().interrupt();
            throw new SpreadsheetOperationException("The read was interrupted", e);
        } catch (ExecutionException e) {
            throw failed(e.getCause(), closed);
        }
    }

    private void releaseUnlessClaimed(AtomicBoolean claimed) {
        if (claimed.compareAndSet(false, true)) {
            permits.release();
        }
    }

    /**
     * Cancels the task and, when it never started, gives its permit back. When the read had already started, it
     * keeps its slot until it ends, which is logged, so that slot exhaustion can be diagnosed.
     */
    void giveUp(Future<?> future, AtomicBoolean claimed, String reason) {
        boolean running = future.cancel(true);
        if (claimed.compareAndSet(false, true)) {
            permits.release();
        } else if (running) {
            // the claim was lost and the task was not done yet: it really keeps running and holds its slot
            if (closed) {
                // close() inflated the permit count to wake the waiters: it says nothing about the slots
                LOG.warn(
                        "A read was given up ({}) after it had started and keeps its parse slot until it ends;"
                                + " the service is closing",
                        reason);
            } else {
                LOG.warn(
                        "A read was given up ({}) after it had started and keeps its parse slot until it ends;"
                                + " {} of {} parse slots are free (max-concurrent-parses)",
                        reason,
                        permits.availablePermits(),
                        settings.maxConcurrentParses());
            }
        }
    }

    /**
     * The exception for a task that failed. A {@code StackOverflowError} or an {@code OutOfMemoryError} is what a
     * hostile workbook does to a parser: the parse thread has unwound and released what it held, so it fails this call
     * like any other limit, with the error as the cause (class name and frames only). Any other {@link Error} says the
     * JVM or the installation is unsound and is rethrown as it is.
     *
     * <p>A {@link RuntimeException} is returned as it is, not wrapped: the codecs fail with a
     * {@link SpreadsheetOperationException} whose message names row and column and that callers (and the stored
     * incident) rely on, and any other runtime exception of a read propagated unwrapped before the reads ran on parse
     * threads, so its type is kept for callers that catch it. A read that was cancelled because the service was
     * closed says so instead of naming the parse timeout.
     */
    static RuntimeException failed(Throwable cause, boolean serviceClosed) {
        if (cause instanceof Cancellation.Cancelled && serviceClosed) {
            return new SpreadsheetOperationException("The read was cancelled (the service was closed)", cause);
        }
        if (cause instanceof RuntimeException runtime) {
            return runtime;
        }
        if (cause instanceof StackOverflowError) {
            return new SpreadsheetOperationException(
                    "The document is nested too deeply to be read (the read ran out of stack)",
                    new SpreadsheetOperationException.LibraryFailure(cause));
        }
        if (cause instanceof OutOfMemoryError) {
            return new SpreadsheetOperationException(
                    "The document needs more memory than the JVM has (the read ran out of heap): lower"
                            + " max-uncompressed-size, max-cells or max-concurrent-parses",
                    new SpreadsheetOperationException.LibraryFailure(cause));
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return SpreadsheetOperationException.libraryFailure("The read failed", cause);
    }

    private ReadResult assemble(List<RawRow> raw, ReadRequest request, Optional<String> sheet) {
        List<String> source;
        int first = 0;
        if (request.hasHeader()) {
            if (raw.isEmpty()) {
                throw new SpreadsheetOperationException("The document has no header row (it has no non-blank row)");
            }
            source = headerNames(raw.get(0));
            first = 1;
        } else if (request.headers() != null) {
            source = new ArrayList<>(request.headers());
            requireDistinctNonBlank(source, "Parameter 'headers'");
        } else {
            int width = 0;
            for (RawRow row : raw) {
                for (int c = row.cells().size() - 1; c >= width; c--) {
                    if (row.cells().get(c) != null) {
                        width = c + 1;
                        break;
                    }
                }
            }
            source = new ArrayList<>();
            for (int c = 0; c < width; c++) {
                source.add(Columns.letters(c));
            }
        }
        if (raw.size() - first > settings.maxRows()) {
            throw new SpreadsheetOperationException(
                    "The document has more than %d rows (maxRows)".formatted(settings.maxRows()));
        }
        if (source.size() > settings.maxColumns()) {
            throw new SpreadsheetOperationException(
                    "The header has more than %d columns (maxColumns)".formatted(settings.maxColumns()));
        }
        // every row becomes a map with one entry per column, also for the cells that are empty
        if ((long) (raw.size() - first) * source.size() > settings.maxCells()) {
            throw new SpreadsheetOperationException(
                    "The document has more than %d cells (maxCells)".formatted(settings.maxCells()));
        }

        Set<String> known = new HashSet<>(source);
        List<String> keys = new ArrayList<>();
        for (String header : source) {
            keys.add(request.headerMapping().getOrDefault(header, header));
        }
        for (String mapped : request.headerMapping().keySet()) {
            if (!known.contains(mapped)) {
                throw new SpreadsheetOperationException(
                        "Parameter 'headerMapping' names the header '%s', which the document does not have; its headers: %s"
                                .formatted(
                                        mapped,
                                        source.stream().map(Columns::safeHeader).toList()));
            }
        }
        for (String type : request.columnTypes().keySet()) {
            if (!known.contains(type)) {
                throw new SpreadsheetOperationException(
                        "Parameter 'columnTypes' names the header '%s', which the document does not have; its headers: %s"
                                .formatted(
                                        type,
                                        source.stream().map(Columns::safeHeader).toList()));
            }
        }
        requireDistinctNonBlank(keys, "The mapped headers");
        ColumnType[] types = new ColumnType[source.size()];
        for (int c = 0; c < types.length; c++) {
            types[c] = request.columnTypes().get(source.get(c));
        }

        CellConverter converter =
                new CellConverter(dateFormat(request.dateFormat(), request.locale()), request.decimalSeparator());
        List<Map<String, Object>> rows = new ArrayList<>(raw.size() - first);
        for (RawRow row : raw.subList(first, raw.size())) {
            Cancellation.check(Cancellation.ASSEMBLE_ROWS);
            Map<String, Object> map = new LinkedHashMap<>();
            List<Object> cells = row.cells();
            for (int c = 0; c < source.size(); c++) {
                Object cell = c < cells.size() ? cells.get(c) : null;
                try {
                    map.put(keys.get(c), converter.convert(cell, types[c]));
                } catch (CellConverter.ConversionException e) {
                    throw new SpreadsheetOperationException("Row %d, %s: the value %s%s"
                            .formatted(
                                    row.number(),
                                    Columns.describe(c, source.get(c)),
                                    e.getMessage(),
                                    types[c] == null ? "" : " (column type " + types[c] + ")"));
                }
            }
            for (int c = source.size(); c < cells.size(); c++) {
                if (cells.get(c) != null) {
                    throw new SpreadsheetOperationException("Row %d has a value in column %s, which has no header"
                            .formatted(row.number(), Columns.letters(c)));
                }
            }
            rows.add(map);
        }
        return new ReadResult(rows, List.copyOf(keys), sheet);
    }

    private static List<String> headerNames(RawRow row) {
        List<Object> cells = new ArrayList<>(row.cells());
        while (!cells.isEmpty() && (cells.get(cells.size() - 1) == null || isBlank(cells.get(cells.size() - 1)))) {
            cells.remove(cells.size() - 1);
        }
        List<String> names = new ArrayList<>();
        for (int c = 0; c < cells.size(); c++) {
            Object cell = cells.get(c);
            String name =
                    cell == null ? "" : cell instanceof RawRow.Formatted formatted ? formatted.text() : cell.toString();
            if (name.isBlank()) {
                throw new SpreadsheetOperationException("The header row (row %d) has an empty header in column %s"
                        .formatted(row.number(), Columns.letters(c)));
            }
            names.add(name.strip());
        }
        List<String> duplicates = duplicates(names);
        if (!duplicates.isEmpty()) {
            throw new SpreadsheetOperationException("The header row (row %d) has %d duplicate header(s): the columns %s"
                    .formatted(row.number(), duplicates.size(), duplicateColumns(names)));
        }
        return names;
    }

    private static boolean isBlank(Object cell) {
        return cell instanceof String text && text.isBlank();
    }

    private static List<String> duplicates(List<String> names) {
        Set<String> seen = new HashSet<>();
        List<String> duplicates = new ArrayList<>();
        for (String name : names) {
            if (!seen.add(name)) {
                duplicates.add(name);
            }
        }
        return duplicates;
    }

    private static List<String> duplicateColumns(List<String> names) {
        Set<String> seen = new HashSet<>();
        List<String> columns = new ArrayList<>();
        for (int c = 0; c < names.size(); c++) {
            if (!seen.add(names.get(c))) {
                columns.add(Columns.letters(c));
            }
        }
        return columns;
    }

    private static void requireDistinctNonBlank(List<String> names, String what) {
        for (String name : names) {
            if (name == null || name.isBlank()) {
                throw new SpreadsheetOperationException(what + " must not contain an empty name");
            }
        }
        if (!duplicates(names).isEmpty()) {
            throw new SpreadsheetOperationException(
                    what + " must be distinct, but " + duplicateColumns(names).size()
                            + " name(s) occur more than once (columns " + duplicateColumns(names) + ")");
        }
    }

    /**
     * The formatter of a {@code dateFormat} pattern: strict, so that a date that does not exist (31.02.2024) fails
     * instead of being moved to the last day of the month, and with an explicit locale. {@code y} (year of era) is read
     * as {@code u} (year), because the strict resolver needs an era for {@code y} and no pattern of a plain date has
     * one.
     */
    private static DateTimeFormatter dateFormat(String pattern, Locale locale) {
        if (pattern == null) {
            return null;
        }
        StringBuilder strict = new StringBuilder(pattern.length());
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            }
            strict.append(!quoted && c == 'y' ? 'u' : c);
        }
        try {
            return DateTimeFormatter.ofPattern(strict.toString(), locale).withResolverStyle(ResolverStyle.STRICT);
        } catch (IllegalArgumentException e) {
            throw new SpreadsheetOperationException("Parameter 'dateFormat' is not a valid date-time pattern", e);
        }
    }

    /**
     * Writes a document.
     *
     * @throws SpreadsheetOperationException for a row that is not a map, a value of an unsupported type, a key list
     *     that does not match, an unencodable character, an exceeded limit or a closed service
     */
    public Document write(WriteRequest request) {
        if (closed) {
            throw new SpreadsheetOperationException("The spreadsheet service is closed");
        }
        Collection<? extends Map<?, ?>> rows = Objects.requireNonNull(request.rows(), "rows");
        if (rows.size() > settings.maxRows()) {
            throw new SpreadsheetOperationException(
                    "There are more than %d rows to write (maxRows)".formatted(settings.maxRows()));
        }
        List<String> columns = columns(request, rows);
        if (columns.isEmpty()) {
            throw new SpreadsheetOperationException(
                    "There is no column to write: pass 'columns' or at least one row with at least one key");
        }
        if (columns.size() > settings.maxColumns()) {
            throw new SpreadsheetOperationException(
                    "There are more than %d columns to write (maxColumns)".formatted(settings.maxColumns()));
        }
        if ((rows.size() + (request.writeHeader() ? 1L : 0L)) * columns.size() > settings.maxCells()) {
            throw new SpreadsheetOperationException(
                    "There are more than %d cells to write (maxCells)".formatted(settings.maxCells()));
        }
        for (String key : request.headerMapping().keySet()) {
            if (!columns.contains(key)) {
                throw new SpreadsheetOperationException(
                        "Parameter 'headerMapping' names the key '%s', which is not a written column".formatted(key));
            }
        }
        List<String> headers = new ArrayList<>();
        for (String key : columns) {
            headers.add(request.headerMapping().getOrDefault(key, key));
        }
        requireDistinctNonBlank(headers, "The header texts");

        boolean xlsx = request.format() == Format.XLSX;
        List<List<Object>> table = new ArrayList<>(rows.size() + 1);
        if (request.writeHeader()) {
            List<Object> headerRow = new ArrayList<>(headers.size());
            for (int c = 0; c < headers.size(); c++) {
                String header = escaped(headers.get(c), request);
                if (header.length() > settings.maxCellLength()) {
                    throw new SpreadsheetOperationException(
                            "The header of column %s has more than %d characters (maxCellLength)%s"
                                    .formatted(
                                            Columns.letters(c),
                                            settings.maxCellLength(),
                                            header.length() == headers.get(c).length() ? "" : ESCAPE_NOTE));
                }
                headerRow.add(header);
            }
            table.add(headerRow);
        }
        int rowNumber = 0;
        for (Map<?, ?> row : rows) {
            rowNumber++;
            List<Object> cells = new ArrayList<>(columns.size());
            for (int c = 0; c < columns.size(); c++) {
                Object value = row.get(columns.get(c));
                try {
                    cells.add(normalize(value, xlsx, request));
                } catch (CellConverter.ConversionException e) {
                    throw new SpreadsheetOperationException("Row %d of 'rows', %s: the value %s"
                            .formatted(rowNumber, Columns.describe(c, columns.get(c)), e.getMessage()));
                }
            }
            table.add(cells);
        }

        byte[] bytes;
        if (xlsx) {
            bytes = XlsxCodec.write(request.sheet(), table, request.writeHeader());
        } else {
            List<List<String>> text = new ArrayList<>(table.size());
            for (List<Object> row : table) {
                List<String> cells = new ArrayList<>(row.size());
                for (Object value : row) {
                    cells.add(value == null ? null : csvText(value));
                }
                text.add(cells);
            }
            bytes = CsvCodec.write(text, request.charset(), request.byteOrderMark(), request.delimiter());
        }
        if (bytes.length > settings.maxDocumentBytes()) {
            throw new SpreadsheetOperationException(
                    "The written document is larger than the limit of %d bytes (maxDocumentBytes)"
                            .formatted(settings.maxDocumentBytes()));
        }
        return new Document(bytes, rows.size());
    }

    private static List<String> columns(WriteRequest request, Collection<? extends Map<?, ?>> rows) {
        if (request.columns() != null) {
            List<String> columns = List.copyOf(request.columns());
            requireDistinctNonBlank(columns, "Parameter 'columns'");
            return columns;
        }
        Set<String> keys = new LinkedHashSet<>();
        int index = 0;
        for (Map<?, ?> row : rows) {
            index++;
            for (Object key : row.keySet()) {
                if (!(key instanceof String name)) {
                    throw new SpreadsheetOperationException(
                            "Row %d of 'rows' has a key that is not a string".formatted(index));
                }
                keys.add(name);
            }
        }
        return new ArrayList<>(keys);
    }

    /** Checks and normalizes a value to null, String, Boolean, BigDecimal or a java.time type. */
    private Object normalize(Object value, boolean xlsx, WriteRequest request) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence text) {
            // the limit applies to what is written: the apostrophe of escapeFormulas counts
            String written = escaped(text.toString(), request);
            if (written.length() > settings.maxCellLength()) {
                throw new CellConverter.ConversionException("has more than %d characters (maxCellLength)%s"
                        .formatted(settings.maxCellLength(), written.length() == text.length() ? "" : ESCAPE_NOTE));
            }
            return written;
        }
        if (value instanceof Boolean) {
            return value;
        }
        BigDecimal number = null;
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            number = BigDecimal.valueOf(((Number) value).longValue());
        } else if (value instanceof BigInteger integer) {
            number = new BigDecimal(integer);
        } else if (value instanceof BigDecimal decimal) {
            number = decimal;
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (!Double.isFinite(d)) {
                throw new CellConverter.ConversionException("is not a finite number");
            }
            number = value instanceof Float f ? new BigDecimal(Float.toString(f)) : BigDecimal.valueOf(d);
        }
        if (number != null) {
            if (Math.abs(number.scale()) > 1_000 || number.precision() - number.scale() > 1_000) {
                throw new CellConverter.ConversionException("is a number out of range");
            }
            if (xlsx && !XlsxCodec.holdsExactly(number)) {
                throw new CellConverter.ConversionException(
                        "is a number that an XLSX number cell cannot hold exactly (about 15 significant digits); pass it as text");
            }
            return number;
        }
        Object temporal = temporal(value);
        if (temporal instanceof LocalDate
                || temporal instanceof LocalDateTime
                || temporal instanceof Instant
                || temporal instanceof OffsetDateTime
                || temporal instanceof ZonedDateTime) {
            if (xlsx) {
                LocalDateTime local =
                        temporal instanceof LocalDate date ? date.atStartOfDay() : XlsxCodec.utc(temporal);
                if (!XlsxCodec.representable(local)) {
                    throw new CellConverter.ConversionException(
                            "is a date before 1 March 1900, which Excel's 1900 date system does not represent reliably");
                }
            }
            return temporal;
        }
        throw new CellConverter.ConversionException(
                "has the unsupported type " + value.getClass().getName());
    }

    /**
     * The java.time value of a legacy date. {@code java.sql.Date} and {@code java.sql.Time} throw from
     * {@code toInstant()}, so they are converted by their own methods: a SQL date is a calendar date, a SQL time has no
     * date and is not supported.
     */
    private static Object temporal(Object value) {
        if (value instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        if (value instanceof java.sql.Time) {
            throw new CellConverter.ConversionException(
                    "is a java.sql.Time, which has no date; pass it as text or as a date-time");
        }
        if (value instanceof Date date) {
            return date.toInstant();
        }
        return value;
    }

    private static String escaped(String text, WriteRequest request) {
        if (request.escapeFormulas()
                && request.format() == Format.CSV
                && !text.isEmpty()
                && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            return "'" + text;
        }
        return text;
    }

    private static String csvText(Object value) {
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof Boolean flag) {
            return flag.toString();
        }
        if (value instanceof BigDecimal number) {
            return number.toPlainString();
        }
        if (value instanceof LocalDate date) {
            return DateTimeFormatter.ISO_LOCAL_DATE.format(date);
        }
        if (value instanceof LocalDateTime dateTime) {
            return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(dateTime);
        }
        if (value instanceof Instant instant) {
            return DateTimeFormatter.ISO_INSTANT.format(instant);
        }
        if (value instanceof OffsetDateTime offset) {
            return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(offset);
        }
        if (value instanceof ZonedDateTime zoned) {
            return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(zoned);
        }
        throw new IllegalStateException("not normalized: " + value.getClass().getName());
    }
}

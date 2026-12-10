/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import io.github.kthoms.operaton.plugin.auditexport.internal.CursorStore;
import io.github.kthoms.operaton.plugin.auditexport.internal.ExportState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.authorization.Groups;
import org.operaton.bpm.engine.history.UserOperationLogEntry;
import org.operaton.bpm.engine.history.UserOperationLogQuery;
import org.operaton.bpm.engine.impl.identity.Authentication;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One export cycle. Rows newer than the watermark are read in (timestamp, id) order, handed to the sink in batches, and
 * the watermark moves after each batch the sink accepted (at least once: a crash between send and write sends the batch
 * again).
 *
 * <p>A row's timestamp is taken when the operation is logged, its visibility starts at commit; a transaction that runs
 * long after logging (a task completion followed by a synchronous continuation), a caller's outer transaction, or a node
 * whose clock is behind make a row appear behind the watermark. Each cycle therefore re-checks the window of
 * {@code 2 x overlap} behind the watermark, slice by slice, against the row counts recorded in the {@link ExportState}.
 * A row found there that was not exported is exported now; when its timestamp is more than {@code overlap} behind the
 * watermark it is also reported as a gap (ERROR, statistic, gap event to the receiver), because rows later than
 * {@code 2 x overlap} could no longer be exported. The ids of the rows of each slice are kept in memory, so a late row is told
 * apart exactly; after a restart they are unknown and a slice whose count changed is sent again whole (duplicates with
 * the same dedupe key).
 *
 * <p>Before the window lies the audit horizon ({@code auditHorizon}): the exporter keeps, per horizon slice, how many
 * rows it accounted for (exported, or counted when the slice was measured) and compares them with a {@code count}
 * query per horizon slice in every cycle, over the {@code TIMESTAMP_} range. A slice whose count grew holds rows that
 * committed after they had left the re-check window; they were not exported, and the exporter reports them (ERROR,
 * statistics {@code gapRows} and {@code missedRows}, a gap event naming the time range and the number of rows). A count
 * that fell is a removal ({@code HistoryService.deleteUserOperationLogEntry} or the removal-time history cleanup) and is
 * taken as the new count. Methods are synchronized: a cycle started by hand waits for a running one.
 *
 * <p>Every read and every cursor write runs in a command of its own on the engine's requires-new executor, so a cycle
 * started by hand inside a caller's transaction sees committed rows only and its cursor write does not roll back with
 * the caller.
 */
final class AuditExporter {

    private static final Logger LOG = LoggerFactory.getLogger(AuditExporter.class);
    /** Largest page the exporter will read when a single millisecond holds more rows than the batch size. */
    private static final int MAX_PAGE = 1_000_000;
    /** Slices per overlap; the re-check window ({@code 2 x overlap}) spans twice as many plus one. */
    static final int SLICES_PER_OVERLAP = 10;
    /** Entity type of the gap events the exporter sends itself. */
    static final String GAP_ENTITY_TYPE = "AuditExport";
    /** Operation type of the gap event for rows that were found too late to be exported. */
    static final String MISSED_OPERATION_TYPE = "LateRowsNotExported";
    /** Slices of the audit horizon; each is compared on its own when the total count changed. */
    static final int HORIZON_SLICES = 8;

    /** Settings of the exporter; validated by the plugin. */
    record Options(
            String cursorName,
            boolean startAtOldest,
            int batchSize,
            long commitLagMillis,
            long overlapMillis,
            long auditHorizonMillis,
            Set<String> entityTypes,
            Set<String> categories,
            boolean includeValues,
            String exporterUserId) {

        long sliceMillis() {
            return Math.max(1, (overlapMillis + SLICES_PER_OVERLAP - 1) / SLICES_PER_OVERLAP);
        }

        /**
         * About an eighth of the horizon, a whole number of re-check slices: a re-check slice leaving the window falls into
         * exactly one horizon slice.
         */
        long horizonSliceMillis() {
            long perSlice = Math.max(1, (auditHorizonMillis + HORIZON_SLICES - 1) / HORIZON_SLICES);
            long slice = sliceMillis();
            return ((perSlice + slice - 1) / slice) * slice;
        }
    }

    private static final Comparator<UserOperationLogEntry> BY_TIME_AND_ID = Comparator.comparingLong(
                    (UserOperationLogEntry e) -> e.getTimestamp().getTime())
            .thenComparing(UserOperationLogEntry::getId);

    private final ProcessEngine engine;
    private final Options options;
    private final AuditSink sink;
    private final CursorStore store;
    private final ExportStatistics statistics;
    /** The engine's requires-new command executor: each read sees committed rows only. */
    private final CommandExecutor reads;
    /** Ids of the rows of a slice up to the watermark, for slices this exporter has read whole; absent: unknown. */
    private final Map<Long, Set<String>> seen = new HashMap<>();

    private volatile boolean stopped;

    AuditExporter(
            ProcessEngine engine,
            Options options,
            AuditSink sink,
            CursorStore store,
            ExportStatistics statistics,
            CommandExecutor reads) {
        this.engine = engine;
        this.reads = reads;
        this.options = options;
        this.sink = sink;
        this.store = store;
        this.statistics = statistics;
    }

    void stop() {
        stopped = true;
    }

    /**
     * Creates the state on the first start: at "now", or before the oldest row. The rows already in the re-check window
     * count as handled, so a start at "now" does not send them; a row of a transaction still open at the start that
     * commits later is found by the re-check. Never changes an existing state.
     */
    synchronized void initialize() {
        asExporter(() -> {
            Optional<ExportState> existing = store.load();
            if (existing.isPresent()) {
                statistics.cursorKnown(existing.get().serialize());
                LOG.info("audit-export: resuming after {} ({})", existing.get().serialize(), store.propertyName());
                return null;
            }
            long watermark =
                    options.startAtOldest() ? 0 : ClockUtil.getCurrentTime().getTime();
            ExportState state = new ExportState(watermark, options.sliceMillis(), Map.of());
            Map<Long, Set<String>> read = new HashMap<>();
            for (long s = firstSlice(state); s <= state.slice(watermark); s++) {
                List<UserOperationLogEntry> rows = readSlice(state, s);
                state = state.withCount(s, rows.size());
                read.put(s, ids(rows));
            }
            state = measureHorizon(state.withHorizon(options.horizonSliceMillis(), Map.of()));
            store.create(state);
            seen.putAll(read);
            statistics.cursorKnown(state.serialize());
            LOG.info(
                    "audit-export: new cursor {} starts {}",
                    store.propertyName(),
                    options.startAtOldest() ? "at the oldest operation log row" : "now");
            return null;
        });
    }

    /** Exports everything that is due; returns the number of events the sink accepted. */
    synchronized int exportDue() {
        return asExporter(() -> {
            ExportState state = store.load()
                    .orElseThrow(() -> new AuditExportException("cursor property " + store.propertyName()
                            + " does not exist; was it deleted while running?"));
            if (state.sliceMillis() != options.sliceMillis()) {
                LOG.warn(
                        "audit-export: the overlap changed; every row of the re-check window behind {} is sent again"
                                + " once (same dedupe keys), and the audit horizon is measured again, so a row that"
                                + " committed late into the horizon before now is not reported",
                        Instant.ofEpochMilli(state.watermark()));
                ExportState rescaled = new ExportState(state.watermark(), options.sliceMillis(), Map.of());
                store.replace(state, rescaled);
                state = rescaled;
                seen.clear();
            }
            int[] total = {0};
            state = checkHorizon(state, total);
            state = exportLateRows(state, total);
            exportNewRows(state, total);
            return total[0];
        });
    }

    // ---- rows behind the watermark

    private ExportState exportLateRows(ExportState state, int[] total) {
        long watermark = state.watermark();
        long first = firstSlice(state);
        long last = state.slice(watermark);
        // one count per slice, never one for the whole window: a removal in one slice must not offset a late row in
        // another (at most 2 x SLICES_PER_OVERLAP + 1 counts over short ranges of the timestamp index)
        long overlapStart = watermark - options.overlapMillis();
        List<AuditEvent> events = new ArrayList<>();
        Map<Long, Set<String>> readSlices = new HashMap<>();
        ExportState next = state;
        int late = 0;
        int gaps = 0;
        for (long s = first; s <= last; s++) {
            Long recordedCount = state.count(s);
            long lo = s * state.sliceMillis();
            if (recordedCount != null
                    && count(lo, Math.min(lo + state.sliceMillis() - 1, watermark)) == recordedCount) {
                continue;
            }
            List<UserOperationLogEntry> rows = readSlice(state, s);
            Set<String> known = seen.get(s);
            List<UserOperationLogEntry> fresh = known == null
                    ? rows
                    : rows.stream().filter(r -> !known.contains(r.getId())).toList();
            List<String> gapIds = new ArrayList<>();
            long gapCount = 0;
            if (known != null) {
                for (UserOperationLogEntry r : fresh) {
                    if (r.getTimestamp().getTime() < overlapStart) {
                        gapIds.add(r.getId());
                    } else {
                        late++;
                    }
                }
                gapCount = gapIds.size();
            } else if (recordedCount != null && rows.size() > recordedCount) {
                // after a restart the ids are unknown: the slice is sent again whole, the count says how many are new
                long added = rows.size() - recordedCount;
                if (lo < overlapStart) {
                    gapCount = added;
                } else {
                    late += (int) added;
                }
            }
            if (gapCount > 0) {
                gaps += (int) gapCount;
                events.add(gapEvent(lo, lo + state.sliceMillis(), rows.size(), gapCount, gapIds, watermark));
            }
            fresh.forEach(r -> events.add(toEvent(r)));
            next = next.withCount(s, rows.size());
            readSlices.put(s, ids(rows));
        }
        if (!events.isEmpty()) {
            sendAll(events);
        }
        if (!next.equals(state)) {
            store.replace(state, next);
        }
        seen.putAll(readSlices);
        if (!events.isEmpty()) {
            statistics.lateRowsExported(late, gaps, events.size());
            total[0] += events.size();
            if (late > 0) {
                LOG.info(
                        "audit-export: exported {} row(s) that committed after the export passed their timestamp"
                                + " (within the overlap of {} ms)",
                        late,
                        options.overlapMillis());
            }
        }
        return next;
    }

    private AuditEvent gapEvent(long from, long to, int rowsNow, long gapCount, List<String> ids, long watermark) {
        String message = gapCount + " operation log row(s) with timestamps in [" + Instant.ofEpochMilli(from) + ", "
                + Instant.ofEpochMilli(to) + ") committed more than overlap=" + options.overlapMillis()
                + " ms after the export had passed their timestamp (watermark " + Instant.ofEpochMilli(watermark)
                + "); they are exported now; rows later than 2 x overlap are reported, not exported: raise the overlap"
                + " above the longest transaction plus clock skew";
        LOG.error("audit-export: {} (ids: {})", message, ids.isEmpty() ? "unknown after a restart" : ids);
        statistics.gapDetected(message);
        return gapEvent(
                "gap-" + options.cursorName() + "-" + from + "-" + rowsNow,
                "LateRowsBeyondOverlap",
                ids.isEmpty() ? String.valueOf(gapCount) : String.join(",", ids),
                message);
    }

    /** The exporter's own event; it passes every filter. */
    private AuditEvent gapEvent(String id, String operationType, String newValue, String message) {
        return new AuditEvent(
                id,
                ClockUtil.getCurrentTime().toInstant(),
                engine.getName(),
                null,
                options.exporterUserId(),
                null,
                GAP_ENTITY_TYPE,
                operationType,
                "rows",
                null,
                newValue,
                message,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    // ---- rows before the re-check window (the audit horizon)

    /** Start of the re-check window: rows before it are only counted, rows from it on are re-read. */
    private long windowStart(ExportState state) {
        return firstSlice(state) * state.sliceMillis();
    }

    /** First horizon slice: the one holding {@code windowStart - auditHorizon}. */
    private long horizonLow(long windowStart, long horizonSlice) {
        return Math.floorDiv(windowStart - options.auditHorizonMillis(), horizonSlice);
    }

    /** Last horizon slice: the one holding the last millisecond before the window. */
    private static long horizonTop(long windowStart, long horizonSlice) {
        return Math.floorDiv(windowStart - 1, horizonSlice);
    }

    /** Rows of horizon slice {@code j}: [j x size, min((j + 1) x size, windowStart)). */
    private long countHorizonSlice(long j, long horizonSlice, long windowStart) {
        long from = j * horizonSlice;
        return count(from, Math.min(from + horizonSlice, windowStart) - 1);
    }

    /** Measures every horizon slice of the state (no comparison): a new state, or one whose horizon was reset. */
    private ExportState measureHorizon(ExportState state) {
        long size = state.horizonSliceMillis();
        long start = windowStart(state);
        ExportState next = state.withHorizon(size, Map.of());
        for (long j = horizonLow(start, size); j <= horizonTop(start, size); j++) {
            next = next.withHorizonCount(j, countHorizonSlice(j, size, start));
        }
        return next;
    }

    /**
     * Compares the rows before the re-check window with the counts the exporter accounted for, one count query per
     * horizon slice (at most {@link #HORIZON_SLICES} + 1; together they cover the range a single count would, so they
     * read the same rows, and a removal in one slice cannot hide a late row in another). A slice that grew
     * holds rows that were not exported: reported (ERROR, statistics, gap event) and then taken as accounted for, so it
     * is reported once. A slice that shrank lost rows to a removal; its new count is taken.
     */
    private ExportState checkHorizon(ExportState state, int[] total) {
        long size = options.horizonSliceMillis();
        ExportState current = state;
        if (current.horizonSliceMillis() != size) {
            ExportState reset = current.withHorizon(size, Map.of());
            if (current.horizonSliceMillis() != 0) {
                LOG.warn(
                        "audit-export: the audit horizon or the overlap changed; the horizon counts of {} are measured"
                                + " again, so a row that committed late into the horizon before now is not reported",
                        store.propertyName());
            }
            store.replace(current, reset);
            current = reset;
        }
        long start = windowStart(current);
        long low = horizonLow(start, size);
        long top = horizonTop(start, size);
        ExportState aligned = current.alignHorizon(low, top, ExportState.UNKNOWN);
        ExportState next = aligned;
        List<AuditEvent> events = new ArrayList<>();
        long missed = 0;
        long removed = 0;
        int measured = 0;
        for (long j = low; j <= top; j++) {
            long now = countHorizonSlice(j, size, start);
            long before = aligned.horizon().get(j);
            if (before == ExportState.UNKNOWN) {
                measured++;
            } else if (now > before) {
                missed += now - before;
                long from = j * size;
                events.add(missedEvent(from, Math.min(from + size, start), now, now - before, current.watermark()));
            } else if (now < before) {
                removed += before - now;
            }
            next = next.withHorizonCount(j, now);
        }
        if (!events.isEmpty()) {
            sendAll(events);
        }
        if (!next.equals(current)) {
            store.replace(current, next);
        }
        if (!events.isEmpty()) {
            statistics.missedRowsReported(missed, events.size());
            total[0] += events.size();
        }
        if (measured > 0) {
            LOG.info(
                    "audit-export: measured {} horizon slice(s) of {} for the first time; late rows are reported from"
                            + " the next cycle on",
                    measured,
                    store.propertyName());
        }
        if (removed > 0) {
            LOG.debug("audit-export: {} row(s) before the re-check window were removed (history cleanup)", removed);
        }
        return next;
    }

    private AuditEvent missedEvent(long from, long to, long rowsNow, long missed, long watermark) {
        String message = missed + " operation log row(s) with timestamps in [" + Instant.ofEpochMilli(from) + ", "
                + Instant.ofEpochMilli(to) + ") committed after they had left the re-check window of 2 x overlap="
                + 2 * options.overlapMillis() + " ms (watermark " + Instant.ofEpochMilli(watermark)
                + ") and were NOT exported; find them in ACT_HI_OP_LOG by that timestamp range and raise the overlap"
                + " above the longest transaction plus clock skew";
        LOG.error("audit-export: {}", message);
        statistics.gapDetected(message);
        return gapEvent(
                "gap-" + options.cursorName() + "-h" + from + "-" + rowsNow,
                MISSED_OPERATION_TYPE,
                String.valueOf(missed),
                message);
    }

    // ---- rows after the watermark

    private void exportNewRows(ExportState start, int[] total) {
        ExportState state = start;
        while (!stopped) {
            long upper = ClockUtil.getCurrentTime().getTime() - options.commitLagMillis();
            if (upper <= state.watermark()) {
                return;
            }
            List<UserOperationLogEntry> rows = readAfter(state.watermark(), upper);
            if (rows.isEmpty()) {
                return;
            }
            List<AuditEvent> events = rows.stream().map(this::toEvent).toList();
            sendAll(events);
            long oldSlice = state.slice(state.watermark());
            long newWatermark = rows.get(rows.size() - 1).getTimestamp().getTime();
            ExportState next = state.withWatermark(newWatermark);
            long newFirst = firstSlice(next);
            long horizonSlice = next.horizonSliceMillis();
            long newStart = windowStart(next);
            long horizonLow = horizonLow(newStart, horizonSlice);
            long horizonTop = horizonTop(newStart, horizonSlice);
            // horizon slices the window start moved into hold only rows this exporter accounts for below: they start at
            // 0
            NavigableMap<Long, Long> horizon = next.horizon();
            if (!horizon.isEmpty()) {
                next = next.alignHorizon(Math.max(horizonLow, horizon.firstKey()), horizonTop, 0);
            }
            Map<Long, Set<String>> added = new HashMap<>();
            // the slices the watermark moved into start at zero; slices that already left the window are not tracked
            for (long s = Math.max(oldSlice + 1, newFirst); s <= next.slice(newWatermark); s++) {
                next = next.withCount(s, 0);
                added.put(s, new HashSet<>());
            }
            for (UserOperationLogEntry r : rows) {
                long t = r.getTimestamp().getTime();
                long s = next.slice(t);
                Long c = next.count(s);
                if (c != null) {
                    next = next.withCount(s, c + 1);
                } else {
                    // a row of a slice the window jumped over is accounted for in the horizon directly
                    next = next.addToHorizon(Math.floorDiv(t, horizonSlice), 1);
                }
                added.computeIfAbsent(s, k -> new HashSet<>()).add(r.getId());
            }
            // the slices that leave the window hand their counts to the horizon
            for (Map.Entry<Long, Long> left : next.countsBefore(newFirst).entrySet()) {
                next = next.addToHorizon(
                        Math.floorDiv(left.getKey() * next.sliceMillis(), horizonSlice), left.getValue());
            }
            next = next.pruneBefore(newFirst).alignHorizon(horizonLow, horizonTop, ExportState.UNKNOWN);
            store.replace(state, next);
            for (Map.Entry<Long, Set<String>> e : added.entrySet()) {
                if (e.getKey() > oldSlice) {
                    seen.put(e.getKey(), e.getValue());
                } else if (seen.containsKey(e.getKey())) {
                    seen.get(e.getKey()).addAll(e.getValue());
                }
            }
            long keepFrom = firstSlice(next);
            seen.keySet().removeIf(s -> s < keepFrom);
            state = next;
            statistics.batchExported(events.size(), next.serialize());
            total[0] += events.size();
        }
    }

    /**
     * The next rows after {@code watermark} up to {@code upper} (inclusive), ordered by (timestamp, id). Equal timestamps
     * are not ordered by the database, so a full page is cut before its last timestamp (all rows of it are read in the
     * next batch): the watermark never lands inside a group of rows with the same timestamp that was not read whole. A
     * page that holds a single timestamp is doubled until the group fits.
     */
    private List<UserOperationLogEntry> readAfter(long watermark, long upper) {
        int limit = options.batchSize();
        while (true) {
            int pageSize = limit;
            List<UserOperationLogEntry> page = read(() -> query().afterTimestamp(new Date(watermark))
                    .beforeTimestamp(new Date(upper + 1))
                    .orderByTimestamp()
                    .asc()
                    .listPage(0, pageSize));
            List<UserOperationLogEntry> due = new ArrayList<>(page);
            if (page.size() == limit) {
                long cutAt = page.get(page.size() - 1).getTimestamp().getTime();
                due.removeIf(e -> e.getTimestamp().getTime() >= cutAt);
                if (due.isEmpty()) {
                    if (limit >= MAX_PAGE) {
                        throw new AuditExportException("more than " + MAX_PAGE
                                + " operation log rows share one timestamp; cannot page past them");
                    }
                    limit = (int) Math.min((long) limit * 2, MAX_PAGE);
                    continue;
                }
            }
            due.sort(BY_TIME_AND_ID);
            return due;
        }
    }

    // ---- backlog

    /** Age of the oldest row that is due and not exported yet, or 0 when nothing is waiting. */
    synchronized long backlogAgeMillis() {
        return asExporter(() -> {
            Optional<ExportState> state = store.load();
            if (state.isEmpty()) {
                return 0L;
            }
            long watermark = state.get().watermark();
            List<UserOperationLogEntry> oldest = read(() -> query().afterTimestamp(new Date(watermark))
                    .orderByTimestamp()
                    .asc()
                    .listPage(0, 1));
            if (oldest.isEmpty()) {
                return 0L;
            }
            return Math.max(
                    0L,
                    ClockUtil.getCurrentTime().getTime()
                            - oldest.get(0).getTimestamp().getTime());
        });
    }

    // ---- helpers

    private long firstSlice(ExportState state) {
        return state.slice(state.watermark() - 2 * options.overlapMillis());
    }

    private UserOperationLogQuery query() {
        UserOperationLogQuery query = engine.getHistoryService().createUserOperationLogQuery();
        if (!options.entityTypes().isEmpty()) {
            query.entityTypeIn(options.entityTypes().toArray(String[]::new));
        }
        if (!options.categories().isEmpty()) {
            query.categoryIn(options.categories().toArray(String[]::new));
        }
        return query;
    }

    /** Rows with a timestamp in [from, to], both inclusive. */
    private long count(long from, long to) {
        return read(() -> query().afterTimestamp(new Date(from - 1))
                .beforeTimestamp(new Date(to + 1))
                .count());
    }

    /** The rows of slice {@code s} up to the watermark. */
    private List<UserOperationLogEntry> readSlice(ExportState state, long s) {
        long lo = s * state.sliceMillis();
        long hi = Math.min(lo + state.sliceMillis() - 1, state.watermark());
        List<UserOperationLogEntry> rows = new ArrayList<>(read(() -> query().afterTimestamp(new Date(lo - 1))
                .beforeTimestamp(new Date(hi + 1))
                .list()));
        rows.sort(BY_TIME_AND_ID);
        return rows;
    }

    /**
     * Runs a history query in a command of its own (requires new); the query joins that command, so it reads committed
     * rows only, also when {@code exportNow} is called inside a caller's transaction or engine command.
     */
    private <T> T read(Supplier<T> query) {
        return reads.execute(commandContext -> query.get());
    }

    private static Set<String> ids(List<UserOperationLogEntry> rows) {
        Set<String> ids = new HashSet<>();
        rows.forEach(r -> ids.add(r.getId()));
        return ids;
    }

    /** Sends in chunks of the batch size; a refused chunk names the ids it held, so an operator can find the row. */
    private void sendAll(List<AuditEvent> events) {
        for (int from = 0; from < events.size(); from += options.batchSize()) {
            List<AuditEvent> chunk = events.subList(from, Math.min(events.size(), from + options.batchSize()));
            try {
                sink.send(chunk);
            } catch (AuditExportException e) {
                throw new AuditExportException(
                        e.getMessage() + " (batch of " + chunk.size() + " event(s), ids "
                                + chunk.get(0).id() + " .. "
                                + chunk.get(chunk.size() - 1).id() + ")",
                        e.getCause() == null ? e : e.getCause());
            }
        }
    }

    private AuditEvent toEvent(UserOperationLogEntry e) {
        return new AuditEvent(
                e.getId(),
                Instant.ofEpochMilli(e.getTimestamp().getTime()),
                engine.getName(),
                e.getOperationId(),
                e.getUserId(),
                e.getCategory(),
                e.getEntityType(),
                e.getOperationType(),
                e.getProperty(),
                options.includeValues() ? e.getOrgValue() : null,
                options.includeValues() ? e.getNewValue() : null,
                e.getAnnotation(),
                e.getTenantId(),
                e.getDeploymentId(),
                e.getProcessDefinitionId(),
                e.getProcessDefinitionKey(),
                e.getProcessInstanceId(),
                e.getRootProcessInstanceId(),
                e.getExecutionId(),
                e.getCaseDefinitionId(),
                e.getCaseInstanceId(),
                e.getCaseExecutionId(),
                e.getTaskId(),
                e.getJobId(),
                e.getJobDefinitionId(),
                e.getBatchId(),
                e.getExternalTaskId());
    }

    /**
     * Runs the action as the exporter's own user in the operaton-admin group, so authorization checks pass, and restores
     * the calling thread's authentication afterwards ({@code exportNow} runs on the caller's thread).
     */
    private <T> T asExporter(Supplier<T> action) {
        IdentityService identity = engine.getIdentityService();
        Authentication previous = identity.getCurrentAuthentication();
        identity.setAuthentication(options.exporterUserId(), List.of(Groups.OPERATON_ADMIN));
        try {
            return action.get();
        } finally {
            if (previous == null) {
                identity.clearAuthentication();
            } else {
                identity.setAuthentication(previous);
            }
        }
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import io.github.kthoms.operaton.plugin.auditexport.AuditExportException;
import java.util.Collections;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * The persisted position of an exporter. {@code watermark}: every operation log row with a timestamp up to it (epoch
 * millis, inclusive) that was visible when the watermark was set has been exported. {@code counts}: for each time slice
 * of {@code sliceMillis} behind the watermark (the re-check window), how many rows up to the watermark the exporter has
 * accounted for. A slice whose row count in the database grew since then holds a row that committed after the watermark
 * passed its timestamp (a long transaction, or a node whose clock is behind); the exporter re-reads that slice.
 *
 * <p>{@code horizon}: for each slice of {@code horizonSliceMillis} before the re-check window (the audit horizon), how
 * many rows with a timestamp in it the exporter has accounted for, or {@link #UNKNOWN} when that is not known yet. A
 * horizon slice whose count grew holds a row that committed too late to be exported; the exporter reports it.
 *
 * <p>Text form {@code 3|<watermark>|<sliceMillis>|<first slice>|<counts>|<horizonSliceMillis>|<first horizon
 * slice>|<horizon counts>}, each list comma separated in base 36 with an empty entry for a count that is not known. It
 * fits the 300 characters of {@code ACT_GE_PROPERTY.VALUE_}. Immutable.
 */
public final class ExportState {

    /** {@code ACT_GE_PROPERTY.VALUE_} is {@code varchar(300)} in every create script. */
    public static final int MAX_TEXT = 300;

    /** Horizon count of a slice that has not been measured yet. */
    public static final long UNKNOWN = -1;

    private static final String VERSION = "3";
    private static final String VERSION_WITHOUT_HORIZON = "2";

    private final long watermark;
    private final long sliceMillis;
    private final NavigableMap<Long, Long> counts;
    private final long horizonSliceMillis;
    private final NavigableMap<Long, Long> horizon;

    public ExportState(long watermark, long sliceMillis, Map<Long, Long> counts) {
        this(watermark, sliceMillis, counts, 0, Map.of());
    }

    /** {@code horizonSliceMillis} 0: no horizon is tracked yet ({@code horizon} must then be empty). */
    public ExportState(
            long watermark,
            long sliceMillis,
            Map<Long, Long> counts,
            long horizonSliceMillis,
            Map<Long, Long> horizon) {
        if (sliceMillis < 1) {
            throw new IllegalArgumentException("sliceMillis must be positive");
        }
        if (horizonSliceMillis < 0 || (horizonSliceMillis == 0 && !horizon.isEmpty())) {
            throw new IllegalArgumentException("horizonSliceMillis must be positive when horizon counts are kept");
        }
        this.watermark = watermark;
        this.sliceMillis = sliceMillis;
        this.counts = new TreeMap<>(counts);
        this.horizonSliceMillis = horizonSliceMillis;
        this.horizon = new TreeMap<>(horizon);
    }

    public long watermark() {
        return watermark;
    }

    public long sliceMillis() {
        return sliceMillis;
    }

    public long slice(long millis) {
        return Math.floorDiv(millis, sliceMillis);
    }

    /** The recorded count of a slice, or {@code null} when it is not known. */
    public Long count(long slice) {
        return counts.get(slice);
    }

    public ExportState withWatermark(long newWatermark) {
        return new ExportState(newWatermark, sliceMillis, counts, horizonSliceMillis, horizon);
    }

    public ExportState withCount(long slice, long count) {
        TreeMap<Long, Long> next = new TreeMap<>(counts);
        next.put(slice, count);
        return new ExportState(watermark, sliceMillis, next, horizonSliceMillis, horizon);
    }

    /** Drops the counts of slices before {@code firstSlice}. */
    public ExportState pruneBefore(long firstSlice) {
        return new ExportState(watermark, sliceMillis, counts.tailMap(firstSlice, true), horizonSliceMillis, horizon);
    }

    /** The recorded counts of the re-check window slices before {@code firstSlice} (the ones a prune drops). */
    public NavigableMap<Long, Long> countsBefore(long firstSlice) {
        return Collections.unmodifiableNavigableMap(counts.headMap(firstSlice, false));
    }

    // ---- audit horizon

    public long horizonSliceMillis() {
        return horizonSliceMillis;
    }

    /** The horizon counts by horizon slice; {@link #UNKNOWN} for a slice not measured yet. */
    public NavigableMap<Long, Long> horizon() {
        return Collections.unmodifiableNavigableMap(horizon);
    }

    /** Replaces the horizon (another slice size, or every count). */
    public ExportState withHorizon(long newHorizonSliceMillis, Map<Long, Long> newHorizon) {
        return new ExportState(watermark, sliceMillis, counts, newHorizonSliceMillis, newHorizon);
    }

    public ExportState withHorizonCount(long horizonSlice, long count) {
        TreeMap<Long, Long> next = new TreeMap<>(horizon);
        next.put(horizonSlice, count);
        return new ExportState(watermark, sliceMillis, counts, horizonSliceMillis, next);
    }

    /**
     * Adds {@code rows} to a horizon slice whose count is known; a slice that is not tracked or {@link #UNKNOWN} stays as
     * it is (it is measured, not derived, at the next check).
     */
    public ExportState addToHorizon(long horizonSlice, long rows) {
        Long current = horizon.get(horizonSlice);
        if (current == null || current == UNKNOWN || rows == 0) {
            return this;
        }
        return withHorizonCount(horizonSlice, current + rows);
    }

    /**
     * Keeps the horizon slices {@code low..top}: drops the others and adds a missing one with {@code fill} (0 for a slice
     * that only holds rows the exporter accounts for itself, {@link #UNKNOWN} for one that must be measured).
     */
    public ExportState alignHorizon(long low, long top, long fill) {
        TreeMap<Long, Long> next = new TreeMap<>(horizon.subMap(low, true, top, true));
        for (long j = low; j <= top; j++) {
            next.putIfAbsent(j, fill);
        }
        return new ExportState(watermark, sliceMillis, counts, horizonSliceMillis, next);
    }

    // ---- text form

    public String serialize() {
        StringBuilder sb = new StringBuilder(VERSION)
                .append('|')
                .append(watermark)
                .append('|')
                .append(sliceMillis)
                .append('|');
        appendList(sb, counts);
        sb.append('|').append(horizonSliceMillis).append('|');
        appendList(sb, horizon);
        if (sb.length() > MAX_TEXT) {
            throw new AuditExportException("the export state is " + sb.length() + " characters, more than the "
                    + MAX_TEXT + " the property column holds; this is a bug of the plugin");
        }
        return sb.toString();
    }

    /** {@code <first>|<v>,<v>,...}; a missing or negative value is an empty entry. */
    private static void appendList(StringBuilder sb, NavigableMap<Long, Long> values) {
        if (values.isEmpty()) {
            sb.append('|');
            return;
        }
        long first = values.firstKey();
        sb.append(first).append('|');
        for (long s = first; s <= values.lastKey(); s++) {
            if (s > first) {
                sb.append(',');
            }
            Long c = values.get(s);
            if (c != null && c >= 0) {
                sb.append(Long.toString(c, 36));
            }
        }
    }

    /**
     * Reads the text form. A state of the earlier forms ({@code 2|...} without a horizon, or the cursor
     * {@code <millis>|<id>}) is read with no horizon; the exporter then measures it.
     */
    public static ExportState parse(String text) {
        if (text == null) {
            throw new AuditExportException("the stored export state is empty (corrupt property)");
        }
        String[] parts = text.split("\\|", -1);
        try {
            if (parts.length == 2) {
                return new ExportState(Long.parseLong(parts[0]), 1, Map.of());
            }
            boolean withoutHorizon = parts.length == 5 && parts[0].equals(VERSION_WITHOUT_HORIZON);
            if (!withoutHorizon && !(parts.length == 8 && parts[0].equals(VERSION))) {
                throw new AuditExportException("the stored export state is not '3|<watermark>|<slice>|<first>|<counts>"
                        + "|<horizon slice>|<first>|<counts>' (corrupt property)");
            }
            long watermark = Long.parseLong(parts[1]);
            long sliceMillis = Long.parseLong(parts[2]);
            TreeMap<Long, Long> counts = new TreeMap<>();
            readList(parts[3], parts[4], counts, null);
            if (withoutHorizon) {
                return new ExportState(watermark, sliceMillis, counts);
            }
            long horizonSliceMillis = Long.parseLong(parts[5]);
            TreeMap<Long, Long> horizon = new TreeMap<>();
            readList(parts[6], parts[7], horizon, UNKNOWN);
            return new ExportState(watermark, sliceMillis, counts, horizonSliceMillis, horizon);
        } catch (IllegalArgumentException e) {
            throw new AuditExportException("the stored export state is not readable (corrupt property)", e);
        }
    }

    /** An empty entry is left out ({@code empty == null}) or stored as {@code empty}. */
    private static void readList(String firstText, String listText, TreeMap<Long, Long> into, Long empty) {
        if (firstText.isEmpty()) {
            return;
        }
        long first = Long.parseLong(firstText);
        String[] values = listText.split(",", -1);
        for (int i = 0; i < values.length; i++) {
            if (!values[i].isEmpty()) {
                into.put(first + i, Long.parseLong(values[i], 36));
            } else if (empty != null) {
                into.put(first + i, empty);
            }
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ExportState other
                && watermark == other.watermark
                && sliceMillis == other.sliceMillis
                && counts.equals(other.counts)
                && horizonSliceMillis == other.horizonSliceMillis
                && horizon.equals(other.horizon);
    }

    @Override
    public int hashCode() {
        return ((Long.hashCode(watermark) * 31 + counts.hashCode()) * 31 + Long.hashCode(horizonSliceMillis)) * 31
                + horizon.hashCode();
    }

    @Override
    public String toString() {
        return serialize();
    }
}

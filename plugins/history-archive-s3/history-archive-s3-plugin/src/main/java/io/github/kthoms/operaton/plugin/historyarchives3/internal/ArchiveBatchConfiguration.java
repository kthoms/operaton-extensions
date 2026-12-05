/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The persisted configuration of an archive batch and of each of its jobs: the process instance ids
 * still to be archived, and (for a job) the id of the batch it belongs to. Written as JSON.
 * Mutable only inside the batch job handler's transaction.
 */
public final class ArchiveBatchConfiguration {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<String> processInstanceIds;
    private final String batchId;

    public ArchiveBatchConfiguration(List<String> processInstanceIds, String batchId) {
        this.processInstanceIds = new ArrayList<>(processInstanceIds);
        this.batchId = batchId;
    }

    /** The process instance ids; modifiable, in order. */
    public List<String> processInstanceIds() {
        return processInstanceIds;
    }

    /** The batch this job belongs to, or {@code null} for the batch's own configuration. */
    public String batchId() {
        return batchId;
    }

    /** Serialises the configuration to JSON bytes. */
    public byte[] toBytes() {
        try {
            return MAPPER.writeValueAsBytes(new Wire(processInstanceIds, batchId));
        } catch (IOException e) {
            throw new HistoryArchiveException("Cannot serialise the configuration of an archive batch", e);
        }
    }

    /** Reads a configuration written by {@link #toBytes()}. */
    public static ArchiveBatchConfiguration fromBytes(byte[] bytes) {
        try {
            Wire wire = MAPPER.readValue(bytes, new TypeReference<Wire>() {});
            if (wire.processInstanceIds == null) {
                throw new HistoryArchiveException("The configuration of an archive batch has no processInstanceIds");
            }
            return new ArchiveBatchConfiguration(wire.processInstanceIds, wire.batchId);
        } catch (IOException e) {
            throw new HistoryArchiveException("Cannot read the configuration of an archive batch", e);
        }
    }

    /** JSON shape. */
    public static final class Wire {
        public List<String> processInstanceIds;
        public String batchId;

        public Wire() {}

        Wire(List<String> processInstanceIds, String batchId) {
            this.processInstanceIds = processInstanceIds;
            this.batchId = batchId;
        }
    }
}

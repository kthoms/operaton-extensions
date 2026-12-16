/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.historyarchives3.ArchiveNotFoundException;
import io.github.kthoms.operaton.plugin.historyarchives3.ArchiveResult;
import io.github.kthoms.operaton.plugin.historyarchives3.Compression;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Archives one process instance and reads archives back. The key of an archive depends only on the
 * process instance id, so archiving is idempotent and reading needs nothing from the engine
 * database. Thread-safe: it holds only immutable state and a thread-safe store.
 */
public final class Archiver {

    private static final Logger LOG = LoggerFactory.getLogger(Archiver.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Settings settings;
    private final ArchiveStore store;
    private final DocumentWriter writer;

    public Archiver(Settings settings, ArchiveStore store) {
        this.settings = settings;
        this.store = store;
        this.writer = new DocumentWriter(settings.parts());
    }

    /**
     * Archives a finished process instance, unless an archive exists and overwriting is off. The history
     * is read through {@link HistoryReads#unrestricted}: the document is complete whoever runs the command.
     *
     * @param commandContext the running command, whose engine's history is read
     * @param processInstanceId the process instance
     * @return what was done
     * @throws HistoryArchiveException if the instance has no history, has not finished, or S3 fails
     */
    public ArchiveResult archive(CommandContext commandContext, String processInstanceId) {
        ArchiveKeys.requireValid(processInstanceId);
        return HistoryReads.unrestricted(
                commandContext,
                () -> archiveUnrestricted(commandContext.getProcessEngineConfiguration(), processInstanceId));
    }

    private ArchiveResult archiveUnrestricted(ProcessEngineConfigurationImpl engine, String processInstanceId) {
        if (!settings.overwrite()) {
            // no bucket check on absence here: the write that follows fails loudly for a missing bucket
            Optional<ArchiveStore.StoredObject> existing = lookup(processInstanceId);
            if (existing.isPresent()) {
                LOG.debug(
                        "Process instance {} is already archived at {}",
                        processInstanceId,
                        existing.get().key());
                return new ArchiveResult(
                        processInstanceId,
                        store.bucket(),
                        existing.get().key(),
                        existing.get().sizeBytes(),
                        false);
            }
        }

        HistoricProcessInstance instance = engine.getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        if (instance == null) {
            throw new HistoryArchiveException("Process instance " + processInstanceId
                    + " has no history to archive: it was never recorded (history level none?) or history cleanup"
                    + " removed it before it was archived");
        }
        if (instance.getEndTime() == null) {
            throw new HistoryArchiveException("Process instance " + processInstanceId + " (state " + instance.getState()
                    + ") has not finished; only finished instances are archived");
        }

        Compression compression = settings.compression();
        byte[] bytes = document(engine, instance, compression);
        if (bytes.length > settings.maxArchiveSize()) {
            // refused before any S3 call: the history stays in the database, the archive job fails
            throw new HistoryArchiveException("The stored archive of process instance " + processInstanceId + " is "
                    + bytes.length + " bytes, over the limit of " + settings.maxArchiveSize()
                    + " bytes (max-archive-size); it was not written and the instance is not archived, its history"
                    + " was left in the database. Raise max-archive-size or restrict the archived parts");
        }
        String key = store.key(processInstanceId, compression);
        store.put(
                key,
                bytes,
                compression.contentType(),
                Map.of(
                        ArchiveStore.SHA256_METADATA,
                        sha256(bytes),
                        "process-instance-id",
                        processInstanceId,
                        "schema-version",
                        Integer.toString(DocumentWriter.SCHEMA_VERSION)));
        LOG.debug(
                "Archived process instance {} to s3://{}/{} ({} bytes)",
                processInstanceId,
                store.bucket(),
                key,
                bytes.length);
        return new ArchiveResult(processInstanceId, store.bucket(), key, bytes.length, true);
    }

    private byte[] document(
            ProcessEngineConfigurationImpl engine, HistoricProcessInstance instance, Compression compression) {
        Date archivedAt = ClockUtil.getCurrentTime();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            try (CountingOutputStream out = new CountingOutputStream(
                    compression == Compression.GZIP ? new GZIPOutputStream(buffer) : buffer,
                    settings.maxArchiveSize(),
                    instance.getId())) {
                writer.write(
                        engine.getHistoryService(),
                        engine.getTaskService(),
                        engine.getProcessEngineName(),
                        archivedAt,
                        instance,
                        out);
            }
        } catch (IOException e) {
            throw new HistoryArchiveException(
                    "Cannot compress the archive document of process instance " + instance.getId(), e);
        }
        return buffer.toByteArray();
    }

    /**
     * Passes the document bytes on and fails the write as soon as more than {@code limit} bytes (before any
     * compression) have been written, so an oversized instance never fills memory before the check.
     */
    static final class CountingOutputStream extends FilterOutputStream {
        private final long limit;
        private final String processInstanceId;
        private long count;

        CountingOutputStream(OutputStream out, long limit, String processInstanceId) {
            super(out);
            this.limit = limit;
            this.processInstanceId = processInstanceId;
        }

        @Override
        public void write(int b) throws IOException {
            count(1);
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            count(len);
            out.write(b, off, len);
        }

        private void count(int added) {
            count += added;
            if (count > limit) {
                // the document must stay readable: reading bounds the decompressed document by the same limit
                throw new HistoryArchiveException("The archive document of process instance " + processInstanceId
                        + " grew past the limit of " + limit + " bytes (max-archive-size); it was not written and the"
                        + " instance is not archived, its history was left in the database. Raise max-archive-size"
                        + " or restrict the archived parts");
            }
        }
    }

    /**
     * Finds the archive of a process instance, under either compression. Absence is only reported once
     * the bucket is confirmed to exist: S3 answers a missing bucket and a missing key alike to a
     * {@code HEAD} request.
     *
     * @throws HistoryArchiveException if the bucket does not exist or is not accessible
     */
    public Optional<ArchiveStore.StoredObject> find(String processInstanceId) {
        ArchiveKeys.requireValid(processInstanceId);
        Optional<ArchiveStore.StoredObject> found = lookup(processInstanceId);
        if (found.isEmpty()) {
            store.verifyBucket();
        }
        return found;
    }

    private Optional<ArchiveStore.StoredObject> lookup(String processInstanceId) {
        for (Compression compression : candidates()) {
            Optional<ArchiveStore.StoredObject> found = store.find(store.key(processInstanceId, compression));
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    /**
     * Reads the archive document as JSON bytes (decompressed, integrity checked).
     *
     * @throws ArchiveNotFoundException if the process instance has no archive (and the bucket exists)
     * @throws HistoryArchiveException if the stored bytes do not match their recorded checksum, or the
     *     bucket does not exist or is not accessible
     */
    public byte[] readJson(String processInstanceId) {
        ArchiveKeys.requireValid(processInstanceId);
        for (Compression compression : candidates()) {
            String key = store.key(processInstanceId, compression);
            ArchiveStore.Download download;
            try {
                download = store.get(processInstanceId, key);
            } catch (ArchiveNotFoundException e) {
                // the other compression may hold it; absence of both is reported below
                LOG.debug("No archive object {}", key);
                continue;
            }
            verify(processInstanceId, download);
            return compression == Compression.GZIP ? gunzip(processInstanceId, download) : download.bytes();
        }
        // a store that answers a missing bucket with a bare 404 must not turn it into "not archived"
        store.verifyBucket();
        throw new ArchiveNotFoundException(
                processInstanceId,
                "No archive of process instance " + processInstanceId + " in bucket " + store.bucket() + " under "
                        + store.key(processInstanceId, Compression.GZIP) + " or "
                        + store.key(processInstanceId, Compression.NONE));
    }

    /** Reads the archive document as a JSON tree; see {@link #readJson}. */
    public JsonNode read(String processInstanceId) {
        byte[] json = readJson(processInstanceId);
        try {
            return MAPPER.readTree(json);
        } catch (IOException e) {
            throw new HistoryArchiveException(
                    "The archive of process instance " + processInstanceId + " is not valid JSON", e);
        }
    }

    private Compression[] candidates() {
        // the configured compression first: it is the one most documents have
        return settings.compression() == Compression.GZIP
                ? new Compression[] {Compression.GZIP, Compression.NONE}
                : new Compression[] {Compression.NONE, Compression.GZIP};
    }

    private void verify(String processInstanceId, ArchiveStore.Download download) {
        String expected = download.metadata().get(ArchiveStore.SHA256_METADATA);
        if (expected == null) {
            throw new HistoryArchiveException("The archive s3://" + store.bucket() + "/" + download.key()
                    + " of process instance " + processInstanceId + " carries no '" + ArchiveStore.SHA256_METADATA
                    + "' metadata, so its integrity cannot be checked (was it copied without metadata?)");
        }
        String actual = sha256(download.bytes());
        if (!expected.equals(actual)) {
            throw new HistoryArchiveException("The archive s3://" + store.bucket() + "/" + download.key()
                    + " of process instance " + processInstanceId + " is corrupt: SHA-256 is " + actual
                    + ", recorded " + expected);
        }
    }

    private byte[] gunzip(String processInstanceId, ArchiveStore.Download download) {
        long limit = settings.maxArchiveSize();
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(download.bytes()))) {
            // bounded: a small gzip object can expand far beyond the limit
            byte[] json = in.readNBytes((int) limit + 1);
            if (json.length > limit) {
                throw new HistoryArchiveException("The archive " + download.key() + " of process instance "
                        + processInstanceId + " decompresses to more than " + limit
                        + " bytes, over the limit of " + limit + " bytes (max-archive-size)");
            }
            return json;
        } catch (IOException e) {
            throw new HistoryArchiveException(
                    "Cannot decompress the archive " + download.key() + " of process instance " + processInstanceId, e);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }
}

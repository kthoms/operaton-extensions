/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.ArchiveStore;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.Archiver;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.CleanupReports;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.HistoryReads;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.Settings;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.Sweeper;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.batch.Batch;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * The entry point of the History Archive S3 plugin once the engine runs: starts archive batches,
 * archives single instances, and reads archived process instances back from S3 without the engine
 * database. Obtain it from {@link HistoryArchiveS3Plugin#getArchive()} (or the Spring bean of the
 * starter).
 *
 * <p>Thread-safe. Batches run on the job executor, which must be active on at least one node.
 *
 * <p><b>Authorization.</b> {@link #archive}, {@link #sweep()} and {@link #archiveNow} require the
 * permission to create a batch ({@code CREATE} on resource {@code BATCH}) or membership of
 * {@code operaton-admin}, when authorization is on and a user is authenticated. What they select and
 * archive never depends on the caller's other authorizations or tenant memberships: the plugin reads
 * the history with the engine's authorization and tenant checks off, so a document is always
 * complete and a sweep never skips instances the caller cannot see. {@link #resetSweepCursor} and
 * {@link #acceptCleanupGap()} change engine properties and require {@code operaton-admin}. The read
 * methods ({@link #isArchived}, {@link #read}, {@link #readJson}) touch only S3 and check nothing:
 * authorize their callers in the application.
 */
public final class HistoryArchive {

    private final ProcessEngine engine;
    private final Settings settings;
    private final Archiver archiver;
    private final Sweeper sweeper;
    private final ArchiveStore store;

    HistoryArchive(ProcessEngine engine, Settings settings, ArchiveStore store, Archiver archiver, Sweeper sweeper) {
        this.engine = engine;
        this.settings = settings;
        this.store = store;
        this.archiver = archiver;
        this.sweeper = sweeper;
    }

    /**
     * Creates a batch that archives the selected finished process instances. The batch and its seed
     * job are created in one transaction; the job executor does the rest, retrying failed jobs and
     * raising incidents, like any engine batch (type {@code history-archive-s3}). A request without
     * ids and criteria selects every finished process instance.
     *
     * @param request the selection
     * @return the batch, or empty if no instance matched
     * @throws org.operaton.bpm.engine.AuthorizationException if the user may not create batches
     */
    public Optional<Batch> archive(ArchiveRequest request) {
        Objects.requireNonNull(request, "request");
        return commandExecutor().execute(commandContext -> sweeper.archive(commandContext, request));
    }

    /**
     * Runs one sweep now: a batch for the instances that finished after the sweep cursor and before
     * {@code now - sweepMinAge}, and the cursor moves on. The scheduled sweep does the same on its
     * interval; call this to archive without waiting.
     *
     * <p>When history cleanup may have removed instances before the sweep took them, the sweep goes on
     * and raises an incident of type {@code history-archive-s3-cleanup} (see {@link #acceptCleanupGap()}).
     *
     * @return the batch, or empty if nothing is due
     * @throws HistoryArchiveException with the engine's {@code endTimeBased} cleanup strategy, or if the
     *     cursor property disappeared after the sweep had run
     * @throws org.operaton.bpm.engine.AuthorizationException if the user may not create batches
     */
    public Optional<Batch> sweep() {
        return commandExecutor().execute(sweeper::sweep);
    }

    /**
     * The end time up to which the sweep has put finished instances into batches.
     *
     * @return the cursor, or empty before the first sweep
     */
    public Optional<Instant> sweepCursor() {
        return commandExecutor().execute(sweeper::cursor);
    }

    /**
     * Moves the sweep cursor, for example to archive older instances after a change of the sweep
     * filters, or to set it again after it was deleted. Requires the engine's admin authorization, like
     * any property change.
     *
     * @param cursor the instant after which the next sweep starts
     */
    public void resetSweepCursor(Instant cursor) {
        Objects.requireNonNull(cursor, "cursor");
        ManagementService management = engine.getManagementService();
        management.setProperty(Sweeper.CURSOR_PROPERTY, cursor.toString());
    }

    /**
     * Acknowledges the plugin's reports that history cleanup may have removed process instances before
     * the sweep took them: resolves every open incident of type {@code history-archive-s3-cleanup}. The
     * sweep never stops for such a report; resolving re-arms it, so a condition that persists is reported
     * again by the next sweep.
     *
     * @return the number of resolved incidents
     * @throws org.operaton.bpm.engine.AuthorizationException if the user is not an {@code operaton-admin}
     */
    public int acceptCleanupGap() {
        return commandExecutor().execute(commandContext -> {
            commandContext.getAuthorizationManager().checkOperatonAdmin();
            return HistoryReads.unrestricted(commandContext, () -> CleanupReports.resolveAll(commandContext));
        });
    }

    /**
     * Archives one finished process instance now, in the calling thread, unless it is archived
     * already and overwriting is off. The document is complete whatever the caller may read.
     *
     * @param processInstanceId the process instance
     * @return what was done
     * @throws HistoryArchiveException if the instance has no history, has not finished or S3 fails
     * @throws org.operaton.bpm.engine.AuthorizationException if the user may not create batches
     */
    public ArchiveResult archiveNow(String processInstanceId) {
        return commandExecutor().execute(commandContext -> {
            HistoryReads.requireArchivePermission(commandContext);
            return archiver.archive(commandContext, processInstanceId);
        });
    }

    /**
     * Whether an archive of the process instance exists.
     *
     * @param processInstanceId the process instance
     * @return {@code true} if it does
     * @throws HistoryArchiveException if the bucket does not exist or S3 fails
     */
    public boolean isArchived(String processInstanceId) {
        return archiver.find(processInstanceId).isPresent();
    }

    /**
     * Reads the archive of a process instance as a JSON tree. The integrity of the stored bytes is
     * checked against the SHA-256 recorded when they were written.
     *
     * @param processInstanceId the process instance
     * @return the document
     * @throws ArchiveNotFoundException if the process instance has no archive
     * @throws HistoryArchiveException if the archive is corrupt or S3 fails
     */
    public JsonNode read(String processInstanceId) {
        return archiver.read(processInstanceId);
    }

    /**
     * Reads the archive of a process instance as JSON bytes (decompressed), for passing it on
     * without parsing it.
     *
     * @param processInstanceId the process instance
     * @return the JSON document
     * @throws ArchiveNotFoundException if the process instance has no archive
     * @throws HistoryArchiveException if the archive is corrupt or S3 fails
     */
    public byte[] readJson(String processInstanceId) {
        return archiver.readJson(processInstanceId);
    }

    /**
     * The object key under which the archive of a process instance is written with the configured
     * compression.
     *
     * @param processInstanceId the process instance
     * @return the key within {@link #bucket()}
     */
    public String key(String processInstanceId) {
        return store.key(processInstanceId, settings.compression());
    }

    /** The bucket the archives live in. */
    public String bucket() {
        return store.bucket();
    }

    private ProcessEngineConfigurationImpl configuration() {
        return (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
    }

    private CommandExecutor commandExecutor() {
        return configuration().getCommandExecutorTxRequired();
    }
}

/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.inbound;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import io.github.kthoms.operaton.connector.sftp.SftpResults.Entry;
import io.github.kthoms.operaton.connector.sftp.SftpResults.EntryType;
import io.github.kthoms.operaton.connector.sftp.SftpResults.GetResult;
import io.github.kthoms.operaton.connector.sftp.SftpResults.ListResult;
import io.github.kthoms.operaton.connector.sftp.SftpServer;
import io.github.kthoms.operaton.connector.sftp.SftpSession;
import io.github.kthoms.operaton.connector.sftp.SftpSession.ListOptions;
import io.github.kthoms.operaton.connector.sftp.internal.LongText;
import io.github.kthoms.operaton.connector.sftp.internal.NameFilters;
import java.net.URLConnection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.ServiceImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Watches a remote directory and, for each new matching file, starts a process instance or
 * correlates a message, according to the {@link SftpInboundSettings}.
 *
 * <p><b>Delivery is at-least-once.</b> A file is moved, deleted or marked only after the engine
 * call returned, so a crash between the two leads to a second process for the same file after the
 * restart. While the poller runs it remembers files whose engine call succeeded and retries only
 * their completion, never the engine call. Use the variables {@code <prefix>Path}, {@code
 * <prefix>Size} and {@code <prefix>ModifiedTime} (or the business key) to detect a duplicate.
 *
 * <p><b>Half-written files</b> are not picked up: a file must have the same size and modification
 * time in {@link SftpInboundSettings#stablePolls() stablePolls} consecutive polls, is checked once
 * more right before it is read, and temporary upload names ({@link
 * SftpInboundSettings#ignoreSuffixes()}) are ignored. A writer that pauses for longer than the poll
 * interval defeats the check; have such writers upload under a temporary name and rename.
 *
 * <p><b>Failures</b>: a file whose engine call or download fails stays where it is and is retried
 * on the next poll. After {@link SftpInboundSettings#maxAttempts() maxAttempts} failures it is
 * quarantined (moved to {@code failedDirectory} or renamed with {@code failedSuffix}) and logged at
 * ERROR. An unreachable server fails the poll, which is logged at ERROR; polling continues.
 *
 * <p><b>Several nodes</b> may poll the same directory: before it dispatches a file, a poller <em>claims</em> it
 * by renaming it atomically to {@code <name>.claim-<id>-<time>} (the id is unique per poller instance, the time is
 * epoch milliseconds), so one node dispatches a file and the others skip it. This needs a server whose rename is
 * atomic and fails when the source is gone (OpenSSH on a POSIX file system; a gateway onto an object store may copy
 * and delete instead), and clocks of the nodes that agree to well within {@code claimTimeout}. The claim is
 * released (the file gets its name back) when the download or the engine call fails, so a failed file is retried as
 * described above. The poller renews the claim (renames it to the current time) before the engine call and before
 * each attempt to complete. A claim older than {@code claimTimeout} belongs to a poller that crashed: any poller
 * renames it back (when the original name passes its glob and regex) and the file is dispatched again. Delivery
 * stays at-least-once: if a dispatch plus completion takes longer than {@code claimTimeout}, the file is processed
 * twice, and the slow poller then drops its pending completion with a WARN. Choose {@code claimTimeout} above the
 * longest time a download plus the engine call can take. Names of the form {@code <name>.claim-<8 hex>-<digits>} are
 * reserved for claims. The {@code max-list-entries} cap of the server counts only the files that can be handled
 * (names filtered by glob, regex, suffixes, the processed and failed directories and claims), so a directory full of
 * marked or processed files never starves new ones.
 *
 * <p>Thread-safe: {@link #pollOnce()} calls are serialized. {@link #start()} runs it periodically
 * on one daemon thread; {@link #close()} stops it. The server is not owned and not closed.
 */
public final class SftpInboundPoller implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SftpInboundPoller.class);

    /** Infix of the name a claimed file carries, followed by the id of the claiming poller. */
    private static final String CLAIM_INFIX = ".claim-";

    /** A claim name: the original name, {@code .claim-<poller id>-<claim time in epoch milliseconds>}. */
    private static final Pattern CLAIM_NAME = Pattern.compile("(.+)\\.claim-([0-9a-f]{8})-(\\d+)");

    private final SftpServer server;
    private final SftpInboundSettings settings;
    private final RuntimeService runtimeService;
    private final int stringVariableLimit;
    private final ReentrantLock pollLock = new ReentrantLock();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicLong processed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    // state of the stability check and of the failure handling; guarded by pollLock
    private final Map<String, Observation> observed = new HashMap<>();
    private final Map<String, Integer> attempts = new HashMap<>();
    private final Map<String, Claimed> pending = new HashMap<>();
    private final String claimId = UUID.randomUUID().toString().substring(0, 8);

    private ScheduledExecutorService executor;

    /** What the last polls saw of a file. */
    private record Observation(String signature, int polls) {}

    /**
     * A file that this poller claimed. {@code claimPath} changes whenever the claim is renewed (see {@link
     * #refresh}); guarded by pollLock.
     */
    private static final class Claimed {
        private final Entry entry;
        private String claimPath;

        private Claimed(Entry entry, String claimPath) {
            this.entry = entry;
            this.claimPath = claimPath;
        }
    }

    private final Predicate<Entry> nameFilter;

    /** A poller with the default {@code string-variable-limit} of 2000 characters. */
    public SftpInboundPoller(SftpServer server, SftpInboundSettings settings, RuntimeService runtimeService) {
        this(server, settings, runtimeService, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000 (2000 is the width of
     *     the engine's text column on Oracle, 4000 on the other databases); a longer file name or path is stored
     *     as a JSON object value (needs Spin JSON) and never refuses the file
     */
    public SftpInboundPoller(
            SftpServer server, SftpInboundSettings settings, RuntimeService runtimeService, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.server = Objects.requireNonNull(server, "server");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.runtimeService = Objects.requireNonNull(runtimeService, "runtimeService");
        this.nameFilter = NameFilters.of(settings.glob(), settings.regex());
    }

    /** Starts polling every {@link SftpInboundSettings#pollInterval()}, the first poll immediately. */
    public synchronized void start() {
        if (started.get()) {
            return;
        }
        verifyEngine();
        started.set(true);
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "operaton-sftp-inbound-" + settings.name());
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(
                this::pollScheduled, 0, settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
        LOG.info(
                "SFTP inbound poller '{}' started: server '{}', directory '{}', every {}",
                settings.name(),
                server.name(),
                settings.directory(),
                settings.pollInterval());
    }

    /**
     * Fails loudly, when the poller starts, if the engine's correlation builder cannot be restricted to waiting
     * executions: otherwise every correlated file would fail with a reason that hides the cause. Builds a correlation
     * builder without executing it.
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    private void verifyEngine() {
        if (settings.messageName() != null) {
            executionsOnly(runtimeService.createMessageCorrelation(settings.messageName()));
        }
    }

    public boolean isRunning() {
        return started.get();
    }

    /** Number of files routed successfully and completed since creation. */
    public long processedCount() {
        return processed.get();
    }

    /** Number of failed handling attempts (download, engine call or completion) since creation. */
    public long failedCount() {
        return failed.get();
    }

    /** Stops polling; waits for a running poll to finish. */
    @Override
    public synchronized void close() {
        if (!started.compareAndSet(true, false)) {
            return;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        LOG.info("SFTP inbound poller '{}' stopped", settings.name());
    }

    private void pollScheduled() {
        try {
            pollOnce();
        } catch (RuntimeException e) {
            // the schedule must survive a server outage; the failure is reported at ERROR
            LOG.error(
                    "SFTP inbound poll '{}' of '{}' on server '{}' failed: {}",
                    settings.name(),
                    settings.directory(),
                    server.name(),
                    e.getMessage(),
                    e);
        }
    }

    /**
     * Polls once: lists the directory, applies the stability check and handles the stable files.
     *
     * @return the number of files routed and completed successfully
     * @throws SftpConnectorException if the server cannot be reached or the directory cannot be read
     */
    public int pollOnce() {
        pollLock.lock();
        try (SftpSession session = server.open()) {
            return poll(session);
        } finally {
            pollLock.unlock();
        }
    }

    private int poll(SftpSession session) {
        int routed = completePending(session);
        // the candidate test belongs into the listing filter: the server's max-list-entries counts what passes it,
        // so marked, processed or claimed files cannot crowd new files out of the listing
        Predicate<Entry> names = nameFilter.and(this::isCandidate);
        // a stale claim of a file this poller would handle is listed too (the glob does not match its name), so that
        // it can be taken over
        Predicate<Entry> filter = entry -> isStaleClaim(entry) || names.test(entry);
        ListResult listing = session.list(
                settings.directory(),
                new ListOptions(filter, settings.depth(), EnumSet.of(EntryType.FILE), Integer.MAX_VALUE));
        if (listing.truncated()) {
            LOG.warn(
                    "SFTP inbound '{}': {} has more files than max-list-entries of server '{}'; the rest is seen once the earlier files are handled",
                    settings.name(),
                    settings.directory(),
                    server.name());
        }
        List<Entry> candidates = new ArrayList<>();
        for (Entry entry : listing.entries()) {
            if (isStaleClaim(entry)) {
                takeOver(session, entry);
            }
        }
        Set<String> present = new HashSet<>();
        for (Entry entry : listing.entries()) {
            if (isCandidate(entry)) {
                candidates.add(entry);
                present.add(entry.path());
                observe(entry);
            }
        }
        observed.keySet().retainAll(present);
        attempts.keySet().retainAll(present);

        List<Entry> ready = candidates.stream()
                .filter(entry -> observed.get(entry.path()).polls() >= settings.stablePolls())
                .sorted(Comparator.comparing(
                                (Entry entry) -> entry.modifiedTime() == null ? Instant.EPOCH : entry.modifiedTime())
                        .thenComparing(Entry::path))
                .limit(settings.batchSize())
                .toList();
        for (Entry entry : ready) {
            if (handle(session, entry)) {
                routed++;
            }
        }
        return routed;
    }

    /**
     * Whether the entry is a claim, older than {@code claim-timeout}, of a file that this poller would handle (its
     * original name passes glob and regex and is not in the processed or failed directory). A claim that this poller
     * holds and is still working on is renewed, never stale.
     */
    private boolean isStaleClaim(Entry entry) {
        Matcher matcher = CLAIM_NAME.matcher(entry.name());
        if (!matcher.matches()) {
            return false;
        }
        long claimedAt = Long.parseLong(matcher.group(3));
        if (System.currentTimeMillis() - claimedAt <= settings.claimTimeout().toMillis()) {
            return false;
        }
        for (Claimed claimed : pending.values()) {
            if (claimed.claimPath.equals(entry.path())) {
                return false;
            }
        }
        Entry original = originalOf(entry, matcher.group(1));
        return nameFilter.test(original) && isCandidate(original);
    }

    private static Entry originalOf(Entry claim, String originalName) {
        String directory = parentOf(claim.path());
        String relative = claim.relativePath();
        int slash = relative.lastIndexOf('/');
        String relativeOriginal = slash < 0 ? originalName : relative.substring(0, slash + 1) + originalName;
        return new Entry(
                originalName,
                SftpSession.join(directory, originalName),
                relativeOriginal,
                claim.type(),
                claim.size(),
                claim.modifiedTime(),
                claim.permissions());
    }

    /**
     * Gives a stale claim its original name back (a different name when the original is taken again), so that it is
     * dispatched again: at-least-once delivery, the claimant may have crashed after the engine call. Losing the race
     * to another poller is normal.
     */
    private void takeOver(SftpSession session, Entry claim) {
        Matcher matcher = CLAIM_NAME.matcher(claim.name());
        if (!matcher.matches()) {
            throw new IllegalStateException("not a claim name: " + claim.name());
        }
        try {
            String original = uniqueName(session, SftpSession.join(parentOf(claim.path()), matcher.group(1)), "");
            session.move(claim.path(), original, false, false);
            LOG.warn(
                    "SFTP inbound '{}': {} was claimed more than {} ago and never completed; its claimant is gone, "
                            + "the file is released as {} and processed again",
                    settings.name(),
                    claim.path(),
                    settings.claimTimeout(),
                    original);
        } catch (SftpConnectorException e) {
            if (session.exists(claim.path())) {
                LOG.error(
                        "SFTP inbound '{}': cannot take over the stale claim {}: {}",
                        settings.name(),
                        claim.path(),
                        e.getMessage(),
                        e);
            }
        }
    }

    private boolean isCandidate(Entry entry) {
        String name = entry.name();
        for (String suffix : settings.ignoreSuffixes()) {
            if (name.endsWith(suffix)) {
                return false;
            }
        }
        if (CLAIM_NAME.matcher(name).matches()) {
            return false;
        }
        if (name.endsWith(settings.markSuffix()) || name.endsWith(settings.failedSuffix())) {
            return false;
        }
        return !isBelow(entry.path(), settings.processedDirectory())
                && !isBelow(entry.path(), settings.failedDirectory());
    }

    private static boolean isBelow(String path, String directory) {
        if (directory == null) {
            return false;
        }
        String prefix = directory.endsWith("/") ? directory : directory + "/";
        return path.startsWith(prefix);
    }

    private void observe(Entry entry) {
        String signature = signature(entry);
        Observation previous = observed.get(entry.path());
        int polls = previous != null && previous.signature().equals(signature) ? previous.polls() + 1 : 1;
        observed.put(entry.path(), new Observation(signature, polls));
        if (previous != null && !previous.signature().equals(signature)) {
            // the file changed: it is not the one that failed before
            attempts.remove(entry.path());
        }
    }

    private static String signature(Entry entry) {
        return entry.size() + "@" + entry.modifiedTime();
    }

    /** Handles one stable file; returns whether it was routed and completed. */
    private boolean handle(SftpSession session, Entry entry) {
        String path = entry.path();
        String signature = signature(entry);
        String claimPath;
        try {
            claimPath = claim(session, entry);
        } catch (RuntimeException e) {
            return fileFailed(session, entry, e);
        }
        if (claimPath == null) {
            // another node claimed or removed the file first
            observed.remove(path);
            attempts.remove(path);
            return false;
        }
        Claimed claimed = new Claimed(entry, claimPath);
        try {
            Entry current = session.stat(claimed.claimPath);
            if (!signature(current).equals(signature)) {
                LOG.debug("SFTP inbound '{}': {} changed since it was listed, waiting", settings.name(), path);
                observed.put(path, new Observation(signature(current), 1));
                release(session, claimed);
                return false;
            }
            dispatch(session, claimed);
        } catch (RuntimeException e) {
            release(session, claimed);
            return fileFailed(session, entry, e);
        }
        pending.put(path, claimed);
        observed.remove(path);
        attempts.remove(path);
        return completeClaimed(session, claimed);
    }

    /** Retries the completion of the files whose engine call succeeded earlier; returns how many are now done. */
    private int completePending(SftpSession session) {
        int done = 0;
        for (Claimed claimed : List.copyOf(pending.values())) {
            if (completeClaimed(session, claimed)) {
                done++;
            }
        }
        return done;
    }

    private boolean completeClaimed(SftpSession session, Claimed claimed) {
        String path = claimed.entry.path();
        try {
            if (!refresh(session, claimed)) {
                // the claim was taken over (it had grown older than claim-timeout): the file is processed again
                // elsewhere, so there is nothing left to complete and nothing to retry
                pending.remove(path);
                LOG.warn(
                        "SFTP inbound '{}': the claim of {} was taken over by another poller before its completion "
                                + "finished (claim-timeout {} is shorter than the dispatch plus completion time); "
                                + "the file may be processed twice, raise claim-timeout",
                        settings.name(),
                        path,
                        settings.claimTimeout());
                return false;
            }
            complete(session, claimed.entry, claimed.claimPath);
        } catch (RuntimeException e) {
            failed.incrementAndGet();
            LOG.error(
                    "SFTP inbound '{}': the engine call for {} succeeded but the file could not be {}: {}. It stays "
                            + "under the claim name {} and only its completion is retried while the poller runs; "
                            + "after a restart, or on another node, it is released once claim-timeout has passed and processed again "
                            + "(at-least-once delivery)",
                    settings.name(),
                    path,
                    settings.completion() == SftpInboundSettings.Completion.DELETE
                            ? "deleted"
                            : settings.completion() == SftpInboundSettings.Completion.MOVE ? "moved" : "marked",
                    e.getMessage(),
                    claimed.claimPath,
                    e);
            return false;
        }
        pending.remove(path);
        processed.incrementAndGet();
        LOG.debug("SFTP inbound '{}': handled {}", settings.name(), path);
        return true;
    }

    /**
     * Claims a file by renaming it atomically to its claim name, so that only one poller dispatches it.
     *
     * @return the claim path, or {@code null} when the file is gone because another poller claimed it
     * @throws SftpConnectorException when the rename failed and the file is still there
     */
    private String claim(SftpSession session, Entry entry) {
        String claimPath = claimName(entry.path());
        try {
            session.move(entry.path(), claimPath, false, false);
            return claimPath;
        } catch (SftpConnectorException e) {
            if (!session.exists(entry.path())) {
                LOG.debug("SFTP inbound '{}': {} was claimed by another poller", settings.name(), entry.path());
                return null;
            }
            throw e;
        }
    }

    private String claimName(String path) {
        return path + CLAIM_INFIX + claimId + "-" + System.currentTimeMillis();
    }

    /**
     * Renews a claim by renaming it to a claim name with the current time, so that a poller that is still working on
     * the file never looks stale to the others.
     *
     * @return {@code false} when the claim no longer exists because another poller took it over
     */
    private boolean refresh(SftpSession session, Claimed claimed) {
        String renewed = claimName(claimed.entry.path());
        if (renewed.equals(claimed.claimPath)) {
            return true;
        }
        try {
            session.move(claimed.claimPath, renewed, false, false);
            claimed.claimPath = renewed;
            return true;
        } catch (SftpConnectorException e) {
            if (!session.exists(claimed.claimPath)) {
                return false;
            }
            throw e;
        }
    }

    /** Gives a claimed file its name back so that the next poll sees it again. */
    private void release(SftpSession session, Claimed claimed) {
        String path = claimed.entry.path();
        try {
            session.move(claimed.claimPath, path, false, false);
        } catch (RuntimeException e) {
            if (!session.exists(claimed.claimPath)) {
                LOG.warn(
                        "SFTP inbound '{}': the claim {} of {} is gone, another poller took it over",
                        settings.name(),
                        claimed.claimPath,
                        path);
                return;
            }
            LOG.error(
                    "SFTP inbound '{}': cannot give {} its name back, it stays under the claim name {} until "
                            + "claim-timeout has passed and a poller takes it over: {}",
                    settings.name(),
                    path,
                    claimed.claimPath,
                    e.getMessage(),
                    e);
        }
    }

    private boolean fileFailed(SftpSession session, Entry entry, RuntimeException e) {
        failed.incrementAndGet();
        int count = attempts.merge(entry.path(), 1, Integer::sum);
        LOG.error(
                "SFTP inbound '{}': handling {} failed (attempt {} of {}): {}",
                settings.name(),
                entry.path(),
                count,
                settings.maxAttempts(),
                e.getMessage(),
                e);
        if (count >= settings.maxAttempts()) {
            quarantine(session, entry);
        }
        return false;
    }

    private void quarantine(SftpSession session, Entry entry) {
        try {
            String target;
            if (settings.failedDirectory() != null) {
                target = moveToDirectory(session, entry, entry.path(), settings.failedDirectory());
            } else {
                target = uniqueName(session, entry.path(), settings.failedSuffix());
                session.move(entry.path(), target, false, false);
            }
            LOG.error(
                    "SFTP inbound '{}': giving up on {} after {} failed attempts, quarantined as {}; fix the cause and "
                            + "move the file back to retry",
                    settings.name(),
                    entry.path(),
                    settings.maxAttempts(),
                    target);
            observed.remove(entry.path());
            attempts.remove(entry.path());
        } catch (RuntimeException e) {
            LOG.error(
                    "SFTP inbound '{}': cannot quarantine {}, it stays where it is: {}",
                    settings.name(),
                    entry.path(),
                    e.getMessage(),
                    e);
        }
    }

    private void dispatch(SftpSession session, Claimed claimed) {
        Entry entry = claimed.entry;
        String businessKey = businessKey(entry);
        Map<String, Object> variables = variables(session, entry, claimed.claimPath);
        // the download may have taken long: renew the claim for the engine call, and do not dispatch a file whose
        // claim was taken over meanwhile
        if (!refresh(session, claimed)) {
            throw new SftpConnectorException("The claim of " + entry.path()
                    + " was taken over by another poller during the download (claim-timeout "
                    + settings.claimTimeout() + " is too short); not dispatched");
        }
        String message = settings.messageName();
        String definition = settings.processDefinitionKey();
        boolean correlate = message != null;
        if (message != null && definition != null) {
            // both: a file with the business key of a running instance continues it, any other starts one
            correlate = runtimeService
                            .createProcessInstanceQuery()
                            .processDefinitionKey(definition)
                            .processInstanceBusinessKey(businessKey)
                            .active()
                            .count()
                    > 0;
        }
        if (correlate) {
            MessageCorrelationBuilder builder =
                    runtimeService.createMessageCorrelation(message).processInstanceBusinessKey(businessKey);
            // A correlation must only ever reach a waiting instance. Without this the engine falls back to a message
            // START event of the same name when no execution matches, and a file meant for a waiting instance would
            // start a process.
            executionsOnly(builder);
            builder.setVariables(variables).correlateWithResult();
        } else {
            runtimeService.startProcessInstanceByKey(definition, businessKey, variables);
        }
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has it on every supported minor (2.0, 2.1, 2.2, covered by the tests of each).
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which correlating inbound settings need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }

    private String businessKey(Entry entry) {
        if (settings.businessKeyPattern() == null) {
            return entry.name();
        }
        Matcher matcher = settings.businessKeyPattern().matcher(entry.name());
        if (!matcher.find()) {
            throw new SftpConnectorException(
                    "The file name '" + entry.name() + "' does not match the businessKeyPattern '"
                            + settings.businessKeyPattern().pattern() + "'");
        }
        return matcher.group(1);
    }

    private Map<String, Object> variables(SftpSession session, Entry entry, String readPath) {
        String prefix = settings.variablePrefix();
        Map<String, Object> variables = new HashMap<>();
        variables.put(prefix + "Server", text(server.name()));
        variables.put(prefix + "FileName", text(entry.name()));
        variables.put(prefix + "Path", text(entry.path()));
        variables.put(prefix + "Directory", text(parentOf(entry.path())));
        variables.put(prefix + "Size", entry.size());
        if (entry.modifiedTime() != null) {
            variables.put(prefix + "ModifiedTime", text(entry.modifiedTime().toString()));
        }
        if (settings.content() == SftpInboundSettings.Content.FILE) {
            long limit = settings.maxFileSize() == null ? Long.MAX_VALUE : settings.maxFileSize();
            GetResult download = session.get(readPath, limit, false);
            String mimeType = URLConnection.guessContentTypeFromName(entry.name());
            variables.put(
                    prefix + "File",
                    Variables.fileValue(entry.name())
                            .file(download.content())
                            .mimeType(mimeType == null ? "application/octet-stream" : mimeType)
                            .create());
        }
        return variables;
    }

    /** A text as a variable value: a string up to the string-variable-limit, a JSON object value above it. */
    private Object text(String text) {
        if (text == null || text.length() <= stringVariableLimit) {
            return text;
        }
        return LongText.textValue(text, stringVariableLimit, engineConfiguration());
    }

    /**
     * The configuration of the engine behind the runtime service. The poller runs on its own thread, outside any
     * engine command, so the configuration is read by a command, and only for a text over the limit; it is needed to tell whether the engine can store
     * a JSON object value.
     */
    private ProcessEngineConfigurationImpl engineConfiguration() {
        if (!(runtimeService instanceof ServiceImpl service)) {
            throw new SftpConnectorException("SFTP inbound '" + settings.name() + "': the runtime service is a "
                    + runtimeService.getClass().getName() + ", not an engine service: cannot find the engine's "
                    + "configuration to store a long file name or path as a JSON object value");
        }
        return service.getCommandExecutor().execute(commandContext -> Context.getProcessEngineConfiguration());
    }

    /** Completes a file that is stored at {@code from}: its claim path, or its own path when it was not claimed. */
    private void complete(SftpSession session, Entry entry, String from) {
        switch (settings.completion()) {
            case DELETE -> session.delete(from, false, false);
            case MARK -> session.move(from, uniqueName(session, entry.path(), settings.markSuffix()), false, false);
            case MOVE -> moveToDirectory(session, entry, from, settings.processedDirectory());
        }
    }

    private String moveToDirectory(SftpSession session, Entry entry, String from, String directory) {
        session.mkdir(directory, true, null);
        String target = uniqueName(session, SftpSession.join(directory, entry.name()), "");
        session.move(from, target, false, false);
        return target;
    }

    /**
     * {@code path + suffix}, or {@code path + "." + now + suffix} when that is taken, so nothing is
     * overwritten and a marked file still ends with its suffix.
     */
    private static String uniqueName(SftpSession session, String path, String suffix) {
        String candidate = path + suffix;
        return session.exists(candidate) ? path + "." + System.currentTimeMillis() + suffix : candidate;
    }

    private static String parentOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : slash == 0 ? "/" : path.substring(0, slash);
    }
}

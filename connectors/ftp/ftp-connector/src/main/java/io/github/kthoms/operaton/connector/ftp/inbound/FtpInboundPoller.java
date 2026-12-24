/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.inbound;

import io.github.kthoms.operaton.connector.ftp.CallDeadline;
import io.github.kthoms.operaton.connector.ftp.FtpConnectorException;
import io.github.kthoms.operaton.connector.ftp.FtpResults.Entry;
import io.github.kthoms.operaton.connector.ftp.FtpResults.EntryType;
import io.github.kthoms.operaton.connector.ftp.FtpResults.GetResult;
import io.github.kthoms.operaton.connector.ftp.FtpResults.ListResult;
import io.github.kthoms.operaton.connector.ftp.FtpServer;
import io.github.kthoms.operaton.connector.ftp.FtpSession;
import io.github.kthoms.operaton.connector.ftp.FtpSession.ListOptions;
import io.github.kthoms.operaton.connector.ftp.internal.LongText;
import io.github.kthoms.operaton.connector.ftp.internal.NameFilters;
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
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.ServiceImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Watches a remote directory and, for each new matching file, starts a process instance or
 * correlates a message, according to the {@link FtpInboundSettings}.
 *
 * <p><b>Delivery is at-least-once.</b> A file is moved, deleted or marked only after the engine
 * call returned, so a crash between the two leads to a second process for the same file after the
 * restart. While the poller runs it remembers files whose engine call succeeded and retries only
 * their completion, never the engine call. Use the variables {@code <prefix>Path}, {@code
 * <prefix>Size} and {@code <prefix>ModifiedTime} (or the business key) to detect a duplicate.
 *
 * <p><b>Half-written files</b> are not picked up: a file must have the same size and modification
 * time in {@link FtpInboundSettings#stablePolls() stablePolls} consecutive polls, is checked once
 * more right before it is read, and temporary upload names ({@link
 * FtpInboundSettings#ignoreSuffixes()}) are ignored. A writer that pauses for longer than the poll
 * interval defeats the check; have such writers upload under a temporary name and rename.
 *
 * <p><b>Failures</b>: a file whose engine call or download fails stays where it is and is retried
 * on the next poll. After {@link FtpInboundSettings#maxAttempts() maxAttempts} failures it is
 * quarantined (moved to {@code failedDirectory} or renamed with {@code failedSuffix}) and logged at
 * ERROR. An unreachable server fails the poll, which is logged at ERROR; polling continues.
 *
 * <p><b>Several nodes</b> may poll the same directory: before it dispatches a file, a poller <em>claims</em> it
 * by renaming it atomically to {@code <name>.claim-<id>-<time>} (the id is unique per poller instance, the time is
 * epoch milliseconds), so one node dispatches a file and the others skip it. This needs a server whose rename is
 * atomic and fails when the source is gone (a server that overwrites an existing target on RNTO, or that copies and deletes instead, is not safe for several
 * pollers; the claim name is unique, so this concerns only a name that is taken), and clocks of the nodes that agree to well within {@code claimTimeout}. The claim is
 * released (the file gets its name back) when the download or the engine call fails, so a failed file is retried as
 * described above. The poller renews the claim (renames it to the current time) before the engine call and before
 * each attempt to complete. A claim older than {@code claimTimeout} belongs to a poller that crashed: any poller
 * renames it back (when the original name passes its glob and regex) and the file is dispatched again. Delivery
 * stays at-least-once: if a dispatch plus completion takes longer than {@code claimTimeout}, the file is processed
 * twice, and the slow poller then drops its pending completion with a WARN. Choose {@code claimTimeout} above the
 * longest time a download plus the engine call can take. Names of the form {@code <name>.claim-<8 hex>-<digits>} (a time of more than 18 digits is an expired claim) are
 * reserved for claims. The {@code max-list-entries} cap of the server counts only the files that can be handled
 * (names filtered by glob, regex, suffixes, the processed and failed directories and claims), so a directory full of
 * marked or processed files never starves new ones.
 *
 * <p>Thread-safe: {@link #pollOnce()} calls are serialized. {@link #start()} runs it periodically
 * on one daemon thread; {@link #close()} stops it. The server is not owned and not closed.
 */
public final class FtpInboundPoller implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FtpInboundPoller.class);

    /** Infix of the name a claimed file carries, followed by the id of the claiming poller. */
    private static final String CLAIM_INFIX = ".claim-";

    /** The most digits of a claim time that are parsed; epoch milliseconds have 13 until the year 2286. */
    private static final int MAX_CLAIM_TIME_DIGITS = 18;

    /** A claim name: the original name, {@code .claim-<poller id>-<claim time in epoch milliseconds>}. */
    private static final Pattern CLAIM_NAME = Pattern.compile("(.+)\\.claim-([0-9a-f]{8})-(\\d+)");

    private final FtpServer server;
    private final FtpInboundSettings settings;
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
    public FtpInboundPoller(FtpServer server, FtpInboundSettings settings, RuntimeService runtimeService) {
        this(server, settings, runtimeService, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000 (2000 is the width of
     *     the engine's text column on Oracle, 4000 on the other databases); a longer file name or path is stored
     *     as a JSON object value (needs Spin JSON) and never refuses the file
     */
    public FtpInboundPoller(
            FtpServer server, FtpInboundSettings settings, RuntimeService runtimeService, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.server = Objects.requireNonNull(server, "server");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.runtimeService = Objects.requireNonNull(runtimeService, "runtimeService");
        this.nameFilter = NameFilters.of(settings.glob(), settings.regex());
    }

    /** Starts polling every {@link FtpInboundSettings#pollInterval()}, the first poll immediately. */
    public synchronized void start() {
        if (started.get()) {
            return;
        }
        verifyEngine();
        started.set(true);
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "operaton-ftp-inbound-" + settings.name());
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(
                this::pollScheduled, 0, settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
        LOG.info(
                "FTP inbound poller '{}' started: server '{}', directory '{}', every {}",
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
        LOG.info("FTP inbound poller '{}' stopped", settings.name());
    }

    private void pollScheduled() {
        try {
            pollOnce();
        } catch (RuntimeException e) {
            // the schedule must survive a server outage; the failure is reported at ERROR
            LOG.error(
                    "FTP inbound poll '{}' of '{}' on server '{}' failed: {}",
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
     * @throws FtpConnectorException if the server cannot be reached or the directory cannot be read
     */
    public int pollOnce() {
        pollLock.lock();
        try (Link link = new Link()) {
            return poll(link);
        } finally {
            pollLock.unlock();
        }
    }

    /**
     * The connection of one poll. A session that a timeout, a reset or an abandoned transfer made unusable is
     * replaced by a new one on its next use, so that the claim of the file that failed can still be released and the
     * other files of the poll are still handled.
     */
    private final class Link implements AutoCloseable {
        private FtpSession current;
        // one deadline for the whole poll (call-timeout of the server), shared by every connection of the poll: a
        // server that trickles cannot hold the poller for call-timeout per file
        private final CallDeadline deadline = new CallDeadline(server.config().getCallTimeout());

        boolean expired() {
            return deadline.expired();
        }

        private FtpSession session() {
            if (deadline.expired()) {
                throw cutOff(null);
            }
            if (current != null && !current.isUsable()) {
                LOG.debug("FTP inbound '{}': the connection cannot be used any more, reconnecting", settings.name());
                current.close();
                current = null;
            }
            if (current == null) {
                current = server.open(deadline);
            }
            return current;
        }

        private PollCutOff cutOff(RuntimeException cause) {
            return new PollCutOff(
                    "FTP server '" + server.name() + "': the poll exceeded the call-timeout of " + deadline.limit()
                            + " and its connections were closed",
                    cause);
        }

        /**
         * Runs one call to the server. A failure after the deadline passed is the deadline's doing (it closed the
         * connections), so it is rethrown as {@link PollCutOff}, with the original as its cause; the engine's own
         * failures never pass through here and are never mistaken for it.
         */
        private <T> T call(Supplier<T> call) {
            try {
                return call.get();
            } catch (PollCutOff e) {
                throw e;
            } catch (RuntimeException e) {
                if (deadline.expired()) {
                    throw cutOff(e);
                }
                throw e;
            }
        }

        ListResult list(String path, ListOptions options) {
            return call(() -> session().list(path, options));
        }

        Entry stat(String path) {
            return call(() -> session().stat(path));
        }

        boolean exists(String path) {
            return call(() -> session().exists(path));
        }

        GetResult get(String path, long maxBytes, boolean deleteAfter) {
            return call(() -> session().get(path, maxBytes, deleteAfter));
        }

        void move(String source, String target, boolean createParents, boolean overwrite) {
            call(() -> {
                session().move(source, target, createParents, overwrite);
                return null;
            });
        }

        boolean delete(String path, boolean recursive, boolean ignoreMissing) {
            return call(() -> session().delete(path, recursive, ignoreMissing));
        }

        boolean mkdir(String path, boolean parents) {
            return call(() -> session().mkdir(path, parents));
        }

        @Override
        public void close() {
            try {
                if (current != null) {
                    current.close();
                }
            } finally {
                deadline.cancel();
            }
        }
    }

    private int poll(Link session) {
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
                    "FTP inbound '{}': {} has more files than max-list-entries of server '{}'; the rest is seen once the earlier files are handled",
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
            if (session.expired()) {
                LOG.warn(
                        "FTP inbound '{}': the poll exceeded the call-timeout of server '{}'; the remaining files wait for the next poll",
                        settings.name(),
                        server.name());
                break;
            }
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
        if (System.currentTimeMillis() - claimTime(matcher.group(3))
                <= settings.claimTimeout().toMillis()) {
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

    /**
     * The claim time of a claim name. A claim name is reserved but also whatever a partner or a stray tool uploads, so
     * the digits are bounded: more than 18 cannot be a time in epoch milliseconds and would overflow a {@code long};
     * such a name is a claim that expired long ago (time 0), which a poller takes over like any stale claim.
     */
    static long claimTime(String digits) {
        return digits.length() > MAX_CLAIM_TIME_DIGITS ? 0L : Long.parseLong(digits);
    }

    private static Entry originalOf(Entry claim, String originalName) {
        String directory = parentOf(claim.path());
        String relative = claim.relativePath();
        int slash = relative.lastIndexOf('/');
        String relativeOriginal = slash < 0 ? originalName : relative.substring(0, slash + 1) + originalName;
        return new Entry(
                originalName,
                FtpSession.join(directory, originalName),
                relativeOriginal,
                claim.type(),
                claim.size(),
                claim.modifiedTime());
    }

    /**
     * Gives a stale claim its original name back (a different name when the original is taken again), so that it is
     * dispatched again: at-least-once delivery, the claimant may have crashed after the engine call. Losing the race
     * to another poller is normal.
     */
    private void takeOver(Link session, Entry claim) {
        Matcher matcher = CLAIM_NAME.matcher(claim.name());
        if (!matcher.matches()) {
            throw new IllegalStateException("not a claim name: " + claim.name());
        }
        try {
            String original = uniqueName(session, FtpSession.join(parentOf(claim.path()), matcher.group(1)), "");
            session.move(claim.path(), original, false, false);
            LOG.warn(
                    "FTP inbound '{}': {} was claimed more than {} ago and never completed; its claimant is gone, "
                            + "the file is released as {} and processed again",
                    settings.name(),
                    claim.path(),
                    settings.claimTimeout(),
                    original);
        } catch (FtpConnectorException e) {
            if (session.exists(claim.path())) {
                LOG.error(
                        "FTP inbound '{}': cannot take over the stale claim {}: {}",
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
    private boolean handle(Link session, Entry entry) {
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
                LOG.debug("FTP inbound '{}': {} changed since it was listed, waiting", settings.name(), path);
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
    private int completePending(Link session) {
        int done = 0;
        for (Claimed claimed : List.copyOf(pending.values())) {
            if (completeClaimed(session, claimed)) {
                done++;
            }
        }
        return done;
    }

    private boolean completeClaimed(Link session, Claimed claimed) {
        String path = claimed.entry.path();
        try {
            if (!refresh(session, claimed)) {
                // the claim was taken over (it had grown older than claim-timeout): the file is processed again
                // elsewhere, so there is nothing left to complete and nothing to retry
                pending.remove(path);
                LOG.warn(
                        "FTP inbound '{}': the claim of {} was taken over by another poller before its completion "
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
                    "FTP inbound '{}': the engine call for {} succeeded but the file could not be {}: {}. It stays "
                            + "under the claim name {} and only its completion is retried while the poller runs; "
                            + "after a restart, or on another node, it is released once claim-timeout has passed and processed again "
                            + "(at-least-once delivery)",
                    settings.name(),
                    path,
                    settings.completion() == FtpInboundSettings.Completion.DELETE
                            ? "deleted"
                            : settings.completion() == FtpInboundSettings.Completion.MOVE ? "moved" : "marked",
                    e.getMessage(),
                    claimed.claimPath,
                    e);
            return false;
        }
        pending.remove(path);
        processed.incrementAndGet();
        LOG.debug("FTP inbound '{}': handled {}", settings.name(), path);
        return true;
    }

    /**
     * Claims a file by renaming it atomically to its claim name, so that only one poller dispatches it.
     *
     * @return the claim path, or {@code null} when the file is gone because another poller claimed it
     * @throws FtpConnectorException when the rename failed and the file is still there
     */
    private String claim(Link session, Entry entry) {
        String claimPath = claimName(entry.path());
        try {
            session.move(entry.path(), claimPath, false, false);
            return claimPath;
        } catch (FtpConnectorException e) {
            if (!session.exists(entry.path())) {
                LOG.debug("FTP inbound '{}': {} was claimed by another poller", settings.name(), entry.path());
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
    private boolean refresh(Link session, Claimed claimed) {
        String renewed = claimName(claimed.entry.path());
        if (renewed.equals(claimed.claimPath)) {
            return true;
        }
        try {
            session.move(claimed.claimPath, renewed, false, false);
            claimed.claimPath = renewed;
            return true;
        } catch (FtpConnectorException e) {
            if (!session.exists(claimed.claimPath)) {
                return false;
            }
            throw e;
        }
    }

    /** Gives a claimed file its name back so that the next poll sees it again. */
    private void release(Link session, Claimed claimed) {
        try {
            releaseNow(session, claimed);
        } catch (PollCutOff e) {
            LOG.warn(
                    "FTP inbound '{}': the poll was cut off before {} could be released, it stays under the claim name {} until claim-timeout has passed and a poller takes it over",
                    settings.name(),
                    claimed.entry.path(),
                    claimed.claimPath);
        }
    }

    private void releaseNow(Link session, Claimed claimed) {
        String path = claimed.entry.path();
        try {
            session.move(claimed.claimPath, path, false, false);
        } catch (PollCutOff e) {
            throw e;
        } catch (RuntimeException e) {
            if (!session.exists(claimed.claimPath)) {
                LOG.warn(
                        "FTP inbound '{}': the claim {} of {} is gone, another poller took it over",
                        settings.name(),
                        claimed.claimPath,
                        path);
                return;
            }
            LOG.error(
                    "FTP inbound '{}': cannot give {} its name back, it stays under the claim name {} until "
                            + "claim-timeout has passed and a poller takes it over: {}",
                    settings.name(),
                    path,
                    claimed.claimPath,
                    e.getMessage(),
                    e);
        }
    }

    private boolean fileFailed(Link session, Entry entry, RuntimeException e) {
        if (e instanceof PollCutOff) {
            // the server was too slow for the whole poll: that is not the file's fault and does not count against it.
            // Only a failure of a call to the server is classified so; an engine failure that happens after the
            // deadline is the file's and is counted.
            LOG.error(
                    "FTP inbound '{}': handling {} was cut off by the call-timeout of server '{}'; it is tried again in the next poll: {}",
                    settings.name(),
                    entry.path(),
                    server.name(),
                    e.getMessage());
            return false;
        }
        failed.incrementAndGet();
        int count = attempts.merge(entry.path(), 1, Integer::sum);
        LOG.error(
                "FTP inbound '{}': handling {} failed (attempt {} of {}): {}",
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

    private void quarantine(Link session, Entry entry) {
        try {
            String target;
            if (settings.failedDirectory() != null) {
                target = moveToDirectory(session, entry, entry.path(), settings.failedDirectory());
            } else {
                target = uniqueName(session, entry.path(), settings.failedSuffix());
                session.move(entry.path(), target, false, false);
            }
            LOG.error(
                    "FTP inbound '{}': giving up on {} after {} failed attempts, quarantined as {}; fix the cause and "
                            + "move the file back to retry",
                    settings.name(),
                    entry.path(),
                    settings.maxAttempts(),
                    target);
            observed.remove(entry.path());
            attempts.remove(entry.path());
        } catch (RuntimeException e) {
            LOG.error(
                    "FTP inbound '{}': cannot quarantine {}, it stays where it is: {}",
                    settings.name(),
                    entry.path(),
                    e.getMessage(),
                    e);
        }
    }

    private void dispatch(Link session, Claimed claimed) {
        Entry entry = claimed.entry;
        String businessKey = businessKey(entry);
        Map<String, Object> variables = variables(session, entry, claimed.claimPath);
        // the download may have taken long: renew the claim for the engine call, and do not dispatch a file whose
        // claim was taken over meanwhile
        if (!refresh(session, claimed)) {
            throw new FtpConnectorException("The claim of a file in '" + settings.name()
                    + "' was taken over by another poller during the download (claim-timeout "
                    + settings.claimTimeout() + " is too short); not dispatched");
        }
        String message = settings.messageName();
        String definition = settings.processDefinitionKey();
        if (message == null) {
            runtimeService.startProcessInstanceByKey(definition, businessKey, variables);
            return;
        }
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(message);
        if (definition == null) {
            // message only: the file name chooses the business key, so whoever can write a file to the directory
            // chooses which waiting instance of any process receives the message (see the README)
            builder.processInstanceBusinessKey(businessKey);
        } else {
            // both: a file with the business key of a running instance of that process continues it, any other starts
            // one. The correlation is restricted to that instance, so an instance of another process that waits for
            // the same message under the same business key is never reached.
            List<ProcessInstance> running = runtimeService
                    .createProcessInstanceQuery()
                    .processDefinitionKey(definition)
                    .processInstanceBusinessKey(businessKey)
                    .active()
                    .list();
            if (running.isEmpty()) {
                runtimeService.startProcessInstanceByKey(definition, businessKey, variables);
                return;
            }
            if (running.size() > 1) {
                throw new FtpConnectorException("More than one running instance of the process '" + definition
                        + "' has the business key of a file in '" + settings.name()
                        + "': the message cannot be correlated to one of them");
            }
            builder.processInstanceId(running.get(0).getId());
        }
        // A correlation must only ever reach a waiting instance. Without this the engine falls back to a message
        // START event of the same name when no execution matches, and a file meant for a waiting instance would
        // start a process.
        executionsOnly(builder);
        builder.setVariables(variables).correlateWithResult();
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
            throw new FtpConnectorException("A file name does not match the businessKeyPattern '"
                    + settings.businessKeyPattern().pattern() + "'");
        }
        return matcher.group(1);
    }

    private Map<String, Object> variables(Link session, Entry entry, String readPath) {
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
        if (settings.content() == FtpInboundSettings.Content.FILE) {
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
            throw new FtpConnectorException("FTP inbound '" + settings.name() + "': the runtime service is a "
                    + runtimeService.getClass().getName() + ", not an engine service: cannot find the engine's "
                    + "configuration to store a long file name or path as a JSON object value");
        }
        return service.getCommandExecutor().execute(commandContext -> Context.getProcessEngineConfiguration());
    }

    /** Completes a file that is stored at {@code from}: its claim path, or its own path when it was not claimed. */
    private void complete(Link session, Entry entry, String from) {
        switch (settings.completion()) {
            case DELETE -> session.delete(from, false, false);
            case MARK -> session.move(from, uniqueName(session, entry.path(), settings.markSuffix()), false, false);
            case MOVE -> moveToDirectory(session, entry, from, settings.processedDirectory());
        }
    }

    private String moveToDirectory(Link session, Entry entry, String from, String directory) {
        session.mkdir(directory, true);
        String target = uniqueName(session, FtpSession.join(directory, entry.name()), "");
        session.move(from, target, false, false);
        return target;
    }

    /**
     * {@code path + suffix}, or {@code path + "." + now + suffix} when that is taken, so nothing is
     * overwritten and a marked file still ends with its suffix.
     */
    private static String uniqueName(Link session, String path, String suffix) {
        String candidate = path + suffix;
        return session.exists(candidate) ? path + "." + System.currentTimeMillis() + suffix : candidate;
    }

    private static String parentOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : slash == 0 ? "/" : path.substring(0, slash);
    }

    /** A call to the server failed because the poll's deadline closed the connections. */
    static final class PollCutOff extends FtpConnectorException {
        private static final long serialVersionUID = 1L;

        PollCutOff(String message, Throwable cause) {
            super(message, cause);
        }
    }
}

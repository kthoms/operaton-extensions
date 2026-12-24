/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import io.github.kthoms.operaton.connector.git.GitLimitExceededException;
import io.github.kthoms.operaton.connector.git.GitRepositories;
import io.github.kthoms.operaton.connector.git.GitRepository;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.eclipse.jgit.api.FetchCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.LogCommand;
import org.eclipse.jgit.api.MergeCommand;
import org.eclipse.jgit.api.MergeResult;
import org.eclipse.jgit.api.PushCommand;
import org.eclipse.jgit.api.ResetCommand;
import org.eclipse.jgit.api.Status;
import org.eclipse.jgit.api.errors.EmptyCommitException;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.InvalidRemoteException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.errors.NoRemoteRepositoryException;
import org.eclipse.jgit.errors.TransportException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevObject;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.transport.FetchResult;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.transport.RemoteConfig;
import org.eclipse.jgit.transport.RemoteRefUpdate;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Git operations, shared by the connectors and the delegate: parameters in, result parameters
 * out. Every failure is a {@link GitConnectorException} (or a {@link BpmnError} where the call asked
 * for one), whose message names the operation, the parameter or the limit, never a value, a URL or
 * text the remote sent. Library exceptions are not chained: their class name is logged. Stateless;
 * the workspaces serialise operations on one workspace. Not API; the parameters and results are
 * documented in the README.
 */
public final class GitActions {

    private static final Logger LOG = LoggerFactory.getLogger(GitActions.class);

    /** The default BPMN error code of a push the remote rejected, with {@code onRejected=bpmn-error}. */
    public static final String PUSH_REJECTED_CODE = "GIT_PUSH_REJECTED";

    /** The default BPMN error code of a file that does not exist, with {@code onMissing=bpmn-error}. */
    public static final String FILE_NOT_FOUND_CODE = "GIT_FILE_NOT_FOUND";

    /** The result keys that hold text which may be longer than the string variable limit. */
    public static final Set<String> TEXT_RESULTS = Set.of("content", "commits");

    private static final Pattern REF_NAME = Pattern.compile("[A-Za-z0-9._/-]{1,200}");
    /** The result of {@code git-push}; written as null when the confirmed push's result cannot be read. */
    static final List<String> PUSH_RESULT_NAMES = List.of("branch", "tag", "commitId", "upToDate");

    private static final Pattern REVISION = Pattern.compile("[A-Za-z0-9._/@^~-]{1,200}");
    private static final String ORIGIN_HEADS = "refs/remotes/origin/";

    private GitActions() {}

    /**
     * Runs one operation.
     *
     * @param registry the repositories and workspaces of the engine
     * @param parameters the call's parameters
     * @param strict refuse parameters the operation does not know (the connector, whose request has
     *     only the modelled input parameters); the delegate cannot, a task's local variables include
     *     for example the multi-instance loop variables
     * @return the result parameters; the entries in {@link #TEXT_RESULTS} may be longer than the
     *     string variable limit
     */
    public static Map<String, Object> execute(
            GitOperation operation, GitRepositories registry, Map<String, Object> parameters, boolean strict) {
        return execute(operation, registry, parameters, strict, 0);
    }

    /**
     * Runs one operation like {@link #execute(GitOperation, GitRepositories, Map, boolean)} and fails when a text
     * result is longer than {@code storableLimit} (0: no check), so that the failure carries the same lead as every
     * other one.
     */
    public static Map<String, Object> execute(
            GitOperation operation,
            GitRepositories registry,
            Map<String, Object> parameters,
            boolean strict,
            int storableLimit) {
        long startNanos = System.nanoTime();
        GitParams params = new GitParams(operation.id(), parameters);
        params.rejectCredentials();
        if (strict) {
            params.rejectUnknown(operation.parameters());
        }
        String[] repositoryName = new String[1];
        try {
            Map<String, Object> result = switch (operation) {
                case CLONE -> cloneRepository(registry, params, repositoryName, startNanos);
                case CLEANUP -> cleanup(registry, params);
                default -> onWorkspace(operation, registry, params, repositoryName, startNanos);
            };
            if (storableLimit > 0) {
                requireStorable(operation, result, storableLimit);
            }
            return result;
        } catch (GitConnectorException e) {
            throw qualified(operation.id(), repositoryName[0], e);
        }
    }

    /**
     * The one place that gives every failure the same lead: the operation id and, once known, the repository. A
     * message that starts with the operation id keeps its text after {@code "<id>: "}; a failure that already names
     * the repository ({@code "<id> failed on repository"}) is left as it is. The class and the cause are kept.
     */
    static GitConnectorException qualified(String operationId, String repositoryName, GitConnectorException e) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (message.startsWith(operationId + " failed on repository")
                || message.startsWith(operationId + " on repository")) {
            return e;
        }
        String rest = message.startsWith(operationId + ": ") ? message.substring(operationId.length() + 2) : message;
        if (repositoryName == null && message.startsWith(operationId)) {
            return e;
        }
        String lead = operationId + (repositoryName == null ? "" : " on repository '" + repositoryName + "'") + ": ";
        GitConnectorException copy = e instanceof GitLimitExceededException
                ? new GitLimitExceededException(lead + rest, e.getCause())
                : new GitConnectorException(lead + rest, e.getCause());
        copy.setStackTrace(e.getStackTrace());
        return copy;
    }

    /**
     * The connector maps its response through output parameters, which cannot convert a long text into a variable
     * the database can hold: such a text fails the call, and the delegate stores it.
     */
    private static void requireStorable(GitOperation operation, Map<String, Object> result, int limit) {
        for (String key : TEXT_RESULTS) {
            if (result.get(key) instanceof String text && text.length() > limit) {
                throw new GitLimitExceededException(operation.id() + ": the result '" + key + "' has " + text.length()
                        + " characters, more than the string-variable-limit of " + limit
                        + "; the connector cannot store it, use the delegate (it stores longer text as JSON) or lower the"
                        + " limits that bound the text (max-file-bytes, max-log-entries, maxCount)");
            }
        }
    }

    private static Map<String, Object> onWorkspace(
            GitOperation operation,
            GitRepositories registry,
            GitParams params,
            String[] repositoryName,
            long startNanos) {
        Workspaces.Workspace workspace = registry.workspaces().open(params.requiredString("workspace"));
        GitRepository repository = repositoryOf(registry, workspace);
        repositoryName[0] = repository.name();
        Action action = switch (operation) {
            case PULL -> (w, r) -> pull(w, r, startNanos);
            case READ_FILE -> (w, r) -> readFile(params, w, r);
            case WRITE_FILE -> (w, r) -> writeFile(params, w, r);
            case COMMIT -> (w, r) -> commitChanges(params, w, r);
            case TAG -> (w, r) -> tag(params, w, r);
            case PUSH -> (w, r) -> push(registry, params, w, r, startNanos);
            case LOG -> (w, r) -> log(params, w, r);
            default -> throw new IllegalStateException("not a workspace operation: " + operation);
        };
        return registry.workspaces().locked(workspace, repository.settings().operationTimeout(), () -> {
            try {
                // opened again under the lock: a cleanup that ran while this call waited has removed it
                return action.run(registry.workspaces().open(workspace.id()), repository);
            } catch (GitConnectorException | BpmnError e) {
                throw e;
            } catch (GitAPIException | IOException | JGitInternalException e) {
                throw failure(operation.id(), repository, e);
            }
        });
    }

    /** One operation on a workspace; the library's checked exceptions are mapped by the caller. */
    @FunctionalInterface
    private interface Action {
        Map<String, Object> run(Workspaces.Workspace workspace, GitRepository repository)
                throws GitAPIException, IOException;
    }

    private static GitRepository repositoryOf(GitRepositories registry, Workspaces.Workspace workspace) {
        try {
            return registry.repository(workspace.repository());
        } catch (GitConnectorException e) {
            throw new GitConnectorException(
                    "the workspace belongs to a repository that is no longer configured;" + " run git-clone again", e);
        }
    }

    // ---------------------------------------------------------------- clone

    private static Map<String, Object> cloneRepository(
            GitRepositories registry, GitParams params, String[] repositoryName, long startNanos) {
        GitRepository repository = registry.repository(params.string("repository"));
        repositoryName[0] = repository.name();
        GitRepository.Settings settings = repository.settings();
        String branch = params.string("branch");
        if (branch != null) {
            requireBranchName("branch", branch);
        }
        Integer requested = params.integer("depth");
        int depth = requested == null ? settings.cloneDepth() : requested;
        if (depth < 1 || depth > settings.maxCloneDepth()) {
            throw new GitLimitExceededException("parameter 'depth' must be between 1 and " + settings.maxCloneDepth()
                    + " (property max-clone-depth)");
        }
        Workspaces.Workspace workspace = registry.workspaces().create(repository.name());
        try {
            return registry.workspaces().locked(workspace, settings.operationTimeout(), () -> {
                try {
                    return doClone(repository, workspace, branch, depth, startNanos);
                } catch (GitConnectorException e) {
                    throw e;
                } catch (GitAPIException | IOException | JGitInternalException e) {
                    throw failure(GitOperation.CLONE.id(), repository, e);
                }
            });
        } catch (RuntimeException e) {
            removeAfterFailure(registry, workspace, settings.operationTimeout());
            throw e;
        }
    }

    private static Map<String, Object> doClone(
            GitRepository repository, Workspaces.Workspace workspace, String branch, int depth, long startNanos)
            throws GitAPIException, IOException {
        GitRepository.Settings settings = repository.settings();
        BoundedProgress progress =
                new BoundedProgress(workspace.dir(), settings.maxCloneBytes(), settings.operationTimeout(), startNanos);
        try (Git git = Git.init()
                .setDirectory(workspace.work().toFile())
                .setInitialBranch("main")
                .call()) {
            Repository repo = git.getRepository();
            harden(repo, workspace, repository);
            String spec = branch == null
                    ? "+refs/heads/*:" + ORIGIN_HEADS + "*"
                    : "+refs/heads/" + branch + ":" + ORIGIN_HEADS + branch;
            FetchResult fetched = fetch(git, repository, spec, depth, progress, GitOperation.CLONE.id());
            String name = branch != null ? branch : defaultBranch(repo, fetched);
            ObjectId tip = repo.resolve(ORIGIN_HEADS + name);
            if (tip == null) {
                throw new GitConnectorException(
                        "git-clone: the branch named by parameter 'branch' does not exist on the remote");
            }
            checkTree(repo, tip, settings);
            RefUpdate branchRef = repo.updateRef("refs/heads/" + name);
            branchRef.setNewObjectId(tip);
            RefUpdate.Result created = branchRef.update();
            if (created != RefUpdate.Result.NEW) {
                throw new GitConnectorException("git-clone: the local branch could not be created (" + created + ")");
            }
            RefUpdate head = repo.updateRef(Constants.HEAD);
            head.disableRefLog();
            head.link("refs/heads/" + name);
            StoredConfig config = repo.getConfig();
            config.setString("branch", name, "remote", "origin");
            config.setString("branch", name, "merge", "refs/heads/" + name);
            config.save();
            git.reset().setMode(ResetCommand.ResetType.HARD).call();
            checkWorkingTree(workspace.work(), settings);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("workspace", workspace.id());
            result.put("repository", repository.name());
            result.put("branch", name);
            result.put("commitId", tip.getName());
            return result;
        }
    }

    /**
     * Opens the workspace's repository and applies the hardened settings again: whatever the
     * repository's own configuration says, no hook runs and no redirect is followed.
     */
    private static Git openHardened(Workspaces.Workspace workspace, GitRepository repository) throws IOException {
        Git git = Git.open(workspace.work().toFile());
        try {
            harden(git.getRepository(), workspace, repository);
            return git;
        } catch (IOException | RuntimeException e) {
            git.close();
            throw e;
        }
    }

    /** Settings of the workspace's repository that no user or system configuration may change. */
    private static void harden(Repository repo, Workspaces.Workspace workspace, GitRepository repository)
            throws IOException {
        StoredConfig config = repo.getConfig();
        // no hook runs: the hooks path is a directory that never exists, whatever the engine user's gitconfig says
        config.setString("core", null, "hooksPath", workspace.noHooks().toString());
        config.setString("core", null, "autocrlf", "false");
        config.setBoolean("commit", null, "gpgsign", false);
        config.setBoolean("tag", null, "gpgsign", false);
        // a redirect could send the token to another host, and TLS is always verified: also in every URL specific
        // http.<url>.* subsection, which the engine user's or the system's Git configuration may define (a value
        // set in the workspace's own configuration wins over the inherited one)
        config.setString("http", null, "followRedirects", "false");
        config.setBoolean("http", null, "sslVerify", true);
        neutraliseHttpExtras(config, null);
        for (String subsection : config.getSubsections("http")) {
            config.setString("http", subsection, "followRedirects", "false");
            config.setBoolean("http", subsection, "sslVerify", true);
            neutraliseHttpExtras(config, subsection);
        }
        // every received object is checked for a well-formed structure (no .git entries, no path tricks); the
        // connectivity check of setCheckFetchedObjects would fail every shallow fetch
        config.setBoolean("fetch", null, "fsckObjects", true);
        neutraliseFsck(config);
        config.setString("remote", "origin", "url", repository.remoteUrl());
        // the push goes where the clone came from: no rewritten, separate push or proxied URL
        for (String rewrite : config.getSubsections("url")) {
            config.unsetSection("url", rewrite);
        }
        config.unset("remote", "origin", "pushurl");
        config.unset("remote", "origin", "pushInsteadOf");
        // no external program serves the remote: the defaults override an inherited uploadpack or receivepack
        config.setString("remote", "origin", "uploadpack", "git-upload-pack");
        config.setString("remote", "origin", "receivepack", "git-receive-pack");
        // no program runs for a content filter, whatever a .gitattributes file of the remote selects
        FilterGuard.neutralise(config);
        config.save();
        // an empty value is an empty-list marker (null) only once it is parsed from text, and that is what resets an
        // inherited extraHeader: parse the saved text, so the configuration the transport reads is the file's
        try {
            config.fromText(config.toText());
        } catch (ConfigInvalidException e) {
            throw new IOException("the Git configuration of repository '" + repository.name() + "' cannot be read", e);
        }
        requireConfiguredRemote(config, repository);
    }

    /**
     * An empty {@code extraHeader} resets the header list and an empty {@code cookieFile} is no cookie file (JGit's
     * HttpConfig), so a header (an {@code Authorization} for another server) or a cookie jar of the engine user's
     * Git configuration is never sent to or written by this repository's remote. Proxies are not a Git setting for
     * JGit: the JVM's ProxySelector applies (see the README).
     */
    private static void neutraliseHttpExtras(StoredConfig config, String subsection) {
        config.setString("http", subsection, "extraHeader", "");
        config.setString("http", subsection, "cookieFile", "");
        config.setBoolean("http", subsection, "saveCookies", false);
    }

    /** No inherited fsck setting weakens the check of received objects: no skip list, every message id an error. */
    private static void neutraliseFsck(StoredConfig config) {
        config.setString("fsck", null, "skipList", "");
        config.setBoolean("fsck", null, "allowLeadingZeroFileMode", false);
        config.setBoolean("fsck", null, "allowInvalidPersonIdent", false);
        for (String name : config.getNames("fsck", true)) {
            if (!FSCK_OPTIONS.contains(name.toLowerCase(Locale.ROOT))) {
                config.setString("fsck", null, name, "error");
            }
        }
    }

    private static final Set<String> FSCK_OPTIONS =
            Set.of("skiplist", "allowleadingzerofilemode", "allowinvalidpersonident", "safeforwindows", "safeformacos");

    /**
     * The inherited configuration (the engine user's and the system's) cannot be edited from here, so what it
     * could change is checked instead: the remote {@code origin} must resolve to exactly the configured URL,
     * fetching and pushing. A {@code url.<base>.insteadOf} or {@code pushInsteadOf} that rewrites it, an
     * inherited {@code remote.origin.url} or {@code pushurl} stops the call before anything is sent.
     */
    private static void requireConfiguredRemote(StoredConfig config, GitRepository repository) {
        try {
            RemoteConfig remote = new RemoteConfig(config, "origin");
            URIish expected = new URIish(repository.remoteUrl());
            boolean pushOk =
                    remote.getPushURIs().isEmpty() || remote.getPushURIs().equals(List.of(expected));
            if (!remote.getURIs().equals(List.of(expected)) || !pushOk) {
                throw new GitConnectorException("the Git configuration of the engine's operating-system user or the"
                        + " system (url.<base>.insteadOf, pushInsteadOf, remote.origin.url, remote.origin.pushurl)"
                        + " changes where repository '" + repository.name() + "' is fetched from or pushed to; the"
                        + " connector refuses to use it: remove that setting or run the engine with another HOME");
            }
        } catch (URISyntaxException e) {
            throw new GitConnectorException(
                    "the Git configuration of the engine's operating-system user or the"
                            + " system defines a remote that cannot be parsed (repository '" + repository.name() + "')",
                    SanitisedCause.of(e));
        }
    }

    private static FetchResult fetch(
            Git git, GitRepository repository, String refSpec, int depth, BoundedProgress progress, String operation)
            throws GitAPIException {
        GitRepository.Settings settings = repository.settings();
        // the deadline of the whole call: a lock wait or an earlier step has already used part of it
        if (progress.isCancelled()) {
            throw progress.violation();
        }
        FetchCommand fetch = git.fetch()
                .setRemote("origin")
                .setRefSpecs(new RefSpec(refSpec))
                .setTimeout(secondsLeft(settings, progress))
                .setProgressMonitor(progress)
                .setRemoveDeletedRefs(true)
                .setCredentialsProvider(repository.credentials())
                .setTransportConfigCallback(repository.transportCallback());
        if (depth > 0) {
            fetch.setDepth(depth);
        }
        try {
            return fetch.call();
        } catch (GitAPIException | JGitInternalException e) {
            if (progress.violation() != null) {
                throw progress.violation();
            }
            throw failure(operation, repository, e);
        }
    }

    private static String defaultBranch(Repository repo, FetchResult fetched) throws IOException {
        Ref head = fetched.getAdvertisedRef(Constants.HEAD);
        if (head != null && head.isSymbolic() && head.getTarget().getName().startsWith(Constants.R_HEADS)) {
            return head.getTarget().getName().substring(Constants.R_HEADS.length());
        }
        if (head != null && head.getObjectId() != null) {
            for (String candidate : List.of("main", "master")) {
                ObjectId tip = repo.resolve(ORIGIN_HEADS + candidate);
                if (head.getObjectId().equals(tip)) {
                    return candidate;
                }
            }
        }
        throw new GitConnectorException(
                "git-clone: the remote's default branch cannot be determined; set parameter 'branch'");
    }

    // ----------------------------------------------------------------- pull

    private static Map<String, Object> pull(Workspaces.Workspace workspace, GitRepository repository, long startNanos)
            throws GitAPIException, IOException {
        GitRepository.Settings settings = repository.settings();
        try (Git git = openHardened(workspace, repository)) {
            Repository repo = git.getRepository();
            String branch = currentBranch(repo, "git-pull");
            ObjectId before = repo.resolve(Constants.HEAD);
            BoundedProgress progress = new BoundedProgress(
                    workspace.dir(), settings.maxCloneBytes(), settings.operationTimeout(), startNanos);
            fetch(
                    git,
                    repository,
                    "+refs/heads/" + branch + ":" + ORIGIN_HEADS + branch,
                    0,
                    progress,
                    GitOperation.PULL.id());
            ObjectId tip = repo.resolve(ORIGIN_HEADS + branch);
            if (tip == null) {
                throw new GitConnectorException("git-pull: the branch no longer exists on the remote");
            }
            checkTree(repo, tip, settings);
            MergeResult merge = git.merge()
                    .include(tip)
                    .setFastForward(MergeCommand.FastForwardMode.FF_ONLY)
                    .setCommit(false)
                    .call();
            MergeResult.MergeStatus status = merge.getMergeStatus();
            if (status != MergeResult.MergeStatus.FAST_FORWARD
                    && status != MergeResult.MergeStatus.ALREADY_UP_TO_DATE) {
                throw new GitConnectorException(
                        "git-pull: the workspace cannot be fast-forwarded to the remote branch (" + status
                                + "): the histories diverged or local changes are in the way");
            }
            checkWorkingTree(workspace.work(), settings);
            ObjectId after = repo.resolve(Constants.HEAD);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("updated", !after.equals(before));
            result.put("branch", branch);
            result.put("commitId", after.getName());
            return result;
        }
    }

    // ------------------------------------------------------------ read/write

    private static Map<String, Object> readFile(
            GitParams params, Workspaces.Workspace workspace, GitRepository repository) throws IOException {
        String path = params.requiredString("path");
        String onMissing = enumeration(params, "onMissing", "fail", "fail", "bpmn-error", "return");
        int max = repository.settings().maxFileBytes();
        Path file = WorkspacePaths.resolve(workspace.work(), "path", path, false);
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return missing(params, onMissing);
        }
        if (!attributes.isRegularFile()) {
            throw new GitConnectorException("git-read-file: parameter 'path' is not a regular file");
        }
        if (attributes.size() > max) {
            throw new GitLimitExceededException(
                    "git-read-file: the file is larger than " + max + " bytes (property max-file-bytes)");
        }
        byte[] data;
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            data = in.readNBytes(max + 1);
        }
        if (data.length > max) {
            throw new GitLimitExceededException(
                    "git-read-file: the file is larger than " + max + " bytes (property max-file-bytes)");
        }
        String content;
        try {
            content = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new GitConnectorException("git-read-file: the file is not valid UTF-8 text", SanitisedCause.of(e));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exists", true);
        result.put("content", content);
        result.put("size", (long) data.length);
        return result;
    }

    private static Map<String, Object> missing(GitParams params, String onMissing) {
        switch (onMissing) {
            case "bpmn-error":
                String code = params.string("errorCode");
                throw new BpmnError(
                        code == null ? FILE_NOT_FOUND_CODE : code, "git-read-file: the file does not exist");
            case "return":
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("exists", false);
                return result;
            default:
                throw new GitConnectorException("git-read-file: the file does not exist");
        }
    }

    private static Map<String, Object> writeFile(
            GitParams params, Workspaces.Workspace workspace, GitRepository repository)
            throws GitAPIException, IOException {
        GitRepository.Settings settings = repository.settings();
        String path = params.requiredString("path");
        String content = params.rawString("content");
        if (content == null) {
            throw new GitConnectorException(
                    "git-write-file: parameter 'content' is required (an empty text writes an empty file)");
        }
        String message = params.rawString("commitMessage");
        if (message != null && message.isBlank()) {
            message = null;
        }
        if (message != null) {
            checkMessage("commitMessage", message, settings);
            requireIdentity(repository, "git-write-file");
        }
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        if (data.length > settings.maxFileBytes()) {
            throw new GitLimitExceededException("git-write-file: the content is larger than " + settings.maxFileBytes()
                    + " bytes (property max-file-bytes)");
        }
        Path file = WorkspacePaths.resolve(workspace.work(), "path", path, true);
        boolean isNew = !Files.exists(file, LinkOption.NOFOLLOW_LINKS);
        if (!isNew && !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new GitConnectorException("git-write-file: parameter 'path' is not a regular file");
        }
        if (isNew && countFiles(workspace.work(), settings.maxFiles()) >= settings.maxFiles()) {
            throw new GitLimitExceededException("git-write-file: the working tree already holds " + settings.maxFiles()
                    + " files (property max-files)");
        }
        Files.write(
                file,
                data,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("bytesWritten", data.length);
        if (message != null) {
            try (Git git = openHardened(workspace, repository)) {
                Map<String, Object> commit = commit(git, repository, message, List.of(path), path);
                result.putAll(commit);
            }
        }
        return result;
    }

    // --------------------------------------------------------------- commit

    private static Map<String, Object> commitChanges(
            GitParams params, Workspaces.Workspace workspace, GitRepository repository)
            throws GitAPIException, IOException {
        String message = params.rawString("message");
        if (message == null || message.isBlank()) {
            throw new GitConnectorException("git-commit: parameter 'message' is required");
        }
        checkMessage("message", message, repository.settings());
        requireIdentity(repository, "git-commit");
        List<String> paths = params.stringList("paths");
        if (paths != null) {
            if (paths.isEmpty()) {
                paths = null;
            } else {
                if (paths.size() > repository.settings().maxFiles()) {
                    throw new GitLimitExceededException("git-commit: parameter 'paths' lists more than "
                            + repository.settings().maxFiles() + " paths (property max-files)");
                }
                for (String path : paths) {
                    WorkspacePaths.check("paths", path);
                }
            }
        }
        try (Git git = openHardened(workspace, repository)) {
            return commit(git, repository, message, paths, null);
        }
    }

    /**
     * Stages {@code paths} (everything when {@code null}) and commits what changed; nothing changed is
     * {@code committed=false}, which is what makes a retried step harmless.
     */
    private static Map<String, Object> commit(
            Git git, GitRepository repository, String message, List<String> paths, String only)
            throws GitAPIException, IOException {
        List<String> patterns = paths == null ? List.of(".") : paths;
        var add = git.add();
        var update = git.add().setUpdate(true);
        for (String pattern : patterns) {
            add.addFilepattern(pattern);
            update.addFilepattern(pattern);
        }
        add.call();
        update.call();
        Status status = git.status().call();
        boolean changed = !status.getAdded().isEmpty()
                || !status.getChanged().isEmpty()
                || !status.getRemoved().isEmpty();
        Map<String, Object> result = new LinkedHashMap<>();
        if (!changed) {
            result.put("committed", false);
            result.put("commitId", git.getRepository().resolve(Constants.HEAD).getName());
            return result;
        }
        PersonIdent identity = repository.identity();
        var commit = git.commit()
                .setMessage(message)
                .setAuthor(identity)
                .setCommitter(identity)
                .setSign(false)
                .setNoVerify(true)
                .setAllowEmpty(false);
        if (only != null) {
            commit.setOnly(only);
        }
        try {
            RevCommit created = commit.call();
            result.put("committed", true);
            result.put("commitId", created.getName());
        } catch (EmptyCommitException e) {
            result.put("committed", false);
            result.put("commitId", git.getRepository().resolve(Constants.HEAD).getName());
        }
        return result;
    }

    // ------------------------------------------------------------------ tag

    private static Map<String, Object> tag(GitParams params, Workspaces.Workspace workspace, GitRepository repository)
            throws GitAPIException, IOException {
        String name = params.requiredString("name");
        requireRefName("name", name);
        if (!Repository.isValidRefName(Constants.R_TAGS + name)) {
            throw new GitConnectorException("git-tag: parameter 'name' is not a valid tag name");
        }
        String revision = params.string("ref");
        if (revision != null && !REVISION.matcher(revision).matches()) {
            throw new GitConnectorException("git-tag: parameter 'ref' is not a branch, tag or commit name");
        }
        String message = params.rawString("message");
        if (message != null && message.isBlank()) {
            message = null;
        }
        if (message != null) {
            checkMessage("message", message, repository.settings());
        }
        requireIdentity(repository, "git-tag");
        try (Git git = openHardened(workspace, repository);
                RevWalk walk = new RevWalk(git.getRepository())) {
            Repository repo = git.getRepository();
            ObjectId target = resolveCommit(repo, "git-tag", "ref", revision == null ? Constants.HEAD : revision);
            if (target == null) {
                throw new GitConnectorException("git-tag: parameter 'ref' does not name a commit of this workspace"
                        + " (a shallow clone holds only the most recent history)");
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("tag", name);
            result.put("commitId", target.getName());
            Ref existing = repo.findRef(Constants.R_TAGS + name);
            if (existing != null) {
                ObjectId peeled = repo.getRefDatabase().peel(existing).getPeeledObjectId();
                ObjectId points = peeled != null ? peeled : existing.getObjectId();
                if (!target.equals(points)) {
                    throw new GitConnectorException(
                            "git-tag: the tag already exists and points to another commit;" + " tags are never moved");
                }
                result.put("created", false);
                return result;
            }
            RevObject object = walk.parseAny(target);
            var tagCommand = git.tag()
                    .setName(name)
                    .setObjectId(object)
                    .setSigned(false)
                    .setForceUpdate(false)
                    .setAnnotated(message != null);
            if (message != null) {
                tagCommand.setMessage(message).setTagger(repository.identity());
            }
            tagCommand.call();
            result.put("created", true);
            return result;
        }
    }

    // ----------------------------------------------------------------- push

    private static Map<String, Object> push(
            GitRepositories registry,
            GitParams params,
            Workspaces.Workspace workspace,
            GitRepository repository,
            long startNanos)
            throws GitAPIException, IOException {
        GitRepository.Settings settings = repository.settings();
        String branchParam = params.string("branch");
        String tagParam = params.string("tag");
        String onRejected = enumeration(params, "onRejected", "fail", "fail", "bpmn-error");
        if (branchParam != null) {
            requireBranchName("branch", branchParam);
        }
        if (tagParam != null) {
            requireRefName("tag", tagParam);
        }
        try (Git git = openHardened(workspace, repository)) {
            Repository repo = git.getRepository();
            String branch;
            if (branchParam != null) {
                branch = branchParam;
            } else if (tagParam == null) {
                branch = currentBranch(repo, "git-push");
            } else {
                branch = null;
            }
            List<RefSpec> specs = new ArrayList<>();
            ObjectId commit = null;
            if (branch != null) {
                commit = repo.resolve(Constants.R_HEADS + branch);
                if (commit == null) {
                    throw new GitConnectorException(
                            "git-push: parameter 'branch' does not name a local branch of this workspace");
                }
                specs.add(new RefSpec(Constants.R_HEADS + branch + ":" + Constants.R_HEADS + branch));
            }
            if (tagParam != null) {
                Ref tagRef = repo.findRef(Constants.R_TAGS + tagParam);
                if (tagRef == null) {
                    throw new GitConnectorException("git-push: parameter 'tag' does not name a tag of this workspace");
                }
                ObjectId peeled = repo.getRefDatabase().peel(tagRef).getPeeledObjectId();
                commit = peeled != null ? peeled : tagRef.getObjectId();
                specs.add(new RefSpec(Constants.R_TAGS + tagParam + ":" + Constants.R_TAGS + tagParam));
            }
            String commitId = commit.getName();
            // The branch goes first and the tag only after the remote accepted it: a rejected branch must not leave
            // a tag on the remote that names a commit the branch does not contain (not every server supports an atomic
            // push).
            List<PushResult> results = new ArrayList<>();
            // one deadline for the whole call: the wait for the workspace lock, the branch and the tag push count
            // against the same operation-timeout, and a later push never waits longer than what is left of it
            BoundedProgress progress = new BoundedProgress(null, 0, settings.operationTimeout(), startNanos);
            for (RefSpec spec : specs) {
                if (progress.isCancelled()) {
                    throw progress.violation();
                }
                PushCommand push = git.push()
                        .setRemote("origin")
                        .setRefSpecs(spec)
                        .setForce(false)
                        .setAtomic(false)
                        .setTimeout(secondsLeft(settings, progress))
                        .setProgressMonitor(progress)
                        .setCredentialsProvider(repository.credentials())
                        .setTransportConfigCallback(repository.transportCallback());
                Iterable<PushResult> pushed;
                try {
                    pushed = push.call();
                } catch (GitAPIException | JGitInternalException e) {
                    if (progress.violation() != null) {
                        throw progress.violation();
                    }
                    throw failure(GitOperation.PUSH.id(), repository, e);
                }
                for (PushResult result : pushed) {
                    results.add(result);
                    for (RemoteRefUpdate update : result.getRemoteUpdates()) {
                        RemoteRefUpdate.Status status = update.getStatus();
                        if (status == RemoteRefUpdate.Status.OK || status == RemoteRefUpdate.Status.UP_TO_DATE) {
                            continue;
                        }
                        boolean rejected = status.name().startsWith("REJECTED");
                        boolean tagStep = branch != null && tagParam != null && spec != specs.get(0);
                        String text = "git-push: the remote did not accept the update (" + status
                                + (tagStep
                                        ? "); the branch was pushed, the tag was rejected: a retry pushes the tag"
                                        : rejected ? "): pull and retry, or the branch is protected" : ")");
                        if (rejected && "bpmn-error".equals(onRejected)) {
                            String code = params.string("errorCode");
                            throw new BpmnError(code == null ? PUSH_REJECTED_CODE : code, text);
                        }
                        throw new GitConnectorException(text);
                    }
                }
            }
            // From here the remote has confirmed the update: a retry would repeat what follows, so nothing below fails
            // the call.
            try {
                return registry.pushConfirmation().read(results, branch, tagParam, commitId);
            } catch (RuntimeException e) {
                LOG.warn(
                        "git-push to repository '{}' was confirmed by the remote, but its confirmation could not be read"
                                + " ({}); the result variables are set to null",
                        repository.name(),
                        e.getClass().getSimpleName());
                // the result variables are written as null: unset variables would break an output mapping
                Map<String, Object> unread = new LinkedHashMap<>();
                for (String name : PUSH_RESULT_NAMES) {
                    unread.put(name, null);
                }
                return unread;
            }
        }
    }

    // ------------------------------------------------------------------ log

    private static Map<String, Object> log(GitParams params, Workspaces.Workspace workspace, GitRepository repository)
            throws GitAPIException, IOException {
        GitRepository.Settings settings = repository.settings();
        Integer requested = params.integer("maxCount");
        int max = requested == null ? settings.maxLogEntries() : requested;
        if (max < 1 || max > settings.maxLogEntries()) {
            throw new GitLimitExceededException("git-log: parameter 'maxCount' must be between 1 and "
                    + settings.maxLogEntries() + " (property max-log-entries)");
        }
        String since = params.string("since");
        if (since != null && !REVISION.matcher(since).matches()) {
            throw new GitConnectorException("git-log: parameter 'since' is not a branch, tag or commit name");
        }
        try (Git git = openHardened(workspace, repository)) {
            Repository repo = git.getRepository();
            LogCommand log = git.log().add(repo.resolve(Constants.HEAD)).setMaxCount(max + 1);
            if (since != null) {
                ObjectId boundary = resolveCommit(repo, "git-log", "since", since);
                if (boundary == null) {
                    throw new GitConnectorException(
                            "git-log: parameter 'since' does not name a commit of this workspace"
                                    + " (a shallow clone holds only the most recent history)");
                }
                log.not(boundary);
            }
            StringBuilder json = new StringBuilder("[");
            int count = 0;
            boolean truncated = false;
            for (RevCommit commit : log.call()) {
                if (count == max) {
                    truncated = true;
                    break;
                }
                if (count > 0) {
                    json.append(',');
                }
                PersonIdent author = commit.getAuthorIdent();
                json.append("{\"id\":")
                        .append(Json.string(commit.getName()))
                        .append(",\"author\":")
                        .append(Json.string(author.getName()))
                        .append(",\"time\":")
                        .append(Json.string(
                                Instant.ofEpochSecond(commit.getCommitTime()).toString()))
                        .append(",\"subject\":")
                        .append(Json.string(commit.getShortMessage()))
                        .append('}');
                count++;
            }
            json.append(']');
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("commits", json.toString());
            result.put("commitCount", count);
            result.put("truncated", truncated);
            return result;
        }
    }

    // -------------------------------------------------------------- cleanup

    private static Map<String, Object> cleanup(GitRepositories registry, GitParams params) {
        var found = registry.workspaces().openIfExists(params.requiredString("workspace"));
        Map<String, Object> result = new LinkedHashMap<>();
        if (found.isEmpty()) {
            result.put("deleted", false);
            return result;
        }
        Workspaces.Workspace workspace = found.get();
        // a workspace of a repository that is no longer configured must still be removable: it waits one minute
        Duration wait = Duration.ofMinutes(1);
        if (!workspace.repository().isEmpty()) {
            try {
                wait = registry.repository(workspace.repository()).settings().operationTimeout();
            } catch (GitConnectorException e) {
                LOG.debug(
                        "the repository of workspace {} is no longer configured: git-cleanup waits {} for its lock",
                        workspace.id(),
                        wait);
            }
        }
        boolean deleted = registry.workspaces()
                .locked(workspace, wait, () -> registry.workspaces().delete(workspace));
        result.put("deleted", deleted);
        return result;
    }

    // -------------------------------------------------------------- helpers

    private static void removeAfterFailure(GitRepositories registry, Workspaces.Workspace workspace, Duration wait) {
        try {
            // under the workspace's lock like every other removal, so a sweep and this delete never overlap
            registry.workspaces()
                    .locked(workspace, wait, () -> registry.workspaces().delete(workspace));
        } catch (GitConnectorException e) {
            LOG.warn("the workspace of a failed git-clone could not be removed: {}", e.getMessage());
        }
    }

    /**
     * Resolves a revision that came from process data to a commit, or {@code null}. A revision the library
     * cannot parse is a failure that names the parameter only, never the text.
     */
    private static ObjectId resolveCommit(Repository repo, String operation, String parameter, String revision)
            throws IOException {
        try {
            return repo.resolve(revision + "^{commit}");
        } catch (RuntimeException e) {
            // RevisionSyntaxException and other IllegalArgumentExceptions of the library carry the text
            throw new GitConnectorException(
                    operation + ": parameter '" + parameter + "' is not a valid revision ("
                            + e.getClass().getSimpleName() + ")",
                    SanitisedCause.of(e));
        }
    }

    /** The per-exchange timeout, never more than what is left of the operation timeout. */
    private static int secondsLeft(GitRepository.Settings settings, BoundedProgress progress) {
        // whole seconds, rounded down: a timeout never reaches past the deadline; with less than a second left the
        // call fails with the deadline instead of passing the one second that is the smallest timeout
        long left = progress.remaining().toMillis() / 1000;
        if (left < 1) {
            if (progress.isCancelled()) {
                throw progress.violation();
            }
            throw new GitLimitExceededException("the operation exceeded its deadline of " + settings.operationTimeout()
                    + " (property operation-timeout)");
        }
        return (int) Math.min(seconds(settings), left);
    }

    private static int seconds(GitRepository.Settings settings) {
        return (int) Math.max(1, (settings.timeout().toMillis() + 999) / 1000);
    }

    private static String currentBranch(Repository repo, String operation) throws IOException {
        String full = repo.getFullBranch();
        if (full == null || !full.startsWith(Constants.R_HEADS)) {
            throw new GitConnectorException(operation + ": the workspace is not on a branch");
        }
        return full.substring(Constants.R_HEADS.length());
    }

    private static void requireBranchName(String parameter, String name) {
        requireRefName(parameter, name);
        if (!Repository.isValidRefName(Constants.R_HEADS + name)) {
            throw new GitConnectorException("parameter '" + parameter + "' is not a valid branch name");
        }
    }

    private static void requireRefName(String parameter, String name) {
        if (!REF_NAME.matcher(name).matches() || name.startsWith("-")) {
            throw new GitConnectorException("parameter '" + parameter
                    + "' must have 1 to 200 letters, digits, '.', '_', '-' or '/' and not start with '-'");
        }
    }

    private static void requireIdentity(GitRepository repository, String operation) {
        if (repository.identity() == null) {
            throw new GitConnectorException(operation + ": repository '" + repository.name()
                    + "' has no author-name and author-email configured; set both to commit or tag");
        }
    }

    private static void checkMessage(String parameter, String message, GitRepository.Settings settings) {
        if (message.length() > settings.maxMessageLength()) {
            throw new GitLimitExceededException("parameter '" + parameter + "' is longer than "
                    + settings.maxMessageLength() + " characters (property max-message-length)");
        }
        if (message.indexOf('\0') >= 0) {
            throw new GitConnectorException("parameter '" + parameter + "' must not contain NUL characters");
        }
    }

    private static String enumeration(GitParams params, String name, String fallback, String... allowed) {
        String value = params.string(name);
        if (value == null) {
            return fallback;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        for (String candidate : allowed) {
            if (candidate.equals(lower)) {
                return candidate;
            }
        }
        throw new GitConnectorException("parameter '" + name + "' must be one of " + List.of(allowed));
    }

    /**
     * Refuses a commit whose tree has more files or more bytes than the repository allows, before
     * anything is written to the working tree.
     */
    private static void checkTree(Repository repo, ObjectId commit, GitRepository.Settings settings)
            throws IOException {
        long bytes = 0;
        int files = 0;
        try (RevWalk walk = new RevWalk(repo);
                TreeWalk tree = new TreeWalk(repo);
                ObjectReader reader = repo.newObjectReader()) {
            tree.addTree(walk.parseCommit(commit).getTree());
            tree.setRecursive(true);
            while (tree.next()) {
                if (tree.getFileMode(0).getObjectType() != Constants.OBJ_BLOB) {
                    continue;
                }
                files++;
                if (files > settings.maxFiles()) {
                    throw new GitLimitExceededException(
                            "the repository holds more than " + settings.maxFiles() + " files (property max-files)");
                }
                bytes += reader.getObjectSize(tree.getObjectId(0), Constants.OBJ_BLOB);
                if (bytes > settings.maxCloneBytes()) {
                    throw new GitLimitExceededException("the working tree would exceed " + settings.maxCloneBytes()
                            + " bytes (property max-clone-bytes)");
                }
            }
        }
    }

    /** Verifies the files on the disk after a checkout, as the tree check did before it. */
    private static void checkWorkingTree(Path work, GitRepository.Settings settings) throws IOException {
        int files = countFiles(work, settings.maxFiles() + 1);
        if (files > settings.maxFiles()) {
            throw new GitLimitExceededException(
                    "the working tree holds more than " + settings.maxFiles() + " files (property max-files)");
        }
        if (BoundedProgress.size(work.getParent()) > settings.maxCloneBytes()) {
            throw new GitLimitExceededException(
                    "the repository data exceeded " + settings.maxCloneBytes() + " bytes (property max-clone-bytes)");
        }
    }

    /** Counts the regular files of a working tree outside {@code .git}, stopping at {@code stopAt}. */
    private static int countFiles(Path work, int stopAt) throws IOException {
        int[] count = {0};
        Files.walkFileTree(work, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return dir.getFileName() != null && dir.getFileName().toString().equals(".git") && !dir.equals(work)
                        ? FileVisitResult.SKIP_SUBTREE
                        : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                count[0]++;
                return count[0] >= stopAt ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
            }
        });
        return count[0];
    }

    /**
     * Maps a library failure to the connector's exception: a class of failure, the operation and the
     * repository's name, nothing the remote or the library said. The cause is not chained; its class
     * name is logged, and its message at debug level only.
     */
    static GitConnectorException failure(String operation, GitRepository repository, Exception cause) {
        String reason;
        StringBuilder chain = new StringBuilder();
        boolean noRemote = false;
        boolean transport = false;
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t.getMessage() != null) {
                chain.append(t.getMessage().toLowerCase(Locale.ROOT)).append('\n');
            }
            noRemote |= t instanceof NoRemoteRepositoryException || t instanceof InvalidRemoteException;
            transport |= t instanceof TransportException || t instanceof org.eclipse.jgit.api.errors.TransportException;
        }
        String text = chain.toString();
        if (text.contains("available for fetch")) {
            reason = "the requested branch does not exist on the remote";
        } else if (noRemote) {
            reason = "the remote repository was not found or is not accessible";
        } else if (transport
                && (text.contains("server key")
                        || text.contains("host key")
                        || text.contains("did not validate")
                        || text.contains("verification"))) {
            reason = "the SSH host key was not accepted";
        } else if (transport
                && (text.contains("not authorized")
                        || text.contains("authentication")
                        || text.contains("auth fail")
                        || text.contains("401")
                        || text.contains("403"))) {
            reason = "authentication failed";
        } else if (transport) {
            reason = "the remote could not be reached or the exchange failed";
        } else if (cause instanceof IOException) {
            reason = "a file operation failed";
        } else {
            reason = "the Git library reported a failure";
        }
        LOG.warn(
                "{} on repository '{}' failed: {}",
                operation,
                repository.name(),
                cause.getClass().getSimpleName());
        if (LOG.isDebugEnabled()) {
            StringBuilder detail = new StringBuilder();
            for (Throwable t = cause; t != null; t = t.getCause()) {
                detail.append(detail.length() == 0 ? "" : " <- ")
                        .append(t.getClass().getName());
                if (t.getMessage() != null) {
                    detail.append(": ").append(escapeForLog(t.getMessage(), repository));
                }
            }
            LOG.debug("{} failure detail: {}", operation, detail);
        }
        return new GitConnectorException(
                operation + " failed on repository '" + repository.name() + "': " + reason + " ("
                        + cause.getClass().getSimpleName() + ")",
                SanitisedCause.of(cause));
    }

    /** Remote text for a debug log: no line breaks (log forging), and the remote's URL, as written or re-rendered, hidden. */
    static String escapeForLog(String text, GitRepository repository) {
        String hidden = text.replace(repository.remoteUrl(), "<remote>");
        try {
            hidden = hidden.replace(new URIish(repository.remoteUrl()).toString(), "<remote>")
                    .replace(new URIish(repository.remoteUrl()).toPrivateString(), "<remote>");
        } catch (URISyntaxException e) {
            // the configured URL was validated at startup; the plain replacement above already ran
            LOG.debug("the remote URL of repository '{}' cannot be re-rendered", repository.name());
        }
        StringBuilder out = new StringBuilder(hidden.length());
        for (int i = 0; i < hidden.length(); i++) {
            char c = hidden.charAt(i);
            out.append(c < ' ' || c == 0x7f ? '?' : c);
        }
        return out.toString();
    }
}

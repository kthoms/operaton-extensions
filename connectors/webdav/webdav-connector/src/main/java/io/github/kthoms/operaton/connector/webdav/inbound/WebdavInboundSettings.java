/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.inbound;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.WebdavServerConfig;
import io.github.kthoms.operaton.connector.webdav.internal.NameFilters;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavPaths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Settings of one {@link WebdavInboundPoller}: which directory to watch, which files count, when a
 * file is stable, what the engine call is, and what happens to the file afterwards. Immutable;
 * {@link Builder#build()} validates.
 *
 * <p>What a matching file does:
 *
 * <ul>
 *   <li>only {@code processDefinitionKey}: a process instance is started with the business key;
 *   <li>only {@code messageName}: the message is correlated with the business key to a waiting
 *       process instance only, never to a message start event; it fails if no instance waits;
 *   <li>both: a file whose business key belongs to a running instance of that process continues it
 *       with the message, any other file starts a new instance.
 * </ul>
 *
 * The business key is group 1 of {@code businessKeyPattern} applied to the file name; without a
 * pattern it is the complete file name.
 */
public final class WebdavInboundSettings {

    /** What happens to a file after its engine call succeeded. */
    public enum Completion {
        /** Move to {@code processedDirectory} (created if missing). */
        MOVE,
        /** Delete the file. */
        DELETE,
        /** Rename it by appending {@code markSuffix}; the poller ignores marked files. */
        MARK
    }

    /** What the process receives of the file. */
    public enum Content {
        /** The content as a file variable {@code <prefix>File}, in addition to the metadata. */
        FILE,
        /** Metadata only: name, path, size and modification time. */
        METADATA
    }

    public static final String DEFAULT_VARIABLE_PREFIX = "webdav";

    private final String name;
    private final String directory;
    private final String glob;
    private final String regex;
    private final int depth;
    private final int stablePolls;
    private final Duration pollInterval;
    private final int batchSize;
    private final Completion completion;
    private final String processedDirectory;
    private final String failedDirectory;
    private final String markSuffix;
    private final String failedSuffix;
    private final List<String> ignoreSuffixes;
    private final int maxAttempts;
    private final Content content;
    private final Long maxFileSize;
    private final String variablePrefix;
    private final String processDefinitionKey;
    private final String messageName;
    private final Pattern businessKeyPattern;

    private WebdavInboundSettings(Builder b) {
        this.name = blankToNull(b.name);
        this.directory = normalizeDirectory(b.directory, "directory");
        this.glob = blankToNull(b.glob);
        this.regex = blankToNull(b.regex);
        this.depth = b.depth;
        this.stablePolls = b.stablePolls;
        this.pollInterval = b.pollInterval;
        this.batchSize = b.batchSize;
        this.completion = b.completion;
        this.processedDirectory = normalizeDirectory(b.processedDirectory, "processedDirectory");
        this.failedDirectory = normalizeDirectory(b.failedDirectory, "failedDirectory");
        this.markSuffix = b.markSuffix;
        this.failedSuffix = b.failedSuffix;
        this.ignoreSuffixes = Collections.unmodifiableList(new ArrayList<>(b.ignoreSuffixes));
        this.maxAttempts = b.maxAttempts;
        this.content = b.content;
        this.maxFileSize = b.maxFileSize;
        this.variablePrefix = b.variablePrefix;
        this.processDefinitionKey = blankToNull(b.processDefinitionKey);
        this.messageName = blankToNull(b.messageName);
        String where = "Invalid inbound WebDAV settings" + (name == null ? "" : " '" + name + "'") + ": ";
        if (name == null) {
            throw new WebdavConnectorException(where + "'name' is required");
        }
        if (directory == null) {
            throw new WebdavConnectorException(where + "'directory' is required");
        }
        if (processDefinitionKey == null && messageName == null) {
            throw new WebdavConnectorException(where + "set 'processDefinitionKey' or 'messageName'");
        }
        if (pollInterval == null || pollInterval.isZero() || pollInterval.isNegative()) {
            throw new WebdavConnectorException(where + "'pollInterval' must be positive");
        }
        if (batchSize < 1) {
            throw new WebdavConnectorException(where + "'batchSize' must be at least 1");
        }
        if (stablePolls < 1) {
            throw new WebdavConnectorException(where + "'stablePolls' must be at least 1");
        }
        if (maxAttempts < 1) {
            throw new WebdavConnectorException(where + "'maxAttempts' must be at least 1");
        }
        if (depth < 1 || depth > WebdavServerConfig.MAX_MAX_LIST_DEPTH) {
            throw new WebdavConnectorException(
                    where + "'depth' must be between 1 and " + WebdavServerConfig.MAX_MAX_LIST_DEPTH);
        }
        if (completion == null || content == null) {
            throw new WebdavConnectorException(where + "'completion' and 'content' are required");
        }
        if (completion == Completion.MOVE && processedDirectory == null) {
            throw new WebdavConnectorException(where + "completion MOVE needs 'processedDirectory'");
        }
        if (processedDirectory != null && isSameOrAbove(processedDirectory, directory)) {
            throw new WebdavConnectorException(
                    where + "'processedDirectory' must not be the watched 'directory' or a directory above it");
        }
        if (failedDirectory != null && isSameOrAbove(failedDirectory, directory)) {
            throw new WebdavConnectorException(
                    where + "'failedDirectory' must not be the watched 'directory' or a directory above it");
        }
        for (String suffix : ignoreSuffixes) {
            if (suffix == null || suffix.isBlank()) {
                throw new WebdavConnectorException(where + "'ignoreSuffixes' must not contain a blank entry");
            }
        }
        if (markSuffix == null || markSuffix.isBlank() || failedSuffix == null || failedSuffix.isBlank()) {
            throw new WebdavConnectorException(where + "'markSuffix' and 'failedSuffix' must not be blank");
        }
        if (markSuffix.equals(failedSuffix)) {
            throw new WebdavConnectorException(where + "'markSuffix' and 'failedSuffix' must differ");
        }
        if (maxFileSize != null && maxFileSize <= 0) {
            throw new WebdavConnectorException(where + "'maxFileSize' must be positive");
        }
        if (variablePrefix == null || !variablePrefix.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new WebdavConnectorException(where + "'variablePrefix' must be a valid identifier");
        }
        // fail at build time, not on the first file
        NameFilters.of(glob, regex);
        String keyPattern = blankToNull(b.businessKeyPattern);
        if (keyPattern == null) {
            this.businessKeyPattern = null;
        } else {
            this.businessKeyPattern = NameFilters.compile("businessKeyPattern", keyPattern);
            if (businessKeyPattern.matcher("").groupCount() < 1) {
                throw new WebdavConnectorException(where + "'businessKeyPattern' needs a capturing group");
            }
        }
    }

    /** The name of this watch; used in log lines and as the poller thread name. */
    public String name() {
        return name;
    }

    /** The remote directory to watch. */
    public String directory() {
        return directory;
    }

    /** Glob on the file name (or the relative path if it contains a slash), or {@code null}. */
    public String glob() {
        return glob;
    }

    /** Regular expression the whole file name must match, or {@code null}. */
    public String regex() {
        return regex;
    }

    /** Directory levels to read; 1 is the watched directory only. */
    public int depth() {
        return depth;
    }

    /** A file is picked up when its size and modification time were the same in this many consecutive polls. */
    public int stablePolls() {
        return stablePolls;
    }

    public Duration pollInterval() {
        return pollInterval;
    }

    /** The most files handled by one poll. */
    public int batchSize() {
        return batchSize;
    }

    public Completion completion() {
        return completion;
    }

    public String processedDirectory() {
        return processedDirectory;
    }

    /** Where a file goes after {@link #maxAttempts()} failures, or {@code null} to rename it with {@link #failedSuffix()}. */
    public String failedDirectory() {
        return failedDirectory;
    }

    public String markSuffix() {
        return markSuffix;
    }

    public String failedSuffix() {
        return failedSuffix;
    }

    /** Files whose name ends with one of these are never picked up (temporary upload names). */
    public List<String> ignoreSuffixes() {
        return ignoreSuffixes;
    }

    /** Failed engine calls per file before it is quarantined. */
    public int maxAttempts() {
        return maxAttempts;
    }

    public Content content() {
        return content;
    }

    /** Largest file loaded as a file variable, or {@code null} for the server's {@code max-download-bytes}. */
    public Long maxFileSize() {
        return maxFileSize;
    }

    public String variablePrefix() {
        return variablePrefix;
    }

    public String processDefinitionKey() {
        return processDefinitionKey;
    }

    public String messageName() {
        return messageName;
    }

    /** The business key pattern, or {@code null} when the file name is the business key. */
    public Pattern businessKeyPattern() {
        return businessKeyPattern;
    }

    /** Whether {@code candidate} is {@code directory} or one of its ancestors (both without trailing slash). */
    private static boolean isSameOrAbove(String candidate, String directory) {
        return candidate.equals(directory) || candidate.equals("/") || directory.startsWith(candidate + "/");
    }

    private static String normalizeDirectory(String path, String parameter) {
        if (path == null || path.isBlank()) {
            return null;
        }
        return WebdavPaths.withoutTrailingSlash(WebdavPaths.normalize("WebDAV inbound", parameter, path.trim()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    /** Builds {@link WebdavInboundSettings}; {@link #build()} validates. */
    public static final class Builder {

        private final String name;
        private String directory;
        private String glob;
        private String regex;
        private int depth = 1;
        private int stablePolls = 2;
        private Duration pollInterval = Duration.ofSeconds(30);
        private int batchSize = 50;
        private Completion completion = Completion.MOVE;
        private String processedDirectory;
        private String failedDirectory;
        private String markSuffix = ".processed";
        private String failedSuffix = ".failed";
        private List<String> ignoreSuffixes = List.of(".part");
        private int maxAttempts = 3;
        private Content content = Content.FILE;
        private Long maxFileSize;
        private String variablePrefix = DEFAULT_VARIABLE_PREFIX;
        private String processDefinitionKey;
        private String messageName;
        private String businessKeyPattern;

        private Builder(String name) {
            this.name = name;
        }

        public Builder directory(String directory) {
            this.directory = directory;
            return this;
        }

        public Builder glob(String glob) {
            this.glob = glob;
            return this;
        }

        public Builder regex(String regex) {
            this.regex = regex;
            return this;
        }

        public Builder depth(int depth) {
            this.depth = depth;
            return this;
        }

        public Builder stablePolls(int stablePolls) {
            this.stablePolls = stablePolls;
            return this;
        }

        public Builder pollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
            return this;
        }

        public Builder batchSize(int batchSize) {
            this.batchSize = batchSize;
            return this;
        }

        public Builder completion(Completion completion) {
            this.completion = completion;
            return this;
        }

        public Builder processedDirectory(String processedDirectory) {
            this.processedDirectory = processedDirectory;
            return this;
        }

        public Builder failedDirectory(String failedDirectory) {
            this.failedDirectory = failedDirectory;
            return this;
        }

        public Builder markSuffix(String markSuffix) {
            this.markSuffix = markSuffix;
            return this;
        }

        public Builder failedSuffix(String failedSuffix) {
            this.failedSuffix = failedSuffix;
            return this;
        }

        public Builder ignoreSuffixes(List<String> ignoreSuffixes) {
            this.ignoreSuffixes = ignoreSuffixes;
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        public Builder content(Content content) {
            this.content = content;
            return this;
        }

        public Builder maxFileSize(Long maxFileSize) {
            this.maxFileSize = maxFileSize;
            return this;
        }

        public Builder variablePrefix(String variablePrefix) {
            this.variablePrefix = variablePrefix;
            return this;
        }

        public Builder processDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
            return this;
        }

        public Builder messageName(String messageName) {
            this.messageName = messageName;
            return this;
        }

        public Builder businessKeyPattern(String businessKeyPattern) {
            this.businessKeyPattern = businessKeyPattern;
            return this;
        }

        public WebdavInboundSettings build() {
            return new WebdavInboundSettings(this);
        }
    }
}

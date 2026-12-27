/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import io.github.kthoms.operaton.connector.git.internal.RemoteUrls;
import io.github.kthoms.operaton.connector.git.internal.SshFactories;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.eclipse.jgit.api.TransportConfigCallback;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.transport.CredentialItem;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.SshTransport;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.eclipse.jgit.transport.sshd.SshdSessionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured repository, validated: the remote, how to authenticate, the author identity and the
 * bounds. Created from a {@link GitRepositoryConfig} when the engine starts; any invalid setting
 * stops the engine with a message that names the repository and the property, never a value.
 * Immutable and thread-safe; {@link #close()} releases the SSH session factory and is idempotent.
 */
public final class GitRepository implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GitRepository.class);
    private static final Pattern FINGERPRINT = Pattern.compile("SHA256:[A-Za-z0-9+/]{43}=?");

    /** The settings of a repository without any secret and without the remote's URL. */
    public record Settings(
            String name,
            String transport,
            boolean tokenAuthentication,
            boolean sshKeyAuthentication,
            Duration timeout,
            Duration operationTimeout,
            int cloneDepth,
            int maxCloneDepth,
            long maxCloneBytes,
            int maxFiles,
            int maxFileBytes,
            int maxLogEntries,
            int maxMessageLength,
            boolean allowLocalRemote) {}

    private final String name;
    private final RemoteUrls.Remote remote;
    private final Settings settings;
    private final CredentialsProvider credentials;
    private final SshdSessionFactory sshFactory;
    private final Path sshHome;
    private final String authorName;
    private final String authorEmail;
    private boolean closed;

    /**
     * Validates {@code config} and creates the repository.
     *
     * @throws IllegalArgumentException naming the repository and the property
     */
    public GitRepository(String name, GitRepositoryConfig config) {
        if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) {
            throw new IllegalArgumentException(
                    "a repository name must start with a letter or digit and have at most 64 letters, digits, '.', '_' or '-'");
        }
        this.name = name;
        String where = "repository '" + name + "'";
        boolean allowLocal = config.isAllowLocalRemote();
        this.remote = RemoteUrls.validate(name, config.getUrl(), allowLocal);
        String token = config.getToken();
        String keySource = config.getSshPrivateKey();
        String passphrase = config.getSshPrivateKeyPassphrase();
        String knownHosts = config.getKnownHosts();
        String fingerprint = config.getHostKeyFingerprint();
        switch (remote.kind()) {
            case HTTP -> {
                refuse(where, keySource != null, "ssh-private-key", "applies only to ssh:// remotes");
                refuse(where, passphrase != null, "ssh-private-key-passphrase", "applies only to ssh:// remotes");
                refuse(where, knownHosts != null, "known-hosts", "applies only to ssh:// remotes");
                refuse(where, fingerprint != null, "host-key-fingerprint", "applies only to ssh:// remotes");
            }
            case SSH -> {
                refuse(where, token != null, "token", "applies only to https:// remotes");
                if (keySource == null) {
                    throw new IllegalArgumentException(
                            where + ": property 'ssh-private-key' is required for an ssh:// remote");
                }
                if (knownHosts == null && fingerprint == null) {
                    throw new IllegalArgumentException(
                            where
                                    + ": an ssh:// remote needs 'known-hosts' or 'host-key-fingerprint'; host key verification cannot be switched off");
                }
                if (knownHosts != null && fingerprint != null) {
                    throw new IllegalArgumentException(
                            where + ": 'known-hosts' and 'host-key-fingerprint' are mutually exclusive");
                }
            }
            case LOCAL -> {
                refuse(where, token != null, "token", "does not apply to a local remote");
                refuse(where, keySource != null, "ssh-private-key", "does not apply to a local remote");
                refuse(where, knownHosts != null, "known-hosts", "does not apply to a local remote");
                refuse(where, fingerprint != null, "host-key-fingerprint", "does not apply to a local remote");
            }
        }
        if (passphrase != null && keySource == null) {
            throw new IllegalArgumentException(where + ": 'ssh-private-key-passphrase' needs 'ssh-private-key'");
        }
        String username = config.getUsername();
        if (token != null && username == null) {
            throw new IllegalArgumentException(where + ": property 'username' must not be blank when a token is set");
        }
        if (token != null && !token.matches("[\\x21-\\x7e]+")) {
            throw new IllegalArgumentException(where + ": property 'token' must be printable ASCII without spaces");
        }

        String configuredName = config.getAuthorName();
        String configuredEmail = config.getAuthorEmail();
        if ((configuredName == null) != (configuredEmail == null)) {
            throw new IllegalArgumentException(
                    where + ": 'author-name' and 'author-email' are set together or not at all");
        }
        if (configuredName != null) {
            if (configuredName.length() > 200 || !configuredName.matches("[^<>\\p{Cntrl}]+")) {
                throw new IllegalArgumentException(
                        where + ": property 'author-name' has control characters or angle brackets, or is too long");
            }
            if (configuredEmail.length() > 200
                    || !configuredEmail.matches("[^<>\\s\\p{Cntrl}@]+@[^<>\\s\\p{Cntrl}@]+")) {
                throw new IllegalArgumentException(where + ": property 'author-email' is not an e-mail address");
            }
        }
        this.authorName = configuredName;
        this.authorEmail = configuredEmail;

        Duration timeout =
                requireDuration(where, "timeout", config.getTimeout(), Duration.ofSeconds(1), Duration.ofMinutes(10));
        Duration operationTimeout =
                requireDuration(where, "operation-timeout", config.getOperationTimeout(), timeout, Duration.ofHours(1));
        int maxCloneDepth = range(
                where, "max-clone-depth", config.getMaxCloneDepth(), 1, GitRepositoryConfig.LIMIT_MAX_CLONE_DEPTH);
        int cloneDepth = range(where, "clone-depth", config.getCloneDepth(), 1, maxCloneDepth);
        long maxCloneBytes = range(
                where,
                "max-clone-bytes",
                config.getMaxCloneBytes(),
                GitRepositoryConfig.MIN_MAX_CLONE_BYTES,
                GitRepositoryConfig.LIMIT_MAX_CLONE_BYTES);
        int maxFiles = range(where, "max-files", config.getMaxFiles(), 1, GitRepositoryConfig.LIMIT_MAX_FILES);
        int maxFileBytes =
                range(where, "max-file-bytes", config.getMaxFileBytes(), 1, GitRepositoryConfig.LIMIT_MAX_FILE_BYTES);
        int maxLogEntries = range(
                where, "max-log-entries", config.getMaxLogEntries(), 1, GitRepositoryConfig.LIMIT_MAX_LOG_ENTRIES);
        int maxMessageLength = range(
                where,
                "max-message-length",
                config.getMaxMessageLength(),
                1,
                GitRepositoryConfig.LIMIT_MAX_MESSAGE_LENGTH);

        this.credentials =
                token == null ? new NoCredentialsProvider() : new UsernamePasswordCredentialsProvider(username, token);

        Path home = null;
        SshdSessionFactory factory = null;
        if (remote.kind() == RemoteUrls.Kind.SSH) {
            List<String> pins = fingerprint == null ? List.of() : parseFingerprints(where, fingerprint);
            Path knownHostsPath = null;
            if (knownHosts != null) {
                knownHostsPath =
                        Path.of(knownHosts.startsWith("file:") ? knownHosts.substring("file:".length()) : knownHosts);
            }
            try {
                home = Files.createTempDirectory("operaton-git-ssh-");
                factory = SshFactories.create(home, keySource, passphrase, knownHostsPath, pins);
            } catch (IOException e) {
                throw new IllegalArgumentException(where + ": the SSH session directory cannot be created", e);
            } catch (IllegalArgumentException e) {
                deleteQuietly(home);
                throw new IllegalArgumentException(where + ": " + e.getMessage());
            } catch (RuntimeException e) {
                deleteQuietly(home);
                throw e;
            }
        }
        this.sshHome = home;
        this.sshFactory = factory;
        this.settings = new Settings(
                name,
                remote.kind().name().toLowerCase(Locale.ROOT),
                token != null,
                keySource != null,
                timeout,
                operationTimeout,
                cloneDepth,
                maxCloneDepth,
                maxCloneBytes,
                maxFiles,
                maxFileBytes,
                maxLogEntries,
                maxMessageLength,
                allowLocal);
    }

    /** The repository's name. */
    public String name() {
        return name;
    }

    /** The settings, without secrets and without the URL. */
    public Settings settings() {
        return settings;
    }

    /** The validated remote URL. Not for logging or messages: it may be a private location. */
    public String remoteUrl() {
        return remote.url();
    }

    /** The credentials provider for HTTPS; never null, so JGit's JVM-wide default provider is never consulted. */
    public CredentialsProvider credentials() {
        return credentials;
    }

    /** Hands the SSH session factory of this repository to an SSH transport; other transports are left as they are. */
    public TransportConfigCallback transportCallback() {
        return transport -> {
            if (transport instanceof SshTransport ssh && sshFactory != null) {
                ssh.setSshSessionFactory(sshFactory);
            }
        };
    }

    /** The author and committer identity, or {@code null} when none is configured. */
    public PersonIdent identity() {
        return authorName == null ? null : new PersonIdent(authorName, authorEmail);
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (sshFactory != null) {
            sshFactory.close();
        }
        if (sshHome != null) {
            deleteQuietly(sshHome);
        }
    }

    @Override
    public String toString() {
        return "GitRepository[" + name + ", " + settings.transport() + "]";
    }

    private static void refuse(String where, boolean present, String property, String why) {
        if (present) {
            throw new IllegalArgumentException(where + ": property '" + property + "' " + why);
        }
    }

    private static List<String> parseFingerprints(String where, String value) {
        List<String> pins = Arrays.stream(value.split(",")).map(String::strip).toList();
        if (pins.size() > 8) {
            throw new IllegalArgumentException(where + ": 'host-key-fingerprint' lists more than 8 fingerprints");
        }
        for (String pin : pins) {
            if (!FINGERPRINT.matcher(pin).matches()) {
                throw new IllegalArgumentException(
                        where
                                + ": 'host-key-fingerprint' must be SHA256:<base64> as printed by 'ssh-keygen -lf', several separated by commas");
            }
        }
        return pins;
    }

    private static Duration requireDuration(String where, String property, Duration value, Duration min, Duration max) {
        if (value == null || value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw new IllegalArgumentException(
                    where + ": property '" + property + "' must be between " + min + " and " + max);
        }
        return value;
    }

    private static int range(String where, String property, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(
                    where + ": property '" + property + "' must be between " + min + " and " + max);
        }
        return value;
    }

    private static long range(String where, String property, long value, long min, long max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(
                    where + ": property '" + property + "' must be between " + min + " and " + max);
        }
        return value;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (IOException | UncheckedIOException e) {
            LOG.warn(
                    "the SSH session directory could not be removed: {}",
                    e.getClass().getSimpleName());
        }
    }

    /** Offers nothing and refuses every item: a remote that needs credentials fails instead of asking another provider. */
    private static final class NoCredentialsProvider extends CredentialsProvider {
        @Override
        public boolean isInteractive() {
            return false;
        }

        @Override
        public boolean supports(CredentialItem... items) {
            return false;
        }

        @Override
        public boolean get(URIish uri, CredentialItem... items) {
            return false;
        }
    }
}

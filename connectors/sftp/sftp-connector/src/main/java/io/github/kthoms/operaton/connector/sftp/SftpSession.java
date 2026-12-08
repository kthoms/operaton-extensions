/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import io.github.kthoms.operaton.connector.sftp.SftpResults.Entry;
import io.github.kthoms.operaton.connector.sftp.SftpResults.EntryType;
import io.github.kthoms.operaton.connector.sftp.SftpResults.GetResult;
import io.github.kthoms.operaton.connector.sftp.SftpResults.ListResult;
import io.github.kthoms.operaton.connector.sftp.SftpResults.PutResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.attribute.FileTime;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClient.Attributes;
import org.apache.sshd.sftp.client.SftpClient.DirEntry;
import org.apache.sshd.sftp.client.SftpClient.OpenMode;
import org.apache.sshd.sftp.client.extensions.openssh.OpenSSHPosixRenameExtension;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One open connection to an SFTP server with the file operations of the connectors and the inbound
 * poller. Obtained from {@link SftpServer#open()}; close it (try-with-resources) to end the
 * connection.
 *
 * <p>Not thread-safe: use one session per thread. Every failure is an {@link
 * SftpConnectorException} that names the server, the operation and the path.
 */
public final class SftpSession implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SftpSession.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_LIST_DEPTH = 64;

    /** Suffix of the temporary name used by an atomic upload. */
    public static final String TEMP_SUFFIX = ".part";

    /**
     * Options of {@link #list(String, ListOptions)}.
     *
     * @param filter applied to the entries that are returned; directories are traversed regardless
     * @param depth how many directory levels to read: 1 is the directory itself
     * @param types the kinds of entries to return
     * @param maxEntries cap of the result; the server's {@code max-list-entries} applies as well
     */
    public record ListOptions(Predicate<Entry> filter, int depth, Set<EntryType> types, int maxEntries) {

        /** Direct children of the directory, files only, all of them up to {@code maxEntries}. */
        public static ListOptions filesIn(int maxEntries) {
            return new ListOptions(entry -> true, 1, EnumSet.of(EntryType.FILE), maxEntries);
        }
    }

    private final SftpServer server;
    private final ClientSession session;
    private final SftpClient sftp;

    SftpSession(SftpServer server, ClientSession session, SftpClient sftp) {
        this.server = server;
        this.session = session;
        this.sftp = sftp;
    }

    /** The server this session is connected to. */
    public SftpServer server() {
        return server;
    }

    /**
     * Metadata of a path; symbolic links are not followed.
     *
     * @throws SftpConnectorException if the path does not exist
     */
    public Entry stat(String path) {
        requirePath(path);
        try {
            return entry(path, baseName(path), baseName(path), sftp.lstat(path));
        } catch (IOException e) {
            throw failure("stat", path, e);
        }
    }

    /** Whether the path exists (a dangling symbolic link counts as existing). */
    public boolean exists(String path) {
        requirePath(path);
        try {
            sftp.lstat(path);
            return true;
        } catch (SftpException e) {
            if (e.getStatus() == SftpConstants.SSH_FX_NO_SUCH_FILE) {
                return false;
            }
            throw failure("stat", path, e);
        } catch (IOException e) {
            throw failure("stat", path, e);
        }
    }

    /**
     * Uploads {@code content} to {@code path}.
     *
     * @param createParents create missing parent directories
     * @param atomic upload under a temporary name ({@code <name>.<random>.part}) in the target
     *     directory and rename when complete, so readers never see a partial file
     * @param overwrite replace an existing file; when {@code false} an existing target fails the call
     * @param permissions permission bits (for example {@code 0640}) set before the file becomes
     *     visible under its final name, or {@code null} for the server's default
     */
    public PutResult put(
            String path,
            byte[] content,
            boolean createParents,
            boolean atomic,
            boolean overwrite,
            Integer permissions) {
        requirePath(path);
        if (path.endsWith("/")) {
            throw new SftpConnectorException(operation("put", path) + ": the path is a directory, give a file path");
        }
        try {
            if (createParents) {
                mkdirs(parentOf(path), null);
            }
            if (!overwrite && exists(path)) {
                throw new SftpConnectorException(
                        operation("put", path) + ": the file already exists and overwrite is off");
            }
            if (!atomic) {
                write(path, content, overwrite);
                setPermissions(path, permissions);
                return new PutResult(path, content.length, false);
            }
            String temp = tempName(path);
            try {
                write(temp, content, false);
                setPermissions(temp, permissions);
                rename(temp, path, overwrite);
            } catch (IOException | RuntimeException e) {
                removeTemp(temp, e);
                throw e;
            }
            return new PutResult(path, content.length, true);
        } catch (IOException e) {
            throw failure("put", path, e);
        }
    }

    private void write(String path, byte[] content, boolean overwrite) throws IOException {
        Set<OpenMode> mode = EnumSet.of(OpenMode.Write, OpenMode.Create);
        mode.add(overwrite ? OpenMode.Truncate : OpenMode.Exclusive);
        try (OutputStream out = sftp.write(path, mode)) {
            out.write(content);
        }
    }

    private void setPermissions(String path, Integer permissions) throws IOException {
        if (permissions != null) {
            sftp.setStat(path, new Attributes().perms(permissions));
        }
    }

    private void removeTemp(String temp, Throwable primary) {
        try {
            sftp.remove(temp);
        } catch (SftpException e) {
            if (e.getStatus() != SftpConstants.SSH_FX_NO_SUCH_FILE) {
                primary.addSuppressed(e);
                LOG.warn("Could not remove the temporary upload file '{}' on server '{}'", temp, server.name());
            }
        } catch (IOException e) {
            primary.addSuppressed(e);
            LOG.warn("Could not remove the temporary upload file '{}' on server '{}'", temp, server.name());
        }
    }

    /**
     * Downloads a file into memory.
     *
     * @param maxBytes the largest accepted file; never above the server's {@code max-download-bytes}
     * @param deleteAfter delete the remote file after it was read completely
     * @throws SftpFileTooLargeException when the file is larger than {@code maxBytes}; nothing is
     *     downloaded when the size is known up front
     */
    public GetResult get(String path, long maxBytes, boolean deleteAfter) {
        requirePath(path);
        long limit = Math.min(maxBytes, server.settings().getMaxDownloadBytes());
        if (limit <= 0) {
            throw new SftpConnectorException(
                    operation("get", path) + ": the size limit must be positive, was " + limit);
        }
        try {
            Attributes attributes = sftp.stat(path);
            if (attributes.isDirectory()) {
                throw new SftpConnectorException(operation("get", path) + ": the path is a directory");
            }
            if (attributes.getSize() > limit) {
                throw tooLarge(path, attributes.getSize(), limit);
            }
            byte[] content;
            try (InputStream in = sftp.read(path)) {
                content = in.readNBytes(readLength(limit));
            }
            if (content.length > limit) {
                throw tooLarge(path, content.length, limit);
            }
            if (deleteAfter) {
                sftp.remove(path);
            }
            return new GetResult(path, content, instant(attributes.getModifyTime()), deleteAfter);
        } catch (IOException e) {
            throw failure("get", path, e);
        }
    }

    /**
     * How many bytes to read to tell a file within {@code limit} from one above it: the limit plus one. The limit is
     * checked against {@link SftpServerConfig#MAX_DOWNLOAD_BYTES_CEILING} first, so the sum and the cast to
     * {@code int} cannot overflow (a wrapped value would read nothing and report an empty download as success).
     */
    static int readLength(long limit) {
        if (limit <= 0 || limit > SftpServerConfig.MAX_DOWNLOAD_BYTES_CEILING) {
            throw new IllegalArgumentException("the size limit must be between 1 and "
                    + SftpServerConfig.MAX_DOWNLOAD_BYTES_CEILING + ", was " + limit);
        }
        return Math.toIntExact(Math.addExact(limit, 1L));
    }

    private SftpFileTooLargeException tooLarge(String path, long size, long limit) {
        return new SftpFileTooLargeException(
                operation("get", path) + ": the file is "
                        + (size > limit && size < Integer.MAX_VALUE ? size + " bytes" : "larger than the limit")
                        + ", above the download limit of " + limit
                        + " bytes; raise 'max-download-bytes' of the server (or 'maxSize' on the call, which can only lower it)");
    }

    /**
     * Lists a directory, optionally recursively.
     *
     * @param path the directory
     * @param options filters, depth and cap
     */
    public ListResult list(String path, ListOptions options) {
        requirePath(path);
        if (options.depth() < 1 || options.depth() > MAX_LIST_DEPTH) {
            throw new SftpConnectorException(operation("list", path) + ": depth must be between 1 and " + MAX_LIST_DEPTH
                    + ", was " + options.depth());
        }
        int cap = Math.min(options.maxEntries(), server.settings().getMaxListEntries());
        List<Entry> result = new ArrayList<>();
        try {
            // breadth-first by level so 'depth' is exact; each directory is sorted by name for stable results
            List<String[]> level = new ArrayList<>();
            level.add(new String[] {path, ""});
            for (int depth = 1; depth <= options.depth() && !level.isEmpty(); depth++) {
                List<String[]> next = new ArrayList<>();
                for (String[] directory : level) {
                    List<DirEntry> children = new ArrayList<>();
                    try {
                        for (DirEntry child : sftp.readDir(directory[0])) {
                            if (!".".equals(child.getFilename()) && !"..".equals(child.getFilename())) {
                                children.add(child);
                            }
                        }
                    } catch (IOException | UncheckedIOException e) {
                        throw failure("list", directory[0], ioCause(e));
                    }
                    children.sort(Comparator.comparing(DirEntry::getFilename));
                    for (DirEntry child : children) {
                        String childPath = join(directory[0], child.getFilename());
                        String relative =
                                directory[1].isEmpty() ? child.getFilename() : directory[1] + "/" + child.getFilename();
                        Entry entry = entry(childPath, child.getFilename(), relative, child.getAttributes());
                        if (matches(entry, options)) {
                            if (result.size() >= cap) {
                                return new ListResult(path, result, true);
                            }
                            result.add(entry);
                        }
                        if (entry.type() == EntryType.DIRECTORY && depth < options.depth()) {
                            next.add(new String[] {childPath, relative});
                        }
                    }
                }
                level = next;
            }
            return new ListResult(path, result, false);
        } finally {
            LOG.debug("Listed '{}' on server '{}': {} entries", path, server.name(), result.size());
        }
    }

    private static boolean matches(Entry entry, ListOptions options) {
        return options.types().contains(entry.type()) && options.filter().test(entry);
    }

    /**
     * Renames or moves a file or directory on the server.
     *
     * @param createParents create the missing parent directories of {@code target}
     * @param overwrite replace an existing target; when {@code false} an existing target fails the call
     */
    public void move(String source, String target, boolean createParents, boolean overwrite) {
        requirePath(source);
        requirePath(target);
        try {
            if (createParents) {
                mkdirs(parentOf(target), null);
            }
            if (!overwrite && exists(target)) {
                throw new SftpConnectorException(operation("move", source) + ": the target '" + target
                        + "' already exists and overwrite is off");
            }
            rename(source, target, overwrite);
        } catch (IOException e) {
            throw failure("move", source, e);
        }
    }

    /**
     * Renames a file so that it replaces an existing target atomically when the server supports it
     * (the OpenSSH {@code posix-rename} extension or SFTP version 5 and later); otherwise the target
     * is removed first, which leaves a short window without the file.
     */
    private void rename(String source, String target, boolean overwrite) throws IOException {
        if (!overwrite) {
            sftp.rename(source, target);
            return;
        }
        OpenSSHPosixRenameExtension posix = sftp.getExtension(OpenSSHPosixRenameExtension.class);
        if (posix != null && posix.isSupported()) {
            posix.posixRename(source, target);
        } else if (sftp.getVersion() >= SftpConstants.SFTP_V5) {
            sftp.rename(source, target, SftpClient.CopyMode.Overwrite);
        } else {
            if (exists(target)) {
                sftp.remove(target);
            }
            sftp.rename(source, target);
        }
    }

    /**
     * Deletes a file, a symbolic link or a directory. A symbolic link is removed, never followed.
     *
     * @param recursive delete a directory with its content; otherwise a directory must be empty
     * @param ignoreMissing return {@code false} instead of failing when the path does not exist
     * @return whether something was deleted
     */
    public boolean delete(String path, boolean recursive, boolean ignoreMissing) {
        requirePath(path);
        try {
            Attributes attributes;
            try {
                attributes = sftp.lstat(path);
            } catch (SftpException e) {
                if (ignoreMissing && e.getStatus() == SftpConstants.SSH_FX_NO_SUCH_FILE) {
                    return false;
                }
                throw e;
            }
            if (attributes.isDirectory()) {
                if (recursive) {
                    deleteChildren(path);
                }
                sftp.rmdir(path);
            } else {
                sftp.remove(path);
            }
            return true;
        } catch (IOException e) {
            throw failure("delete", path, e);
        }
    }

    private void deleteChildren(String directory) throws IOException {
        List<DirEntry> children = new ArrayList<>();
        try {
            for (DirEntry child : sftp.readDir(directory)) {
                if (!".".equals(child.getFilename()) && !"..".equals(child.getFilename())) {
                    children.add(child);
                }
            }
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        for (DirEntry child : children) {
            String childPath = join(directory, child.getFilename());
            if (child.getAttributes().isDirectory()) {
                deleteChildren(childPath);
                sftp.rmdir(childPath);
            } else {
                sftp.remove(childPath);
            }
        }
    }

    /**
     * Creates a directory.
     *
     * @param parents create the missing parents as well ({@code mkdir -p}); otherwise the parent must exist
     * @param permissions permission bits for the created directories, or {@code null} for the default
     * @return {@code true} if the directory was created, {@code false} if it already existed
     * @throws SftpConnectorException if the path exists and is not a directory
     */
    public boolean mkdir(String path, boolean parents, Integer permissions) {
        requirePath(path);
        try {
            if (parents) {
                return mkdirs(path, permissions);
            }
            if (isDirectory(path)) {
                return false;
            }
            sftp.mkdir(path);
            setPermissions(path, permissions);
            return true;
        } catch (IOException e) {
            throw failure("mkdir", path, e);
        }
    }

    private boolean mkdirs(String path, Integer permissions) throws IOException {
        if (path.isEmpty() || isDirectory(path)) {
            return false;
        }
        StringBuilder prefix = new StringBuilder(path.startsWith("/") ? "/" : "");
        boolean created = false;
        for (String segment : path.split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (prefix.length() > 0 && prefix.charAt(prefix.length() - 1) != '/') {
                prefix.append('/');
            }
            prefix.append(segment);
            String current = prefix.toString();
            if (isDirectory(current)) {
                continue;
            }
            try {
                sftp.mkdir(current);
                setPermissions(current, permissions);
                created = true;
            } catch (IOException e) {
                // a concurrent creator may have won the race
                if (!isDirectory(current)) {
                    throw e;
                }
            }
        }
        return created;
    }

    private boolean isDirectory(String path) throws IOException {
        try {
            return sftp.stat(path).isDirectory();
        } catch (SftpException e) {
            if (e.getStatus() == SftpConstants.SSH_FX_NO_SUCH_FILE) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public void close() {
        IOException failure = null;
        try {
            sftp.close();
        } catch (IOException e) {
            failure = e;
        }
        try {
            session.close();
        } catch (IOException e) {
            if (failure != null) {
                failure.addSuppressed(e);
            } else {
                failure = e;
            }
        }
        if (failure != null) {
            throw new SftpConnectorException(
                    "Cannot close the connection to SFTP server '" + server.name() + "'", failure);
        }
    }

    // ---- helpers ----

    private Entry entry(String path, String name, String relative, Attributes attributes) {
        EntryType type = attributes.isDirectory()
                ? EntryType.DIRECTORY
                : attributes.isRegularFile()
                        ? EntryType.FILE
                        : attributes.isSymbolicLink() ? EntryType.SYMLINK : EntryType.OTHER;
        int bits = attributes.getPermissions() & 07777;
        return new Entry(
                name,
                path,
                relative,
                type,
                attributes.getSize(),
                instant(attributes.getModifyTime()),
                Integer.toOctalString(bits));
    }

    private static Instant instant(FileTime time) {
        return time == null ? null : time.toInstant();
    }

    private static String tempName(String path) {
        byte[] random = new byte[6];
        RANDOM.nextBytes(random);
        return path + "." + HexFormat.of().formatHex(random) + TEMP_SUFFIX;
    }

    /** The directory part of a path without the trailing slash; empty for a relative single name. */
    static String parentOf(String path) {
        String trimmed = path.endsWith("/") && path.length() > 1 ? path.substring(0, path.length() - 1) : path;
        int slash = trimmed.lastIndexOf('/');
        if (slash < 0) {
            return "";
        }
        return slash == 0 ? "/" : trimmed.substring(0, slash);
    }

    static String baseName(String path) {
        String trimmed = path.endsWith("/") && path.length() > 1 ? path.substring(0, path.length() - 1) : path;
        return trimmed.substring(trimmed.lastIndexOf('/') + 1);
    }

    /** Joins a directory and a file name with exactly one slash. */
    public static String join(String directory, String name) {
        if (directory.isEmpty()) {
            return name;
        }
        return directory.endsWith("/") ? directory + name : directory + "/" + name;
    }

    private static IOException ioCause(Exception e) {
        return e instanceof UncheckedIOException unchecked ? unchecked.getCause() : (IOException) e;
    }

    private static void requirePath(String path) {
        if (path == null || path.isBlank()) {
            throw new SftpConnectorException("A remote path is required but was empty");
        }
        if (path.indexOf('\0') >= 0) {
            throw new SftpConnectorException("A remote path must not contain a NUL character");
        }
    }

    private String operation(String operation, String path) {
        return "Cannot " + operation + " '" + path + "' on SFTP server '" + server.name() + "'";
    }

    private SftpConnectorException failure(String operation, String path, IOException cause) {
        String base = operation(operation, path);
        if (cause instanceof SftpException sftpException) {
            String reason = switch (sftpException.getStatus()) {
                case SftpConstants.SSH_FX_NO_SUCH_FILE -> "no such file or directory";
                case SftpConstants.SSH_FX_PERMISSION_DENIED -> "permission denied";
                case SftpConstants.SSH_FX_FILE_ALREADY_EXISTS -> "file already exists";
                case SftpConstants.SSH_FX_DIR_NOT_EMPTY -> "directory not empty";
                default -> SftpConstants.getStatusName(sftpException.getStatus());
            };
            return new SftpConnectorException(base + ": " + reason + " (" + cause.getMessage() + ")", cause);
        }
        return new SftpConnectorException(
                base + ": " + cause.getClass().getSimpleName() + ": " + cause.getMessage(), cause);
    }
}

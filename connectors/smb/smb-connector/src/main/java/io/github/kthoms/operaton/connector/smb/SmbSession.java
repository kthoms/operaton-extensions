/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import static com.hierynomus.msdtyp.AccessMask.DELETE;
import static com.hierynomus.msdtyp.AccessMask.FILE_READ_ATTRIBUTES;
import static com.hierynomus.msdtyp.AccessMask.FILE_READ_DATA;
import static com.hierynomus.msdtyp.AccessMask.FILE_WRITE_ATTRIBUTES;
import static com.hierynomus.msdtyp.AccessMask.FILE_WRITE_DATA;
import static com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_ARCHIVE;
import static com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_DIRECTORY;
import static com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_HIDDEN;
import static com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_NORMAL;
import static com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_READONLY;
import static com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT;
import static com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_SYSTEM;
import static com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_CREATE;
import static com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN;
import static com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OVERWRITE_IF;
import static com.hierynomus.mssmb2.SMB2CreateOptions.FILE_DIRECTORY_FILE;
import static com.hierynomus.mssmb2.SMB2CreateOptions.FILE_NON_DIRECTORY_FILE;
import static com.hierynomus.mssmb2.SMB2CreateOptions.FILE_OPEN_REPARSE_POINT;
import static com.hierynomus.mssmb2.SMB2ShareAccess.FILE_SHARE_DELETE;
import static com.hierynomus.mssmb2.SMB2ShareAccess.FILE_SHARE_READ;
import static com.hierynomus.mssmb2.SMB2ShareAccess.FILE_SHARE_WRITE;

import com.hierynomus.msdtyp.FileTime;
import com.hierynomus.mserref.NtStatus;
import com.hierynomus.msfscc.fileinformation.FileAllInformation;
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation;
import com.hierynomus.mssmb2.SMBApiException;
import com.hierynomus.protocol.commons.EnumWithValue.EnumUtils;
import com.hierynomus.smbj.common.SMBRuntimeException;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.Directory;
import com.hierynomus.smbj.share.DiskEntry;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.File;
import io.github.kthoms.operaton.connector.smb.SmbResults.Entry;
import io.github.kthoms.operaton.connector.smb.SmbResults.EntryType;
import io.github.kthoms.operaton.connector.smb.SmbResults.GetResult;
import io.github.kthoms.operaton.connector.smb.SmbResults.ListResult;
import io.github.kthoms.operaton.connector.smb.SmbResults.PutResult;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One open connection to an SMB share with the file operations of the connectors and the inbound
 * poller. Obtained from {@link SmbServer#open()}; close it (try-with-resources) to end the
 * connection.
 *
 * <p>Every path is relative to the root of the share and is checked by {@link SmbPaths#normalize}
 * before it is used: a path that would leave the share is refused. Symbolic links (reparse points) are
 * listed as such and never followed by this class: a delete removes the link itself.
 *
 * <p>Not thread-safe: use one session per thread. Every failure is an {@link SmbConnectorException}
 * that names the server, the operation and the path.
 */
public final class SmbSession implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SmbSession.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_LIST_DEPTH = 64;
    private static final int CHUNK = 256 * 1024;
    /** The most directory entries one listing looks at, matching or not; bounds the memory of a huge directory. */
    static final int MAX_SCANNED_ENTRIES = 200_000;

    /** Suffix of the temporary name used by an atomic upload. */
    public static final String TEMP_SUFFIX = ".part";

    /**
     * Options of {@link #list(String, ListOptions)}.
     *
     * @param filter applied to the entries that are returned; directories are traversed regardless
     * @param descend whether a directory below the first level is entered; false skips its whole subtree
     * @param depth how many directory levels to read: 1 is the directory itself
     * @param types the kinds of entries to return
     * @param maxEntries cap of the result; the server's {@code max-list-entries} applies as well
     */
    public record ListOptions(
            Predicate<Entry> filter, Predicate<Entry> descend, int depth, Set<EntryType> types, int maxEntries) {

        /** Options that enter every directory. */
        public ListOptions(Predicate<Entry> filter, int depth, Set<EntryType> types, int maxEntries) {
            this(filter, entry -> true, depth, types, maxEntries);
        }

        /** Direct children of the directory, files only, all of them up to {@code maxEntries}. */
        public static ListOptions filesIn(int maxEntries) {
            return new ListOptions(entry -> true, 1, EnumSet.of(EntryType.FILE), maxEntries);
        }
    }

    private final SmbServer server;
    private final Connection connection;
    private final Session session;
    private final DiskShare share;

    SmbSession(SmbServer server, Connection connection, Session session, DiskShare share) {
        this.server = server;
        this.connection = connection;
        this.session = session;
        this.share = share;
    }

    /** The SMB dialect the connection negotiated, for example {@code SMB_3_1_1}. */
    String dialect() {
        return connection.getNegotiatedProtocol().getDialect().name();
    }

    /** Whether the session's messages are encrypted. */
    boolean encrypted() {
        try {
            return session.shouldEncryptData();
        } catch (IOException e) {
            throw new SmbConnectorException(operation("check", "the session") + ": " + e.getMessage(), e);
        }
    }

    /** Whether the session's messages are signed. */
    boolean signed() {
        return session.isSigningRequired();
    }

    /** The server this session is connected to. */
    public SmbServer server() {
        return server;
    }

    /**
     * Metadata of a path; symbolic links are not followed.
     *
     * @throws SmbConnectorException if the path does not exist or is not allowed
     */
    public Entry stat(String path) {
        String p = SmbPaths.normalize(path);
        try {
            return lstat(p);
        } catch (SMBRuntimeException e) {
            throw failure("stat", path, e);
        }
    }

    /** Whether the path exists (a dangling symbolic link counts as existing). */
    public boolean exists(String path) {
        String p = SmbPaths.normalize(path);
        try {
            return existsNormalized(p);
        } catch (SMBRuntimeException e) {
            throw failure("stat", path, e);
        }
    }

    /**
     * Creates a file with {@code content} unless one exists: the server decides atomically, so of several callers
     * exactly one gets {@code true}. Used for claims; the parent directory must exist.
     *
     * @return {@code true} if this call created the file, {@code false} if it already existed
     */
    public boolean createIfAbsent(String path, byte[] content) {
        String p = SmbPaths.normalize(path);
        try {
            try (File file = openForWrite(p, FILE_CREATE, false)) {
                file.write(content, 0, 0, content.length);
            }
            return true;
        } catch (SMBApiException e) {
            if (e.getStatus() == NtStatus.STATUS_OBJECT_NAME_COLLISION) {
                return false;
            }
            throw failure("create", path, e);
        } catch (SMBRuntimeException e) {
            throw failure("create", path, e);
        }
    }

    /**
     * Uploads {@code content} to {@code path}. A call that fails because the connection is lost cannot remove its
     * temporary {@code <name>.<random>.part} file; that file stays (a WARN names it) and is never read by the inbound
     * poller, which ignores {@code .part}.
     *
     * @param createParents create missing parent directories
     * @param atomic upload under a temporary name ({@code <name>.<random>.part}) in the target
     *     directory and rename when complete, so readers never see a partial file
     * @param overwrite replace an existing file; when {@code false} an existing target fails the call
     */
    public PutResult put(String path, byte[] content, boolean createParents, boolean atomic, boolean overwrite) {
        String p = SmbPaths.normalize(path);
        if (p.isEmpty() || path.endsWith("/") || path.endsWith("\\")) {
            throw new SmbConnectorException(operation("put", path) + ": the path is a directory, give a file path");
        }
        Deadline deadline = deadline();
        try {
            if (createParents) {
                mkdirs(SmbPaths.parentOf(p));
            }
            if (!overwrite && existsNormalized(p)) {
                throw new SmbConnectorException(
                        operation("put", path) + ": the file already exists and overwrite is off");
            }
            if (!atomic) {
                try (File file = openForWrite(p, overwrite ? FILE_OVERWRITE_IF : FILE_CREATE, false)) {
                    write(file, content, deadline, path);
                }
                return new PutResult(p, content.length, false);
            }
            String temp = tempName(p);
            try {
                try (File file = openForWrite(temp, FILE_CREATE, true)) {
                    write(file, content, deadline, path);
                    file.rename(SmbPaths.toWire(p), overwrite);
                }
            } catch (SMBRuntimeException | SmbConnectorException e) {
                removeTemp(temp, e);
                throw e;
            }
            return new PutResult(p, content.length, true);
        } catch (SMBRuntimeException e) {
            throw failure("put", path, e);
        }
    }

    private File openForWrite(String path, com.hierynomus.mssmb2.SMB2CreateDisposition disposition, boolean renamable) {
        Set<com.hierynomus.msdtyp.AccessMask> access = EnumSet.of(FILE_WRITE_DATA, FILE_WRITE_ATTRIBUTES);
        if (renamable) {
            access.add(DELETE);
        }
        return share.openFile(
                SmbPaths.toWire(path),
                access,
                EnumSet.of(FILE_ATTRIBUTE_NORMAL),
                EnumSet.of(FILE_SHARE_READ),
                disposition,
                EnumSet.of(FILE_NON_DIRECTORY_FILE));
    }

    private void write(File file, byte[] content, Deadline deadline, String path) {
        long offset = 0;
        while (offset < content.length) {
            deadline.check("put", path);
            int length = (int) Math.min(CHUNK, content.length - offset);
            file.write(content, offset, (int) offset, length);
            offset += length;
        }
    }

    private void removeTemp(String temp, Throwable primary) {
        try {
            if (existsNormalized(temp)) {
                deleteEntry(temp);
            }
        } catch (SMBRuntimeException | SmbConnectorException e) {
            primary.addSuppressed(e);
            LOG.warn("Could not remove the temporary upload file '{}' on SMB server '{}'", temp, server.name());
        }
    }

    /**
     * Downloads a file into memory.
     *
     * @param maxBytes the largest accepted file; never above the server's {@code max-download-bytes}
     * @param deleteAfter delete the file after it was read completely
     * @throws SmbFileTooLargeException when the file is larger than {@code maxBytes}; nothing is
     *     downloaded when the size is known up front
     */
    public GetResult get(String path, long maxBytes, boolean deleteAfter) {
        String p = SmbPaths.normalize(path);
        long limit = Math.min(maxBytes, server.settings().getMaxDownloadBytes());
        if (limit <= 0) {
            throw new SmbConnectorException(operation("get", path) + ": the size limit must be positive, was " + limit);
        }
        Deadline deadline = deadline();
        try {
            Entry entry = lstat(p);
            if (entry.type() != EntryType.FILE) {
                throw new SmbConnectorException(operation("get", path) + ": the path is a "
                        + entry.type().id() + ", not a regular file");
            }
            if (entry.size() > limit) {
                throw tooLarge(path, entry.size(), limit);
            }
            byte[] content;
            try (File file = share.openFile(
                    SmbPaths.toWire(p),
                    EnumSet.of(FILE_READ_DATA, FILE_READ_ATTRIBUTES),
                    EnumSet.of(FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(FILE_SHARE_READ, FILE_SHARE_WRITE, FILE_SHARE_DELETE),
                    FILE_OPEN,
                    EnumSet.of(FILE_NON_DIRECTORY_FILE, FILE_OPEN_REPARSE_POINT))) {
                // checked on the opened handle: a swap to a link after the stat above is not followed
                if (EnumUtils.isSet(
                        file.getFileInformation().getBasicInformation().getFileAttributes(),
                        FILE_ATTRIBUTE_REPARSE_POINT)) {
                    throw new SmbConnectorException(
                            operation("get", path) + ": the path is a symlink, not a regular file");
                }
                content = readAll(file, limit, deadline, path);
            }
            if (deleteAfter) {
                deleteEntry(p);
            }
            return new GetResult(p, content, entry.modifiedTime(), deleteAfter);
        } catch (SMBRuntimeException e) {
            throw failure("get", path, e);
        }
    }

    private byte[] readAll(File file, long limit, Deadline deadline, String path) {
        // one byte more than the limit tells a file within the limit from one that grew past it
        int capacity = readLength(limit);
        byte[] buffer = new byte[(int) Math.min(capacity, (long) CHUNK)];
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(buffer.length);
        long offset = 0;
        while (offset < capacity) {
            deadline.check("get", path);
            int want = (int) Math.min(buffer.length, capacity - offset);
            int read = file.read(buffer, offset, 0, want);
            if (read <= 0) {
                break;
            }
            out.write(buffer, 0, read);
            offset += read;
        }
        if (offset > limit) {
            throw tooLarge(path, offset, limit);
        }
        return out.toByteArray();
    }

    /**
     * How many bytes to read to tell a file within {@code limit} from one above it: the limit plus one. The limit is
     * checked against {@link SmbServerConfig#MAX_DOWNLOAD_BYTES_CEILING} first, so the sum and the cast to
     * {@code int} cannot overflow (a wrapped value would read nothing and report an empty download as success).
     */
    static int readLength(long limit) {
        if (limit <= 0 || limit > SmbServerConfig.MAX_DOWNLOAD_BYTES_CEILING) {
            throw new IllegalArgumentException("the size limit must be between 1 and "
                    + SmbServerConfig.MAX_DOWNLOAD_BYTES_CEILING + ", was " + limit);
        }
        return Math.toIntExact(Math.addExact(limit, 1L));
    }

    private SmbFileTooLargeException tooLarge(String path, long size, long limit) {
        return new SmbFileTooLargeException(
                operation("get", path) + ": the file is "
                        + (size > limit && size < Integer.MAX_VALUE ? size + " bytes" : "larger than the limit")
                        + ", above the download limit of " + limit
                        + " bytes; raise 'max-download-bytes' of the server (or 'maxSize' on the call, which can only lower it)");
    }

    /**
     * Lists a directory, optionally recursively.
     *
     * @param path the directory ({@code /} is the root of the share)
     * @param options filters, depth and cap
     */
    public ListResult list(String path, ListOptions options) {
        String start = SmbPaths.normalize(path);
        if (options.depth() < 1 || options.depth() > MAX_LIST_DEPTH) {
            throw new SmbConnectorException(operation("list", path) + ": depth must be between 1 and " + MAX_LIST_DEPTH
                    + ", was " + options.depth());
        }
        int cap = Math.min(options.maxEntries(), server.settings().getMaxListEntries());
        Deadline deadline = deadline();
        List<Entry> result = new ArrayList<>();
        int scanned = 0;
        try {
            // breadth-first by level so 'depth' is exact; each directory is sorted by name for stable results
            List<String[]> level = new ArrayList<>();
            level.add(new String[] {start, ""});
            for (int depth = 1; depth <= options.depth() && !level.isEmpty(); depth++) {
                List<String[]> next = new ArrayList<>();
                for (String[] directory : level) {
                    List<FileIdBothDirectoryInformation> children = new ArrayList<>();
                    try (Directory dir = openDirectory(directory[0], FILE_READ_ATTRIBUTES)) {
                        Iterator<FileIdBothDirectoryInformation> iterator = dir.iterator();
                        while (iterator.hasNext()) {
                            deadline.check("list", path);
                            FileIdBothDirectoryInformation child = iterator.next();
                            String name = child.getFileName();
                            if (".".equals(name) || "..".equals(name)) {
                                continue;
                            }
                            if (++scanned > MAX_SCANNED_ENTRIES) {
                                throw new SmbConnectorException(operation("list", path)
                                        + ": more than " + MAX_SCANNED_ENTRIES
                                        + " directory entries to look at; list a smaller directory");
                            }
                            children.add(child);
                        }
                    }
                    children.sort(Comparator.comparing(FileIdBothDirectoryInformation::getFileName));
                    for (FileIdBothDirectoryInformation child : children) {
                        String childPath = SmbPaths.join(directory[0], child.getFileName());
                        String relative =
                                directory[1].isEmpty() ? child.getFileName() : directory[1] + "/" + child.getFileName();
                        Entry entry = entry(
                                childPath,
                                child.getFileName(),
                                relative,
                                child.getFileAttributes(),
                                child.getEndOfFile(),
                                child.getLastWriteTime());
                        if (options.types().contains(entry.type())
                                && options.filter().test(entry)) {
                            if (result.size() >= cap) {
                                return new ListResult(start, result, true);
                            }
                            result.add(entry);
                        }
                        if (entry.type() == EntryType.DIRECTORY
                                && depth < options.depth()
                                && options.descend().test(entry)) {
                            next.add(new String[] {childPath, relative});
                        }
                    }
                }
                level = next;
            }
            return new ListResult(start, result, false);
        } catch (SMBRuntimeException e) {
            throw failure("list", path, e);
        } finally {
            LOG.debug("Listed '{}' on SMB server '{}': {} entries", start, server.name(), result.size());
        }
    }

    /**
     * Renames or moves a file or directory on the share.
     *
     * @param createParents create the missing parent directories of {@code target}
     * @param overwrite replace an existing target; when {@code false} an existing target fails the call
     */
    public void move(String source, String target, boolean createParents, boolean overwrite) {
        String from = SmbPaths.normalize(source);
        String to = SmbPaths.normalize(target);
        if (from.isEmpty() || to.isEmpty()) {
            throw new SmbConnectorException(operation("move", source) + ": the root of the share cannot be moved");
        }
        try {
            if (createParents) {
                mkdirs(SmbPaths.parentOf(to));
            }
            if (!overwrite && existsNormalized(to)) {
                throw new SmbConnectorException(operation("move", source) + ": the target '" + target
                        + "' already exists and overwrite is off");
            }
            try (DiskEntry entry = share.open(
                    SmbPaths.toWire(from),
                    EnumSet.of(DELETE, FILE_READ_ATTRIBUTES),
                    EnumSet.of(FILE_ATTRIBUTE_NORMAL),
                    EnumSet.of(FILE_SHARE_READ, FILE_SHARE_WRITE, FILE_SHARE_DELETE),
                    FILE_OPEN,
                    EnumSet.of(FILE_OPEN_REPARSE_POINT))) {
                entry.rename(SmbPaths.toWire(to), overwrite);
            }
        } catch (SMBRuntimeException e) {
            throw failure("move", source, e);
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
        String p = SmbPaths.normalize(path);
        if (p.isEmpty()) {
            throw new SmbConnectorException(operation("delete", path) + ": the root of the share cannot be deleted");
        }
        try {
            Entry entry;
            try {
                entry = lstat(p);
            } catch (SMBApiException e) {
                if (ignoreMissing && isNotFound(e)) {
                    return false;
                }
                throw e;
            }
            if (entry.type() == EntryType.DIRECTORY && recursive) {
                deleteChildren(p, deadline(), path);
            }
            deleteEntry(p);
            return true;
        } catch (SMBRuntimeException e) {
            throw failure("delete", path, e);
        }
    }

    private void deleteChildren(String directory, Deadline deadline, String path) {
        List<FileIdBothDirectoryInformation> children = new ArrayList<>();
        try (Directory dir = openDirectory(directory, FILE_READ_ATTRIBUTES)) {
            for (FileIdBothDirectoryInformation child : dir) {
                deadline.check("delete", path);
                if (!".".equals(child.getFileName()) && !"..".equals(child.getFileName())) {
                    children.add(child);
                }
            }
        }
        for (FileIdBothDirectoryInformation child : children) {
            String childPath = SmbPaths.join(directory, child.getFileName());
            boolean realDirectory = EnumUtils.isSet(child.getFileAttributes(), FILE_ATTRIBUTE_DIRECTORY)
                    && !EnumUtils.isSet(child.getFileAttributes(), FILE_ATTRIBUTE_REPARSE_POINT);
            if (realDirectory) {
                deleteChildren(childPath, deadline, path);
            }
            deleteEntry(childPath);
        }
    }

    /** Deletes one entry; opening with the reparse-point option deletes a link itself instead of its target. */
    private void deleteEntry(String path) {
        try (DiskEntry entry = share.open(
                SmbPaths.toWire(path),
                EnumSet.of(DELETE, FILE_READ_ATTRIBUTES),
                EnumSet.of(FILE_ATTRIBUTE_NORMAL),
                EnumSet.of(FILE_SHARE_READ, FILE_SHARE_WRITE, FILE_SHARE_DELETE),
                FILE_OPEN,
                EnumSet.of(FILE_OPEN_REPARSE_POINT))) {
            entry.deleteOnClose();
        }
    }

    /**
     * Creates a directory.
     *
     * @param parents create the missing parents as well ({@code mkdir -p}); otherwise the parent must exist
     * @return {@code true} if the directory was created, {@code false} if it already existed
     * @throws SmbConnectorException if the path exists and is not a directory
     */
    public boolean mkdir(String path, boolean parents) {
        String p = SmbPaths.normalize(path);
        if (p.isEmpty()) {
            return false;
        }
        try {
            if (parents) {
                return mkdirs(p);
            }
            if (isDirectory(p)) {
                return false;
            }
            share.mkdir(SmbPaths.toWire(p));
            return true;
        } catch (SMBRuntimeException e) {
            throw failure("mkdir", path, e);
        }
    }

    private boolean mkdirs(String path) {
        if (path.isEmpty() || isDirectory(path)) {
            return false;
        }
        StringBuilder prefix = new StringBuilder();
        boolean created = false;
        for (String segment : path.split("/")) {
            if (prefix.length() > 0) {
                prefix.append('/');
            }
            prefix.append(segment);
            String current = prefix.toString();
            if (isDirectory(current)) {
                continue;
            }
            try {
                share.mkdir(SmbPaths.toWire(current));
                created = true;
            } catch (SMBApiException e) {
                // a concurrent creator may have won the race
                if (!isDirectory(current)) {
                    throw e;
                }
            }
        }
        return created;
    }

    private boolean isDirectory(String path) {
        try {
            return lstat(path).type() == EntryType.DIRECTORY;
        } catch (SMBApiException e) {
            if (isNotFound(e)) {
                return false;
            }
            throw e;
        }
    }

    private boolean existsNormalized(String path) {
        try {
            lstat(path);
            return true;
        } catch (SMBApiException e) {
            if (isNotFound(e)) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public void close() {
        RuntimeException failure = null;
        for (AutoCloseable resource : new AutoCloseable[] {share, session, connection}) {
            try {
                resource.close();
            } catch (Exception e) {
                if (failure == null) {
                    failure = new SmbConnectorException(
                            "Cannot close the connection to SMB server '" + server.name() + "'", e);
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    // ---- helpers ----

    private Entry lstat(String path) {
        if (path.isEmpty()) {
            try (Directory root = openDirectory("", FILE_READ_ATTRIBUTES)) {
                return entryOf(root, "", "");
            }
        }
        try (DiskEntry entry = share.open(
                SmbPaths.toWire(path),
                EnumSet.of(FILE_READ_ATTRIBUTES),
                EnumSet.of(FILE_ATTRIBUTE_NORMAL),
                EnumSet.of(FILE_SHARE_READ, FILE_SHARE_WRITE, FILE_SHARE_DELETE),
                FILE_OPEN,
                EnumSet.of(FILE_OPEN_REPARSE_POINT))) {
            return entryOf(entry, path, SmbPaths.baseName(path));
        }
    }

    private Entry entryOf(DiskEntry entry, String path, String name) {
        FileAllInformation info = entry.getFileInformation();
        return entry(
                path,
                name,
                name,
                info.getBasicInformation().getFileAttributes(),
                info.getStandardInformation().getEndOfFile(),
                info.getBasicInformation().getLastWriteTime());
    }

    private Directory openDirectory(String path, com.hierynomus.msdtyp.AccessMask access) {
        return share.openDirectory(
                SmbPaths.toWire(path),
                EnumSet.of(access, com.hierynomus.msdtyp.AccessMask.FILE_LIST_DIRECTORY),
                EnumSet.of(FILE_ATTRIBUTE_DIRECTORY),
                EnumSet.of(FILE_SHARE_READ, FILE_SHARE_WRITE, FILE_SHARE_DELETE),
                FILE_OPEN,
                EnumSet.of(FILE_DIRECTORY_FILE));
    }

    private static Entry entry(
            String path, String name, String relative, long attributes, long size, FileTime modified) {
        EntryType type = EnumUtils.isSet(attributes, FILE_ATTRIBUTE_REPARSE_POINT)
                ? EntryType.SYMLINK
                : EnumUtils.isSet(attributes, FILE_ATTRIBUTE_DIRECTORY) ? EntryType.DIRECTORY : EntryType.FILE;
        List<String> words = new ArrayList<>();
        if (EnumUtils.isSet(attributes, FILE_ATTRIBUTE_READONLY)) {
            words.add("readonly");
        }
        if (EnumUtils.isSet(attributes, FILE_ATTRIBUTE_HIDDEN)) {
            words.add("hidden");
        }
        if (EnumUtils.isSet(attributes, FILE_ATTRIBUTE_SYSTEM)) {
            words.add("system");
        }
        if (EnumUtils.isSet(attributes, FILE_ATTRIBUTE_ARCHIVE)) {
            words.add("archive");
        }
        return new Entry(
                name,
                path,
                relative,
                type,
                type == EntryType.DIRECTORY ? 0 : size,
                modified == null ? null : modified.toInstant(),
                String.join(",", words));
    }

    private static String tempName(String path) {
        byte[] random = new byte[6];
        RANDOM.nextBytes(random);
        return path + "." + HexFormat.of().formatHex(random) + TEMP_SUFFIX;
    }

    private static boolean isNotFound(SMBApiException e) {
        NtStatus status = e.getStatus();
        return status == NtStatus.STATUS_OBJECT_NAME_NOT_FOUND
                || status == NtStatus.STATUS_OBJECT_PATH_NOT_FOUND
                || status == NtStatus.STATUS_NO_SUCH_FILE;
    }

    private Deadline deadline() {
        Duration timeout = server.settings().getOperationTimeout();
        return new Deadline(server.clock().instant().plus(timeout), timeout);
    }

    /** The point in time at which a long operation gives up. */
    private final class Deadline {
        private final Instant end;
        private final Duration timeout;

        Deadline(Instant end, Duration timeout) {
            this.end = end;
            this.timeout = timeout;
        }

        void check(String operation, String path) {
            if (server.clock().instant().isAfter(end)) {
                throw new SmbConnectorException(
                        operation(operation, path) + ": not finished within the operation-timeout of " + timeout
                                + "; raise 'operation-timeout' of the server for slow or large transfers");
            }
        }
    }

    private String operation(String operation, String path) {
        return "Cannot " + operation + " '" + path + "' on SMB server '" + server.name() + "'";
    }

    private SmbConnectorException failure(String operation, String path, SMBRuntimeException cause) {
        String base = operation(operation, path);
        if (!(cause instanceof SMBApiException api)) {
            return new SmbConnectorException(
                    base + ": " + cause.getClass().getSimpleName() + ": " + cause.getMessage(), cause);
        }
        NtStatus status = api.getStatus();
        String reason = status == null
                ? "status 0x" + Long.toHexString(api.getStatusCode())
                : switch (status) {
                    case STATUS_OBJECT_NAME_NOT_FOUND, STATUS_OBJECT_PATH_NOT_FOUND, STATUS_NO_SUCH_FILE ->
                        "no such file or directory";
                    case STATUS_ACCESS_DENIED -> "access denied";
                    case STATUS_OBJECT_NAME_COLLISION -> "file already exists";
                    case STATUS_DIRECTORY_NOT_EMPTY -> "directory not empty";
                    case STATUS_SHARING_VIOLATION -> "the file is in use by another client (sharing violation)";
                    case STATUS_NOT_A_DIRECTORY -> "not a directory";
                    case STATUS_FILE_IS_A_DIRECTORY -> "is a directory";
                    default -> status.name();
                };
        return new SmbConnectorException(base + ": " + reason + " (" + api.getMessage() + ")", cause);
    }
}

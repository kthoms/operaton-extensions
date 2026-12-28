/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import io.github.kthoms.operaton.connector.ftp.FtpResults.Entry;
import io.github.kthoms.operaton.connector.ftp.FtpResults.EntryType;
import io.github.kthoms.operaton.connector.ftp.FtpResults.GetResult;
import io.github.kthoms.operaton.connector.ftp.FtpResults.ListResult;
import io.github.kthoms.operaton.connector.ftp.FtpResults.PutResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.Socket;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPClientConfig;
import org.apache.commons.net.ftp.FTPCmd;
import org.apache.commons.net.ftp.FTPFile;
import org.apache.commons.net.ftp.FTPFileEntryParser;
import org.apache.commons.net.ftp.FTPReply;
import org.apache.commons.net.ftp.parser.DefaultFTPFileEntryParserFactory;
import org.apache.commons.net.ftp.parser.MLSxEntryParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One open connection to an FTP or FTPS server with the file operations of the connectors and the inbound
 * poller. Obtained from {@link FtpServer#open()}; close it (try-with-resources) to end the connection.
 *
 * <p>Not thread-safe: use one session per thread. Every failure is an {@link FtpConnectorException} that names
 * the server, the operation and the path, and the reply code of the server. It never contains the text of the
 * server's reply, which can hold anything and would land in the process history; the text is logged at DEBUG.
 *
 * <p>{@link #close()} never fails the caller: when it runs the operation has finished, and a server that drops
 * the connection on {@code QUIT} must not turn a confirmed upload into a failed job that a retry would repeat.
 * It logs a WARN with the server name instead.
 *
 * <p>FTP has no atomic "create if absent" and no atomic "rename over": an upload without {@code overwrite} and a
 * move without {@code overwrite} check first. An overwriting upload or move never deletes the target before the
 * replacement is in place: it renames the target to a unique backup name ({@code <name>.<random>.bak}), renames the
 * new file onto the target and deletes the backup; when the second rename fails, the backup is renamed back, and
 * when that fails too the call fails with a {@link ReplaceFailedException} and the backup (and, for an upload, the
 * temporary file with the new content) stays on the server. For a short moment the target name does not exist. FTP
 * also answers 550 both for "does not exist" and "not allowed"; the
 * operations that treat a missing path specially ({@code exists}, {@code ignoreMissing}, a listing) read 550 as missing
 * (450 too for a listing, which is what ProFTPD and Apache MINA FtpServer answer for a missing directory), and
 * 501 too for {@code MLST}, which is what Apache MINA FtpServer answers for a path that does not exist.
 */
public final class FtpSession implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FtpSession.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_LIST_DEPTH = 64;

    /** The longest line of a directory listing that is accepted, in characters. */
    private static final int MAX_LISTING_LINE = 8192;

    /** MLSD entries that describe the directory itself or its parent. */
    private static final Pattern MLSX_SELF = Pattern.compile("(?i)(^|;)\\s*type=(cdir|pdir)(;|\\s)");

    /**
     * The {@code type} fact of an MLSD line with an operating system specific value such as {@code
     * OS.unix=slink:/target}, which Commons Net cannot parse.
     */
    private static final Pattern MLSX_OS_TYPE = Pattern.compile("(?i)(^|;)type=(OS\\.[^;]*)");

    /** The operating system specific types that are symbolic links. */
    private static final Pattern MLSX_LINK_TYPE = Pattern.compile("(?i)^OS\\.unix=(slink|symlink)\\b");

    /** Suffix of the temporary name used by an atomic upload. */
    public static final String TEMP_SUFFIX = ".part";

    /** Suffix of the backup name the previous file carries while an overwriting upload or move is under way. */
    public static final String BACKUP_SUFFIX = ".bak";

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

    private final FtpServer server;
    private final FTPClient client;
    private final DataChannel channel;
    private Boolean mlsx;
    private volatile boolean unusable;
    private final CallDeadline deadline;
    private final boolean ownsDeadline;

    FtpSession(FtpServer server, FTPClient client, DataChannel channel, CallDeadline deadline, boolean ownsDeadline) {
        this.server = server;
        this.client = client;
        this.channel = channel;
        // the whole call, not only the idle time between two bytes: see CallDeadline
        this.deadline = deadline;
        this.ownsDeadline = ownsDeadline;
    }

    private FtpConnectorException expired(String base) {
        return new FtpConnectorException(base + ": the call exceeded the call-timeout of " + deadline.limit()
                + " and its connection was closed");
    }

    /** The deadline of the call this session belongs to. */
    CallDeadline deadline() {
        return deadline;
    }

    /** The server this session is connected to. */
    public FtpServer server() {
        return server;
    }

    /**
     * Metadata of a path; symbolic links are not followed.
     *
     * @throws FtpConnectorException if the path does not exist
     */
    public Entry stat(String path) {
        requirePath(path);
        requireUsable();
        try {
            FTPFile file = lookup(path);
            if (file == null) {
                throw new FtpConnectorException(operation("stat", path) + ": no such file or directory");
            }
            return entry(path, baseName(path), baseName(path), file);
        } catch (IOException e) {
            throw failure("stat", path, e);
        }
    }

    /** Whether the path exists. FTP answers 550 for a missing and for a forbidden path; both read as missing. */
    public boolean exists(String path) {
        requirePath(path);
        requireUsable();
        try {
            return lookup(path) != null;
        } catch (IOException e) {
            throw failure("stat", path, e);
        }
    }

    /**
     * Uploads {@code content} to {@code path}.
     *
     * @param createParents create missing parent directories
     * @param atomic upload under a temporary name ({@code <name>.<random>.part}) in the target directory and
     *     rename when complete, so readers never see a partial file
     * @param overwrite replace an existing file; when {@code false} an existing target fails the call
     */
    public PutResult put(String path, byte[] content, boolean createParents, boolean atomic, boolean overwrite) {
        requirePath(path);
        requireUsable();
        if (path.endsWith("/")) {
            throw new FtpConnectorException(operation("put", path) + ": the path is a directory, give a file path");
        }
        try {
            if (createParents) {
                mkdirs(parentOf(path));
            }
            if (!overwrite && lookup(path) != null) {
                throw new FtpConnectorException(
                        operation("put", path) + ": the file already exists and overwrite is off");
            }
            if (!atomic) {
                store(path, content);
                return new PutResult(path, content.length, false);
            }
            String temp = tempName(path);
            try {
                store(temp, content);
                FTPFile existing = overwrite ? lookup(path) : null;
                if (existing != null && existing.isDirectory()) {
                    throw new FtpConnectorException(
                            operation("put", path) + ": the target is a directory and is not replaced");
                }
                renameOver(temp, path, existing != null, "put");
            } catch (ReplaceFailedException e) {
                // the new content exists only in the temporary file: it stays
                throw e;
            } catch (IOException | RuntimeException e) {
                noteFailure(e);
                removeTemp(temp, e);
                throw e;
            }
            return new PutResult(path, content.length, true);
        } catch (IOException e) {
            throw failure("put", path, e);
        }
    }

    private void store(String path, byte[] content) throws IOException {
        OutputStream out = client.storeFileStream(path);
        if (out == null) {
            throw replyFailure("the server did not accept the upload");
        }
        try (out) {
            out.write(content);
        }
        // the 226 reply says the server has the whole file: a dropped data connection looks like the end of the data
        if (!client.completePendingCommand()) {
            throw replyFailure("the server did not confirm the upload");
        }
    }

    private void removeTemp(String temp, Throwable primary) {
        try {
            if (!unusable && !client.deleteFile(temp) && client.getReplyCode() != 550) {
                LOG.warn(
                        "Could not remove the temporary upload file '{}' on server '{}' (reply {})",
                        temp,
                        server.name(),
                        client.getReplyCode());
            }
        } catch (IOException | RuntimeException e) {
            primary.addSuppressed(e);
            LOG.warn("Could not remove the temporary upload file '{}' on server '{}'", temp, server.name());
        }
    }

    /**
     * Downloads a file into memory.
     *
     * @param maxBytes the largest accepted file; never above the server's {@code max-download-bytes}
     * @param deleteAfter delete the remote file after it was read completely
     * @throws FtpFileTooLargeException when the file is larger than {@code maxBytes}; nothing is downloaded when the
     *     size is known up front
     */
    public GetResult get(String path, long maxBytes, boolean deleteAfter) {
        requirePath(path);
        requireUsable();
        long limit = Math.min(maxBytes, server.settings().getMaxDownloadBytes());
        if (limit <= 0) {
            throw new FtpConnectorException(operation("get", path) + ": the size limit must be positive, was " + limit);
        }
        try {
            FTPFile file = lookup(path);
            if (file == null) {
                throw new FtpConnectorException(operation("get", path) + ": no such file or directory");
            }
            if (file.isDirectory()) {
                throw new FtpConnectorException(operation("get", path) + ": the path is a directory");
            }
            if (file.getSize() > limit) {
                throw tooLarge(path, file.getSize(), limit);
            }
            byte[] content;
            InputStream in = client.retrieveFileStream(path);
            if (in == null) {
                throw replyFailure("the server did not accept the download");
            }
            try (in) {
                content = in.readNBytes(readLength(limit));
                if (content.length > limit) {
                    // the rest of the data is not read: the connection cannot be used for another command
                    unusable = true;
                    throw tooLarge(path, content.length, limit);
                }
            }
            // a dropped data connection looks like the end of the file; only the 226 reply says it was complete
            if (!client.completePendingCommand()) {
                throw replyFailure("the server did not confirm the download as complete");
            }
            if (deleteAfter) {
                removeFile(path);
            }
            return new GetResult(path, content, instant(file), deleteAfter);
        } catch (IOException e) {
            throw failure("get", path, e);
        }
    }

    /**
     * How many bytes to read to tell a file within {@code limit} from one above it: the limit plus one. The limit is
     * checked against {@link FtpServerConfig#MAX_DOWNLOAD_BYTES_CEILING} first, so the sum and the cast to
     * {@code int} cannot overflow (a wrapped value would read nothing and report an empty download as success).
     */
    static int readLength(long limit) {
        if (limit <= 0 || limit > FtpServerConfig.MAX_DOWNLOAD_BYTES_CEILING) {
            throw new IllegalArgumentException("the size limit must be between 1 and "
                    + FtpServerConfig.MAX_DOWNLOAD_BYTES_CEILING + ", was " + limit);
        }
        return Math.toIntExact(Math.addExact(limit, 1L));
    }

    private FtpFileTooLargeException tooLarge(String path, long size, long limit) {
        return new FtpFileTooLargeException(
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
        requireUsable();
        if (options.depth() < 1 || options.depth() > MAX_LIST_DEPTH) {
            throw new FtpConnectorException(operation("list", path) + ": depth must be between 1 and " + MAX_LIST_DEPTH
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
                    List<FTPFile> children;
                    try {
                        children = readDirectory(directory[0]);
                        if (children.isEmpty() && !isDirectory(directory[0])) {
                            // some servers (Apache MINA FtpServer) answer MLSD of a missing path with an empty listing
                            throw new FtpNotFound(0);
                        }
                    } catch (IOException e) {
                        throw failure("list", directory[0], e);
                    }
                    children.sort(Comparator.comparing(FTPFile::getName));
                    for (FTPFile child : children) {
                        String childPath = join(directory[0], child.getName());
                        String relative =
                                directory[1].isEmpty() ? child.getName() : directory[1] + "/" + child.getName();
                        Entry entry = entry(childPath, child.getName(), relative, child);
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
     * @param overwrite replace an existing target file; when {@code false} an existing target fails the call. FTP
     *     cannot rename over a file atomically: the target is renamed to a backup name first and the backup is
     *     deleted once the source is in place (see the class description)
     */
    public void move(String source, String target, boolean createParents, boolean overwrite) {
        requirePath(source);
        requirePath(target);
        requireUsable();
        try {
            if (createParents) {
                mkdirs(parentOf(target));
            }
            FTPFile existing = lookup(target);
            if (existing != null) {
                if (!overwrite) {
                    throw new FtpConnectorException(
                            operation("move", source) + ": the target already exists and overwrite is off");
                }
                if (existing.isDirectory()) {
                    throw new FtpConnectorException(
                            operation("move", source) + ": the target is a directory and is not replaced");
                }
            }
            renameOver(source, target, existing != null, "move");
        } catch (IOException e) {
            throw failure("move", source, e);
        }
    }

    /**
     * Renames {@code source} to {@code target}. When {@code targetExists}, the existing file is renamed to a backup
     * name first, so that a failure never leaves the target without its previous content.
     */
    private void renameOver(String source, String target, boolean targetExists, String operation) throws IOException {
        if (!targetExists) {
            rename(source, target);
            return;
        }
        String backup = backupName(target);
        // nothing changed yet when this fails
        rename(target, backup);
        try {
            rename(source, target);
        } catch (IOException | RuntimeException e) {
            noteFailure(e);
            boolean restored = false;
            if (!unusable) {
                try {
                    rename(backup, target);
                    restored = true;
                } catch (IOException | RuntimeException restore) {
                    noteFailure(restore);
                    e.addSuppressed(restore);
                }
            }
            if (restored) {
                // the previous content is back; the caller sees the failure of the replacement
                throw e;
            }
            boolean upload = "put".equals(operation);
            LOG.error(
                    "FTP server '{}': the {} could not put the new file in place and could not restore the previous "
                            + "one; the previous content is kept in a file next to the target whose name ends with '{}'",
                    server.name(),
                    operation,
                    BACKUP_SUFFIX);
            throw new ReplaceFailedException(
                    operation(operation, target)
                            + ": the replacement failed and the previous file could not be restored; the previous "
                            + "content stays in a file next to the target whose name ends with '" + BACKUP_SUFFIX + "'"
                            + (upload
                                    ? " and the new content in one whose name ends with '" + TEMP_SUFFIX + "'"
                                    : ", the source is unchanged")
                            + " (see 'Recovery' in the README)",
                    e);
        }
        try {
            removeFile(backup);
        } catch (IOException | RuntimeException e) {
            // the replacement is confirmed: a retry would repeat it, so the call succeeds
            noteFailure(e);
            LOG.warn(
                    "FTP server '{}': the file was replaced but its backup (a file next to the target whose name ends "
                            + "with '{}') could not be deleted: {}",
                    server.name(),
                    BACKUP_SUFFIX,
                    FtpServer.describe(e));
        }
    }

    /** The replacement of a file failed after the target was renamed away, and the target could not be restored. */
    private static final class ReplaceFailedException extends FtpConnectorException {
        private static final long serialVersionUID = 1L;

        ReplaceFailedException(String message, Throwable cause) {
            super(message, cause instanceof FtpReplyException ? cause : FtpServer.causeOf(cause));
        }
    }

    private void rename(String source, String target) throws IOException {
        if (!client.rename(source, target)) {
            throw replyFailure("the server did not rename the file");
        }
    }

    private void removeFile(String path) throws IOException {
        if (!client.deleteFile(path)) {
            throw replyFailure("the server did not delete the file");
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
        requireUsable();
        try {
            FTPFile file = lookup(path);
            if (file == null) {
                if (ignoreMissing) {
                    return false;
                }
                throw new FtpConnectorException(operation("delete", path) + ": no such file or directory");
            }
            if (file.isDirectory()) {
                if (recursive) {
                    deleteChildren(path, 1);
                }
                removeDirectory(path);
            } else {
                removeFile(path);
            }
            return true;
        } catch (IOException e) {
            throw failure("delete", path, e);
        }
    }

    private void removeDirectory(String path) throws IOException {
        if (!client.removeDirectory(path)) {
            throw replyFailure("the server did not remove the directory (it must be empty)");
        }
    }

    /**
     * Deletes the content of a directory, at most {@value #MAX_LIST_DEPTH} levels deep (the depth limit of a
     * listing). Only an entry that the server reports as a directory is entered; anything else, a link included
     * (LIST {@code l} is a symbolic link, an MLSD type other than {@code file}, {@code dir}, {@code cdir} and
     * {@code pdir} is of the kind {@code other}), is removed with {@code DELE}, which removes a link and never
     * its target. A server that reports a link to a directory as a plain directory cannot be told apart from a
     * directory: the depth limit bounds what it can make the call traverse.
     */
    private void deleteChildren(String directory, int depth) throws IOException {
        if (depth > MAX_LIST_DEPTH) {
            throw new FtpConnectorException("Cannot delete on FTP server '" + server.name()
                    + "': the directories are nested deeper than " + MAX_LIST_DEPTH + " levels");
        }
        for (FTPFile child : readDirectory(directory)) {
            String childPath = join(directory, child.getName());
            if (child.isDirectory()) {
                deleteChildren(childPath, depth + 1);
                removeDirectory(childPath);
            } else {
                removeFile(childPath);
            }
        }
    }

    /**
     * Creates a directory.
     *
     * @param parents create the missing parents as well ({@code mkdir -p}); otherwise the parent must exist
     * @return {@code true} if the directory was created, {@code false} if it already existed
     * @throws FtpConnectorException if the path exists and is not a directory
     */
    public boolean mkdir(String path, boolean parents) {
        requirePath(path);
        requireUsable();
        try {
            if (parents) {
                return mkdirs(path);
            }
            if (isDirectory(path)) {
                return false;
            }
            makeDirectory(path);
            return true;
        } catch (IOException e) {
            throw failure("mkdir", path, e);
        }
    }

    private boolean mkdirs(String path) throws IOException {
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
                makeDirectory(current);
                created = true;
            } catch (IOException e) {
                noteFailure(e);
                // a concurrent creator may have won the race
                if (unusable || !isDirectory(current)) {
                    throw e;
                }
            }
        }
        return created;
    }

    private void makeDirectory(String path) throws IOException {
        if (!client.makeDirectory(path)) {
            throw replyFailure("the server did not create the directory");
        }
    }

    private boolean isDirectory(String path) throws IOException {
        FTPFile file = lookup(path);
        return file != null && file.isDirectory();
    }

    /** Ends the connection. Never throws: see the class description. */
    @Override
    public void close() {
        if (ownsDeadline) {
            deadline.cancel();
        }
        try {
            // no QUIT on a connection the deadline closed
            if (client.isConnected() && !unusable && !deadline.expired()) {
                client.logout();
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn(
                    "FTP server '{}' did not acknowledge the end of the session ({}); the operation itself completed",
                    server.name(),
                    FtpServer.describe(e));
        } finally {
            try {
                if (client.isConnected()) {
                    client.disconnect();
                }
            } catch (IOException | RuntimeException e) {
                if (deadline.expired()) {
                    LOG.debug("The connection to FTP server '{}' was closed by the call deadline", server.name(), e);
                } else {
                    LOG.warn(
                            "Could not close the connection to FTP server '{}' cleanly ({}); the operation itself completed",
                            server.name(),
                            FtpServer.describe(e));
                }
            }
        }
    }

    // ---- metadata and listings ----

    /** The metadata of one path, or {@code null} when the server says it is not there (reply 550). */
    private FTPFile lookup(String path) throws IOException {
        if (useMlsx()) {
            FTPFile file = client.mlistFile(path);
            if (file != null) {
                return file;
            }
            // 550 is what RFC 3659 prescribes for a path that is not there; Apache MINA FtpServer answers 501
            int code = client.getReplyCode();
            if (code == FTPReply.FILE_UNAVAILABLE || code == FTPReply.SYNTAX_ERROR_IN_ARGUMENTS) {
                return null;
            }
            throw replyFailure("the server could not tell what the path is");
        }
        String name = baseName(path);
        if (name.isEmpty() || "/".equals(path)) {
            FTPFile root = new FTPFile();
            root.setType(FTPFile.DIRECTORY_TYPE);
            root.setName("/");
            return root;
        }
        List<FTPFile> siblings;
        try {
            siblings = readDirectory(parentOf(path).isEmpty() ? "." : parentOf(path));
        } catch (FtpNotFound e) {
            return null;
        }
        for (FTPFile sibling : siblings) {
            if (sibling.getName().equals(name)) {
                return sibling;
            }
        }
        return null;
    }

    /**
     * A listing or lookup that failed because the path does not exist.
     * {@code code} is the reply code of the server, or 0 when the server answered a listing of a missing path
     * with an empty one.
     */
    private static final class FtpNotFound extends IOException {
        private static final long serialVersionUID = 1L;
        private final int code;

        FtpNotFound(int code) {
            super("no such file or directory");
            this.code = code;
        }

        int code() {
            return code;
        }
    }

    /**
     * Whether {@code MLSD}/{@code MLST} are used: the server advertises them and the {@code mlsd} setting is on.
     */
    private boolean useMlsx() throws IOException {
        if (mlsx == null) {
            mlsx = server.settings().isMlsd() && client.hasFeature(FTPCmd.MLST);
            LOG.debug("FTP server '{}': using {} for metadata", server.name(), mlsx ? "MLSD/MLST" : "LIST");
        }
        return mlsx;
    }

    /**
     * The entries of a directory without {@code .} and {@code ..}. At most {@code max-directory-entries} lines of at
     * most {@value #MAX_LISTING_LINE} characters are read; more fails the call.
     */
    private List<FTPFile> readDirectory(String path) throws IOException {
        boolean mlsd = useMlsx();
        int limit = server.settings().getMaxDirectoryEntries();
        // a path that starts with '-' would be read as an option of LIST
        String argument = !mlsd && path.startsWith("-") ? "./" + path : path;
        Socket data = channel.openData(mlsd ? "MLSD" : "LIST", argument);
        if (data == null) {
            // 550 (vsftpd, ProFTPD for a path it denies) and 450 (ProFTPD, Apache MINA FtpServer) for a missing
            // directory
            int code = client.getReplyCode();
            if (code == FTPReply.FILE_UNAVAILABLE || code == FTPReply.FILE_ACTION_NOT_TAKEN) {
                throw new FtpNotFound(code);
            }
            throw replyFailure("the server did not accept the listing");
        }
        List<String> lines;
        try (Socket socket = data) {
            Charset charset = Charset.forName(server.settings().getControlEncoding());
            lines = readLines(new InputStreamReader(socket.getInputStream(), charset), limit, path);
        }
        if (!client.completePendingCommand()) {
            throw replyFailure("the server did not confirm the listing as complete");
        }
        FTPFileEntryParser parser = mlsd ? MLSxEntryParser.getInstance() : listParser();
        List<FTPFile> files = new ArrayList<>();
        for (String line : mlsd ? lines : parser.preParse(new ArrayList<>(lines))) {
            if (line.isBlank() || (mlsd && MLSX_SELF.matcher(line).find())) {
                continue;
            }
            boolean link = false;
            String entryLine = line;
            if (mlsd) {
                int space = line.indexOf(' ');
                Matcher osType = space > 0 ? MLSX_OS_TYPE.matcher(line.substring(0, space)) : null;
                if (osType != null && osType.find()) {
                    // 'type=OS.unix=slink:/target': a link (type OS.unix=slink or symlink) or another kind of entry
                    // that
                    // is neither a file nor a directory; it is never entered, see deleteChildren
                    link = MLSX_LINK_TYPE.matcher(osType.group(2)).find();
                    entryLine = osType.replaceFirst("$1type=other") + line.substring(space);
                }
            }
            FTPFile file = mlsd ? MLSxEntryParser.parseEntry(entryLine) : parser.parseFTPEntry(line);
            if (file != null && link) {
                file.setType(FTPFile.SYMBOLIC_LINK_TYPE);
            }
            if (file == null || file.getName() == null) {
                // 'total 12' headers of LIST output are normal; for MLSD a line that is not an entry is not, and the
                // file it describes would be missing from the result
                if (mlsd) {
                    LOG.warn(
                            "FTP server '{}': a line of the listing of '{}' is not an entry and is ignored (the line is logged at DEBUG)",
                            server.name(),
                            path);
                }
                LOG.debug(
                        "FTP server '{}': a line of the listing of '{}' is not an entry: {}",
                        server.name(),
                        path,
                        line);
                continue;
            }
            String name = file.getName();
            if (".".equals(name) || "..".equals(name)) {
                continue;
            }
            if (name.contains("/") || hasControlCharacter(name)) {
                LOG.warn(
                        "FTP server '{}': an entry of '{}' has a name with a path separator or control character and is "
                                + "ignored: a server must not make the engine operate outside the directory it lists",
                        server.name(),
                        path);
                continue;
            }
            files.add(file);
        }
        return files;
    }

    private List<String> readLines(Reader reader, int limit, String path) throws IOException {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = reader.read()) >= 0) {
            if (c == '\n') {
                addLine(lines, line, limit, path);
            } else if (c != '\r') {
                if (line.length() >= MAX_LISTING_LINE) {
                    unusable = true;
                    throw new FtpConnectorException(operation("list", path) + ": a line of the listing is longer than "
                            + MAX_LISTING_LINE + " characters");
                }
                line.append((char) c);
            }
        }
        if (line.length() > 0) {
            addLine(lines, line, limit, path);
        }
        return lines;
    }

    private void addLine(List<String> lines, StringBuilder line, int limit, String path) {
        if (lines.size() >= limit) {
            unusable = true;
            throw new FtpConnectorException(operation("list", path) + ": the directory has more than " + limit
                    + " entries; raise 'max-directory-entries' of the server");
        }
        lines.add(line.toString());
        line.setLength(0);
    }

    private FTPFileEntryParser listParser() throws IOException {
        String key = server.settings().getSystemKey();
        if (key == null) {
            try {
                key = client.getSystemType();
            } catch (IOException e) {
                // Commons Net throws a plain IOException that holds the text of the reply
                if (e.getClass() == IOException.class && client.isConnected()) {
                    throw replyFailure("the server did not tell its system type; set 'system-key' of the server");
                }
                throw e;
            }
        }
        FTPClientConfig parserConfig = new FTPClientConfig(key);
        parserConfig.setServerTimeZoneId(server.settings().getServerTimeZone());
        return new DefaultFTPFileEntryParserFactory().createFileEntryParser(parserConfig);
    }

    // ---- helpers ----

    private Entry entry(String path, String name, String relative, FTPFile file) {
        EntryType type = file.isDirectory()
                ? EntryType.DIRECTORY
                : file.isFile() ? EntryType.FILE : file.isSymbolicLink() ? EntryType.SYMLINK : EntryType.OTHER;
        return new Entry(name, path, relative, type, Math.max(file.getSize(), 0), instant(file));
    }

    private static Instant instant(FTPFile file) {
        return file.getTimestampInstant();
    }

    private static String tempName(String path) {
        return path + "." + randomHex() + TEMP_SUFFIX;
    }

    private static String backupName(String path) {
        return path + "." + randomHex() + BACKUP_SUFFIX;
    }

    private static String randomHex() {
        byte[] random = new byte[6];
        RANDOM.nextBytes(random);
        return HexFormat.of().formatHex(random);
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

    /**
     * Refuses a path that is blank or holds a control character (C0 controls, DEL and C1 controls, which
     * includes NUL, carriage return and line feed). The path becomes the argument of a command on a line oriented
     * protocol: a line break would let a process variable inject further commands, and other control characters
     * (escape sequences, the Telnet IAC byte in a single-byte encoding) have no place in a name that lands in
     * variables, business keys and logs.
     */
    static void requirePath(String path) {
        if (path == null || path.isBlank()) {
            throw new FtpConnectorException("A remote path is required but was empty");
        }
        if (hasControlCharacter(path)) {
            throw new FtpConnectorException("A remote path must not contain a control character");
        }
    }

    /**
     * Whether the connection can run another command. It cannot after a failure that is not a reply of the server (a
     * timeout, a reset, a closed connection) and after a transfer that was abandoned: the control connection is then
     * in an unknown state, and a late reply would be read as the answer to the next command. Open a new session.
     */
    public boolean isUsable() {
        return !unusable && !deadline.expired() && client.isConnected();
    }

    /** Marks the session unusable for a failure that is not a reply of the server; see {@link #isUsable()}. */
    private void noteFailure(Throwable e) {
        if (e instanceof IOException && !(e instanceof FtpReplyException) && !(e instanceof FtpNotFound)) {
            unusable = true;
        }
    }

    static boolean hasControlCharacter(String text) {
        return text.chars().anyMatch(Character::isISOControl);
    }

    private void requireUsable() {
        if (deadline.expired()) {
            throw expired("Cannot use the connection to FTP server '" + server.name() + "'");
        }
        if (unusable) {
            throw new FtpConnectorException(
                    "The connection to FTP server '" + server.name()
                            + "' cannot be used after a timeout, a dropped connection or an abandoned transfer; open a new session");
        }
    }

    private String operation(String operation, String path) {
        // the path is an input value (and may come from a partner's listing): it is not part of a message that lands in
        // the process history; the server, the operation and the reply code identify the failure
        return "Cannot " + operation + " on FTP server '" + server.name() + "'";
    }

    /** A failure that carries the server's reply code and, at DEBUG, its text, never the text in the message. */
    private FtpReplyException replyFailure(String what) {
        int code = client.getReplyCode();
        LOG.debug("FTP server '{}' replied {}: {}", server.name(), code, client.getReplyString());
        return new FtpReplyException(what + " (reply " + code + ": " + describe(code) + ")");
    }

    /** An {@link IOException} so that the operations can handle it like a transport failure. */
    private static final class FtpReplyException extends IOException {
        private static final long serialVersionUID = 1L;

        FtpReplyException(String message) {
            super(message);
        }
    }

    private static String describe(int code) {
        return switch (code) {
            case FTPReply.FILE_UNAVAILABLE -> "file unavailable: it does not exist or access is denied";
            case FTPReply.NOT_LOGGED_IN -> "not logged in";
            case FTPReply.NEED_ACCOUNT_FOR_STORING_FILES -> "an account is needed to store files";
            case FTPReply.FILE_NAME_NOT_ALLOWED -> "file name not allowed";
            case FTPReply.STORAGE_ALLOCATION_EXCEEDED -> "storage allocation exceeded";
            case FTPReply.PAGE_TYPE_UNKNOWN -> "page type unknown";
            case FTPReply.SERVICE_NOT_AVAILABLE -> "service not available, the server is closing the connection";
            case FTPReply.CANNOT_OPEN_DATA_CONNECTION -> "cannot open the data connection";
            case FTPReply.TRANSFER_ABORTED -> "transfer aborted";
            case FTPReply.FILE_ACTION_NOT_TAKEN -> "the file is busy";
            case FTPReply.ACTION_ABORTED -> "local error in processing";
            case FTPReply.INSUFFICIENT_STORAGE -> "insufficient storage";
            case FTPReply.COMMAND_NOT_IMPLEMENTED -> "command not implemented";
            case FTPReply.UNRECOGNIZED_COMMAND -> "command not recognized";
            case FTPReply.SYNTAX_ERROR_IN_ARGUMENTS -> "syntax error in the arguments";
            default -> "see the server's documentation";
        };
    }

    private FtpConnectorException failure(String operation, String path, IOException cause) {
        String base = operation(operation, path);
        if (deadline.expired()) {
            return expired(base);
        }
        if (cause instanceof FtpReplyException reply) {
            // the message is ours and carries the code only
            return new FtpConnectorException(base + ": " + reply.getMessage());
        }
        if (cause instanceof FtpNotFound notFound) {
            return new FtpConnectorException(base + ": no such file or directory"
                    + (notFound.code() == 0 ? "" : " (reply " + notFound.code() + ")"));
        }
        // a timeout, a reset or a closed connection: the replies still to come would be read as the answers to the
        // next commands
        noteFailure(cause);
        return new FtpConnectorException(base + ": " + FtpServer.describe(cause), FtpServer.causeOf(cause));
    }
}
